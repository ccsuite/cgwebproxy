package ccsuite.cgwebproxy.widget;

import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import ccsuite.cgwebproxy.Cgw;
import ccsuite.cgwebproxy.Session;
import ccsuite.cgwebproxy.UsageLog;
import ccsuite.cgwebproxy.Web;
import ccsuite.cgwebproxy.WebBackend;

/** Reads every saved account (three at a time) and turns it into pages: the pool first, then one page per account. */
public class Feed {
    final String curl;

    public Feed(String curl) { this.curl = curl; }

    public List<Page> read() throws Exception {
        var codes = Session.codes();
        var pages = new ArrayList<Page>();
        try (var pool = Executors.newFixedThreadPool(3)) {
            var futures = new ArrayList<Future<Page>>();
            for (var c : codes) futures.add(pool.submit(() -> page(c)));
            for (var f : futures) pages.add(f.get());
        }
        pages.sort(Comparator.comparing(Page::code));
        return withPool(pages);
    }

    Page page(String code) {
        var p = new Page().code(code);
        try {
            var s = Session.load(code);
            p.email(s.email() == null ? "" : s.email());
            var log = new UsageLog(UsageLog.defaultFile(), code);
            var q = new Cgw(new WebBackend(new Web(s, curl), Path.of(System.getProperty("java.io.tmpdir"))), 0, log).limits().path("image_gen");
            p.remaining(q.path("remaining").asInt());
            p.cap(Math.max(Math.max(log.peakImages(), p.remaining()), override(code)));
            p.resetAt(OffsetDateTime.parse(q.path("resetAfter").asText()).toInstant());
        } catch (Exception e) { p.error(String.valueOf(e.getMessage())); }
        return p;
    }

    /**
     * The server reports only what is left, not the cap. The cap is the highest value the log ever saw for the account, which is right once the log saw it
     * before any use (and after the next refill); ~/ccsuite/cgwebproxy/caps.json ({"ABC": 25}) states it where the log missed it. 0 when not stated.
     */
    static int override(String code) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(java.nio.file.Files.readString(Path.of(System.getProperty("user.home"), "ccsuite", "cgwebproxy", "caps.json"))).path(code).asInt(0);
        } catch (Exception none) { return 0; }
    }

    /** The pool page: all quotas summed, and the elapsed share averaged over the windows that have actually started. */
    static List<Page> withPool(List<Page> pages) {
        var ok = pages.stream().filter(p -> p.error() == null).toList();
        var all = new Page().code("ALL").pool(true);
        var started = ok.stream().filter(p -> p.used() > 0).toList();
        all.cap(ok.stream().mapToInt(Page::cap).sum()).remaining(ok.stream().mapToInt(Page::remaining).sum());
        all.poolElapsed(started.stream().mapToDouble(p -> p.elapsedPct(Instant.now())).average().orElse(0));
        all.resetAt(started.stream().map(Page::resetAt).min(Comparator.naturalOrder()).orElse(Instant.now().plusSeconds(Page.DAY)));
        var room = ok.stream().filter(p -> p.remaining() > 0).count();
        all.email(room + " of " + pages.size() + " have room" + (ok.size() < pages.size() ? ", " + (pages.size() - ok.size()) + " no read" : ""));
        var out = new ArrayList<Page>();
        if (pages.size() > 1) out.add(all);
        out.addAll(pages);
        return out;
    }

    /** Invented accounts for screenshots and for looking at the card without touching any login. */
    public static List<Page> demo() {
        var now = Instant.now();
        var pages = new ArrayList<Page>();
        int[][] spec = {{25, 7, 9}, {25, 21, 4}, {25, 0, 0}, {10, 10, 15}, {3, 1, 20}};
        String[] ids = {"ann", "bob", "cat", "dan", "eve"};
        for (var i = 0; i < ids.length; i++)
            pages.add(new Page().code(ids[i]).email(ids[i] + "@example.org").cap(spec[i][0]).remaining(spec[i][0] - spec[i][1]).resetAt(spec[i][1] == 0 ? now.plusSeconds(Page.DAY) : now.plusSeconds(spec[i][2] * 3600L)));
        return withPool(pages);
    }
}
