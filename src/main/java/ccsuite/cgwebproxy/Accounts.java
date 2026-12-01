package ccsuite.cgwebproxy;

import java.util.ArrayList;
import java.util.List;

import picocli.CommandLine.Command;

/** One line per saved account: how many images it can still make today. The numbers a widget will show later. */
@Command(name = "accounts", description = "Every saved account with its email, plan and remaining image quota (queried live, in parallel, and logged).")
public class Accounts extends Main.Base {
    public Integer call() throws Exception {
        var codes = Session.codes();
        var lines = new ArrayList<String>();
        var total = new int[1];
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(3)) {
            var futures = new ArrayList<java.util.concurrent.Future<String>>();
            for (var c : codes) futures.add(pool.submit(() -> line(c, total)));
            for (var f : futures) lines.add(f.get());
        }
        lines.forEach(System.out::println);
        System.out.println(codes.size() + " accounts, image_gen remaining in total: " + total[0]);
        return 0;
    }

    String line(String c, int[] total) {
        try {
            var s = Session.load(c);
            var q = open(s).limits();
            var img = q.path("image_gen");
            synchronized (total) { total[0] += img.path("remaining").asInt(); }
            return String.format("%s  %-34s %-5s image_gen %2d (resets %s)  reason %2d", c, s.email, s.plan, img.path("remaining").asInt(), img.path("resetAfter").asText().substring(0, 16), q.path("reason").path("remaining").asInt());
        } catch (Exception e) { return c + "  FAILED: " + e.getMessage(); }
    }
}
