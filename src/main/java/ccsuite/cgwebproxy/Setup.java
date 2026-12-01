package ccsuite.cgwebproxy;

import java.util.concurrent.Callable;

import jarrunner.jr.apputils.Install;
import jarrunner.jr.apputils.Updater;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** cgw's own `install` and `update`: jr does the file work, these are the commands a user types. */
public class Setup {
    @Command(name = "install", description = "Install cgw for this user: copy the exe to the standard place, put it on PATH, add a Start Menu shortcut. No administrator rights.")
    static class InstallCmd implements Callable<Integer> {
        @Option(names = "--start-at-login", description = "start the taskbar card when you sign in") boolean startAtLogin;

        public Integer call() {
            var i = Install.app("cgw").displayName("cgw").description("ChatGPT image quota card and CLI").shortcutArguments("widget");
            if (startAtLogin) i.startAtLogin("widget --taskbar");
            var r = i.run();
            r.problems().forEach(System.err::println);
            if (r.ok()) System.out.println("installed " + r.command() + " (open a new terminal to use `cgw`)");
            return r.ok() ? 0 : 1;
        }
    }

    @Command(name = "update", description = "Fetch the newest release of cgw; it runs from the next launch.")
    static class UpdateCmd implements Callable<Integer> {
        public Integer call() {
            var r = Updater.update();
            System.out.println(r.message());
            return r.status().name().equalsIgnoreCase("error") ? 1 : 0;
        }
    }
}
