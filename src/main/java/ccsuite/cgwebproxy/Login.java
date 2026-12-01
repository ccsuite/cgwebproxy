package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** Import one account's session cookies once from a logged-in browser profile (through cdpgate). Several accounts in a profile are told apart by email. */
@Command(name = "login", description = "Save an account: its ccacc code (2-3 characters), its email and the two session cookies, read once from a logged-in browser profile through cdpgate. Afterwards no browser is needed.")
public class Login extends Main.Base {
    @Option(names = "--email", description = "the account to take when the profile shows several (other windows, private ones)") String email;
    @Option(names = "--force", description = "overwrite a code that already holds a different email") boolean force;

    public Integer call() throws Exception {
        var c = Session.normalize(code);
        var tabs = Tab.openAll(profile(), 30);
        try {
            var found = new ArrayList<Session>();
            var contexts = new HashSet<String>();
            for (var t : tabs) {
                if (!contexts.add(t.contextId)) continue;
                var s = candidate(t);
                if (s != null) { found.add(s); System.err.println("found " + s.email + " (" + s.plan + ") in browser context " + t.contextId.substring(0, 6)); }
            }
            var pick = found.stream().filter(s -> email == null || email.equalsIgnoreCase(s.email)).toList();
            if (pick.size() != 1) {
                System.err.println(pick.isEmpty() ? "no logged-in account" + (email == null ? "" : " with email " + email) + " found in profile " + profile() : "several accounts found, pass --email");
                return 1;
            }
            return save(c, pick.get(0));
        } finally { tabs.get(0).close(); }
    }

    Session candidate(Tab t) {
        try {
            var cookies = t.sessionCookies();
            if (cookies.isEmpty()) return null;
            var s = new Session(Files.createTempFile("cgw", ".json"));
            s.code = "TMP";
            s.cookies.putAll(cookies);
            new Web(s, curl).bearer();
            Files.deleteIfExists(s.file);
            return s;
        } catch (IOException e) { System.err.println("skipped a tab: " + e.getMessage()); return null; }
    }

    int save(String c, Session from) throws IOException {
        try {
            var old = Session.load(c);
            if (old.email != null && !old.email.equalsIgnoreCase(from.email) && !force) { System.err.println(c + " already holds " + old.email + "; pass --force to replace it with " + from.email); return 1; }
        } catch (IOException e) { /* a new code */ }
        var s = Session.create(c);
        s.cookies.putAll(from.cookies);
        s.email = from.email;
        s.plan = from.plan;
        s.save();
        System.out.println("saved " + c + " " + s.email + " (" + s.plan + ") to " + s.file);
        return 0;
    }
}
