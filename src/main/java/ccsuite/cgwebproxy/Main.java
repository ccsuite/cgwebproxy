package ccsuite.cgwebproxy;

import java.nio.file.Path;
import java.util.concurrent.Callable;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

@Command(name = "cgw", mixinStandardHelpOptions = true, description = "ChatGPT web proxy: image generation with a reference image and chat continuation, quota tracked per account.",
    subcommands = {Setup.InstallCmd.class, Setup.UpdateCmd.class, Login.class, Accounts.class, Main.Widget.class, Main.Usage.class, Main.Gen.class, Main.Chat.class, Main.Serve.class})
public class Main {
    public static void main(String[] a) { System.exit(new CommandLine(new Main()).execute(a)); }

    abstract static class Base implements Callable<Integer> {
        @Option(names = "--code", description = "3-letter account code, as in ccacc (default: the only saved account)") String code;
        @Option(names = "--via", defaultValue = "web", description = "web: straight HTTP with the saved session (no browser). tab: through a logged-in browser tab (fallback)") String via;
        @Option(names = "--curl", defaultValue = "chrome152", description = "libcurl-impersonate browser profile") String curl;
        @Option(names = "--profile", description = "browser profile for `login` and `--via tab` (default: the code)") String profile;
        @Option(names = "--tab", description = "URL part to pick a chatgpt.com tab for --via tab") String tab;
        @Option(names = "--out", description = "image folder (default ~/ccsuite/cgwebproxy/out)") Path out;
        @Option(names = "--reserve", defaultValue = "2", description = "image_gen left untouched; refuse at or below this") int reserve;
        @Option(names = "--timeout", defaultValue = "300", description = "seconds to wait for one generation") int timeout;

        String profile() { return profile != null ? profile : Session.normalize(code); }

        Path outDir() { return out != null ? out : Path.of(System.getProperty("user.home"), "ccsuite", "cgwebproxy", "out"); }

        Cgw open(Session s) throws Exception { return new Cgw(new WebBackend(new Web(s, curl), outDir()), reserve, new UsageLog(UsageLog.defaultFile(), s.code)); }

        Cgw open() throws Exception {
            if (via.equals("tab")) return new Cgw(new TabBackend(Tab.open(profile(), tab, 120), outDir()), reserve, new UsageLog(UsageLog.defaultFile(), Session.normalize(code)));
            return open(Session.load(code));
        }
    }

    @Command(name = "usage", description = "Server-side limits plus what this machine has generated (last 5h and 24h) for one account.")
    static class Usage extends Base {
        public Integer call() throws Exception { System.out.println(Tab.M.writerWithDefaultPrettyPrinter().writeValueAsString(open().usage())); return 0; }
    }

    @Command(name = "gen", description = "Generate an image: new chat or --chat continuation, optional --ref reference image.")
    static class Gen extends Base {
        @Parameters(description = "prompt") String prompt;
        @Option(names = "--ref", description = "reference image file") Path ref;
        @Option(names = "--chat", description = "continue this conversation id (default: new chat)") String chat;

        public Integer call() throws Exception {
            var g = open().generate(prompt, ref, chat, timeout * 1000L);
            g.files().forEach(System.out::println);
            System.err.println("chat " + g.conversationId() + " | images charged " + g.imagesUsed() + " | image_gen left " + g.quotaAfter().path("image_gen").path("remaining").asInt()
                + " (resets " + g.quotaAfter().path("image_gen").path("resetAfter").asText() + ")" + (g.text().isBlank() ? "" : "\n" + g.text()));
            return 0;
        }
    }

    @Command(name = "chat", description = "Ask ChatGPT one text question (new chat, or --chat to continue one) and print the answer. Costs no image quota.")
    static class Chat extends Base {
        @Parameters(description = "prompt") String prompt;
        @Option(names = "--chat", description = "continue this conversation id (default: new chat)") String chat;
        @Option(names = "--keep", description = "keep a new chat (default: it is deleted on ChatGPT after the answer, and a deleted chat cannot be continued); needed for --chat later") boolean keep;

        public Integer call() throws Exception {
            var g = open().chat(prompt, chat, keep, timeout * 1000L);
            System.out.println(g.text());
            System.err.println("chat " + g.conversationId());
            return 0;
        }
    }

    @Command(name = "widget", description = "The daily-quota card in a tray app: two bars per account and for ALL (share of the daily images used, share of the 24 h window gone). One instance: run it again to show the card.")
    static class Widget implements Callable<Integer> {
        @Option(names = "--demo", description = "invented accounts, no login touched") boolean demo;
        @Option(names = "--taskbar", description = "put the card in the shared taskbar band as one more slot (installs the slot DLL for this user and registers the card); until Explorer has made the band long enough the card floats") boolean taskbar;
        @Option(names = "--shot", description = "write one PNG per page to <prefix>-<CODE>.png and exit") String shot;
        @Option(names = "--every", defaultValue = "300", description = "seconds between reads of the accounts") int every;
        @Option(names = "--scale", defaultValue = "0", description = "size of the card, 1 is the unscaled card; default: the size you last set with + and -, else 1.0") double scale;
        @Option(names = "--curl", defaultValue = "chrome152", description = "libcurl-impersonate browser profile") String curl;

        public Integer call() { return ccsuite.cgwebproxy.widget.CardApp.run(demo, shot, every, scale, curl, taskbar); }
    }

    @Command(name = "serve", description = "Local HTTP API on 127.0.0.1 for one account.")
    static class Serve extends Base {
        @Option(names = "--port", defaultValue = "8787") int port;
        public Integer call() throws Exception { new Server(open(), timeout * 1000L).start(port); System.err.println("cgw listening on 127.0.0.1:" + port); Thread.currentThread().join(); return 0; }
    }
}
