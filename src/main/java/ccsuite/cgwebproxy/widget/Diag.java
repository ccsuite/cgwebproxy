package ccsuite.cgwebproxy.widget;

import module java.base;

import ccsuite.taskbarslot.SlotState;

/**
 * Diagnostics for a card that lives inside another process's window (Explorer's taskbar): a log, a record of whether the last run ended cleanly, and what the
 * JVM left behind when it did not. Written for finding why the card or the taskbar hangs or vanishes after a sleep, a resume or an Explorer restart.
 */
final class Diag {
    static final Path HOME = Path.of(System.getProperty("user.home")), DIR = HOME.resolve("ccsuite").resolve("cgwebproxy"), LOG = DIR.resolve("widget.log"),
        STATE = DIR.resolve("widget.state"), CRASH = HOME.resolve(".jr").resolve("crash");
    static final long PID = ProcessHandle.current().pid(), LIMIT = 512 * 1024, EXPECTED_MS = 30_000;
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault());
    static long lastBeat = System.currentTimeMillis();
    static String screen = "";
    static SlotState slot;

    private Diag() { }

    static synchronized void log(String m) {
        try {
            Files.createDirectories(DIR);
            if (Files.exists(LOG) && Files.size(LOG) > LIMIT) Files.move(LOG, DIR.resolve("widget.log.1"), StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(LOG, TIME.format(Instant.now()) + " [" + PID + "] " + m + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) { System.err.println("diag: " + e.getMessage()); }
    }

    static void state(String s) {
        try { Files.writeString(STATE, s + " pid=" + PID + " at=" + System.currentTimeMillis() + "\n"); } catch (IOException e) { /* the log has the story */ }
    }

    static void start(String mode) {
        previous();
        log("start mode=" + mode + " java=" + Runtime.version() + " javafx=" + System.getProperty("javafx.runtime.version") + " windows=" + System.getProperty("os.version"));
        state("running");
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> log("UNCAUGHT in " + t.getName() + ": " + trace(e)));
        Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().unstarted(() -> { log("clean exit"); state("exited"); }));
    }

    /** If the last run never wrote "exited", say so, and quote the fault from the JVM's own crash file when there is one. */
    static void previous() {
        try {
            var s = Files.readString(STATE).trim();
            if (!s.startsWith("running")) return;
            var pid = Long.parseLong(s.replaceAll(".*pid=(\\d+).*", "$1"));
            var at = Long.parseLong(s.replaceAll(".*at=(\\d+).*", "$1"));
            if (ProcessHandle.of(pid).isPresent()) return;
            log("PREVIOUS RUN (pid " + pid + ") DID NOT EXIT CLEANLY; last sign of life " + TIME.format(Instant.ofEpochMilli(at)));
            var hs = CRASH.resolve("cgw-hs_err_pid" + pid + ".log");
            if (!Files.exists(hs)) { log("  no JVM crash file for that pid: it was killed from outside (task kill, logoff, Explorer restart) or the machine lost power"); return; }
            try (var lines = Files.lines(hs)) {
                lines.filter(l -> l.contains("EXCEPTION_") || l.contains("Problematic frame") || l.startsWith("# C ") || l.startsWith("# J ") || l.startsWith("Current thread"))
                    .limit(6).forEach(l -> log("  crash file " + hs.getFileName() + ": " + l.trim()));
            }
        } catch (IOException | RuntimeException none) { /* the first run, or an unreadable state file */ }
    }

    /** From the feed thread every 30 s: a longer silence means the machine slept or the whole process was frozen. */
    static void beat() {
        var now = System.currentTimeMillis();
        var gap = now - lastBeat;
        lastBeat = now;
        if (gap > 3 * EXPECTED_MS) log("no heartbeat for " + gap / 1000 + " s (expected 30): the machine slept, or this process was frozen");
        state("running");
    }

    /** How long a request to the UI thread waited: a long wait means that thread was blocked (a call into Explorer, a graphics driver, a sleep). */
    static void latency(long queuedNanos) {
        var ms = (System.nanoTime() - queuedNanos) / 1_000_000;
        if (ms > 2000) log("UI thread answered after " + ms + " ms: it was blocked");
    }

    static void screen(String now) {
        if (now.equals(screen)) return;
        log("screens " + (screen.isEmpty() ? "" : screen + " -> ") + now);
        screen = now;
    }

    /** Every change of the card's state in the band, and any tick that took long (the calls are made into the taskbar's own process). */
    static void slot(SlotState s, long startedNanos) {
        var ms = (System.nanoTime() - startedNanos) / 1_000_000;
        if (s != slot) { log("slot " + slot + " -> " + s); slot = s; }
        if (ms > 1000) log("slot tick took " + ms + " ms");
    }

    static String trace(Throwable e) {
        var w = new StringWriter();
        e.printStackTrace(new PrintWriter(w));
        return w.toString().lines().limit(14).collect(Collectors.joining("\n"));
    }
}
