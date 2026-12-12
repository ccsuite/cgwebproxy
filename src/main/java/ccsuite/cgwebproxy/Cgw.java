package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;

import com.fasterxml.jackson.databind.JsonNode;

import static ccsuite.cgwebproxy.Tab.M;

/** The whole product: quota guard and tracking around a Backend. One send at a time. */
public class Cgw {
    final Backend backend;
    final int reserve;
    final UsageLog log;

    public Cgw(Backend backend, int reserve, UsageLog log) { this.backend = backend; this.reserve = reserve; this.log = log; }

    /** feature -> {remaining, resetAfter}, as the web app's own new-chat call reports it. Logged. */
    public synchronized JsonNode limits() throws IOException {
        var q = backend.limits();
        log.snapshot(q);
        return q;
    }

    static double secs(long t0) { return Math.round((System.nanoTime() - t0) / 1e8) / 10.0; }

    public synchronized Generation generate(String prompt, Path ref, String chatId, long timeoutMs) throws IOException {
        var q = limits();
        var left = q.path("image_gen").path("remaining").asInt();
        if (left <= reserve) {
            log.add("generate", M.createObjectNode().put("ok", false).put("error", "quota").put("remaining", left));
            throw new QuotaException("image_gen remaining " + left + " (reserve " + reserve + "), resets " + q.path("image_gen").path("resetAfter").asText());
        }
        var t0 = System.nanoTime();
        try {
            var g = backend.run(prompt, ref, chatId, timeoutMs);
            var rec = M.createObjectNode().put("ok", true).put("seconds", secs(t0)).put("chat", g.conversationId()).put("continued", chatId != null)
                .put("reference", ref != null).put("images", g.files().size()).put("imagesUsed", g.imagesUsed()).put("backend", backend.getClass().getSimpleName());
            rec.set("after", g.quotaAfter());
            log.add("generate", rec);
            return g;
        } catch (IOException | RuntimeException e) {
            log.add("generate", M.createObjectNode().put("ok", false).put("error", String.valueOf(e.getMessage())).put("seconds", secs(t0)));
            throw e;
        }
    }

    /**
     * One text answer: a new chat, or the next turn of chatId. Not counted against image_gen, so no quota guard. Runs in parallel with
     * other chats when the backend allows it (web); otherwise (the single browser tab) one at a time, and not alongside generate().
     */
    public Generation chat(String prompt, String chatId, boolean keep, long timeoutMs) throws IOException {
        if (backend.parallelChats()) return timedChat(prompt, chatId, keep, timeoutMs);
        synchronized (this) { return timedChat(prompt, chatId, keep, timeoutMs); }
    }

    Generation timedChat(String prompt, String chatId, boolean keep, long timeoutMs) throws IOException {
        var t0 = System.nanoTime();
        try {
            var g = backend.chat(prompt, chatId, keep, timeoutMs);
            log.add("chat", M.createObjectNode().put("ok", true).put("seconds", secs(t0)).put("chars", g.text().length()).put("continued", chatId != null)
                .put("backend", backend.getClass().getSimpleName()));
            return g;
        } catch (IOException | RuntimeException e) {
            log.add("chat", M.createObjectNode().put("ok", false).put("error", String.valueOf(e.getMessage())).put("seconds", secs(t0)));
            throw e;
        }
    }
    /** Server limits plus what this machine has actually done, for budgeting. */
    public JsonNode usage() throws IOException {
        var o = M.createObjectNode();
        o.set("limits", limits());
        o.set("last24h", log.summary(Duration.ofHours(24)));
        o.set("last5h", log.summary(Duration.ofHours(5)));
        return o;
    }
}
