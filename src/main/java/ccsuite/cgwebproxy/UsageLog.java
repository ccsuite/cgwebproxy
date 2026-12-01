package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static ccsuite.cgwebproxy.Tab.M;

/** Append-only JSONL of every quota snapshot and generation, in ~/ccsuite/cgwebproxy/usage.jsonl. No prompts, no tokens. */
public class UsageLog {
    final Path file;
    final String account;

    public UsageLog(Path file, String account) { this.file = file; this.account = account; }

    public static Path defaultFile() { return Path.of(System.getProperty("user.home"), "ccsuite", "cgwebproxy", "usage.jsonl"); }

    public synchronized void add(String event, ObjectNode fields) {
        try {
            Files.createDirectories(file.getParent());
            var rec = M.createObjectNode().put("ts", Instant.now().toString()).put("event", event).put("account", account).setAll(fields);
            Files.writeString(file, rec + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) { System.err.println("usage log: " + e.getMessage()); }
    }

    String lastKey = "";
    long lastAt;

    /** Logged when a counter changed, or at most once an hour: a widget reading every few minutes must not fill the file with copies. */
    public synchronized void snapshot(JsonNode limits) {
        var key = limits.path("image_gen").path("remaining") + "/" + limits.path("reason").path("remaining") + "/" + limits.path("file_upload").path("remaining") + "/" + limits.path("_blocked");
        if (key.equals(lastKey) && System.currentTimeMillis() - lastAt < 3_600_000) return;
        lastKey = key;
        lastAt = System.currentTimeMillis();
        add("limits", M.createObjectNode().set("limits", limits));
    }

    /** The highest image_gen remaining ever logged for this account: its daily cap, as long as the log saw it before any use (0 if never logged). */
    public synchronized int peakImages() {
        var best = 0;
        try {
            if (Files.exists(file))
                for (var line : Files.readAllLines(file)) {
                    var r = M.readTree(line);
                    if ("limits".equals(r.path("event").asText()) && account != null && account.equals(r.path("account").asText(null))) best = Math.max(best, r.path("limits").path("image_gen").path("remaining").asInt());
                }
        } catch (IOException | RuntimeException e) { System.err.println("usage log: " + e.getMessage()); }
        return best;
    }

    /** Generations in the trailing window, how many were ok, images actually charged, mean seconds per ok generation. */
    public synchronized ObjectNode summary(Duration window) {
        var cut = Instant.now().minus(window);
        int gens = 0, ok = 0, charged = 0; double secs = 0;
        try {
            if (Files.exists(file))
                for (var line : Files.readAllLines(file)) {
                    var r = M.readTree(line);
                    if (!"generate".equals(r.path("event").asText()) || (account != null && !account.equals(r.path("account").asText(null))) || Instant.parse(r.path("ts").asText()).isBefore(cut)) continue;
                    gens++;
                    if (r.path("ok").asBoolean()) { ok++; charged += Math.max(0, r.path("imagesUsed").asInt()); secs += r.path("seconds").asDouble(); }
                }
        } catch (IOException | RuntimeException e) { System.err.println("usage log: " + e.getMessage()); }
        return M.createObjectNode().put("windowHours", window.toHours()).put("generations", gens).put("ok", ok).put("imagesCharged", charged).put("meanSeconds", ok == 0 ? 0 : Math.round(secs / ok * 10) / 10.0);
    }
}
