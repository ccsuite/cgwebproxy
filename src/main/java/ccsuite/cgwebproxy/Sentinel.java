package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;

import static ccsuite.cgwebproxy.Tab.M;

/**
 * The per-send gate: requirements token (p), prepare, proof of work, finalize. Measured 2026-11-20 on a free account: prepare accepts a replayed
 * browser-shaped p, finalize and f/conversation accept a proof of work with NO Turnstile and NO session-observer token.
 */
public class Sentinel {
    static final DateTimeFormatter JS_DATE = DateTimeFormatter.ofPattern("EEE MMM dd yyyy HH:mm:ss 'GMT'xx '('zzzz')'", Locale.ENGLISH);
    final Web web;
    final ArrayNode base;

    public Sentinel(Web web) throws IOException { this.web = web; this.base = (ArrayNode) M.readTree(Tab.resource("sentinel-base.json")); }

    ArrayNode config() {
        var c = base.deepCopy();
        c.set(1, ZonedDateTime.now(ZoneId.systemDefault()).format(JS_DATE));
        c.set(13, 12000 + Math.random() * 9000);
        c.set(14, UUID.randomUUID().toString());
        c.set(17, System.currentTimeMillis() + 0.4);
        return c;
    }

    static String b64(JsonNode config) throws IOException { return Base64.getEncoder().encodeToString(M.writeValueAsString(config).getBytes(StandardCharsets.UTF_8)); }

    /** FNV-1a 32 with a murmur finalizer, as the page does; verified against a recorded proof token. */
    static String hash(String s) {
        var t = 0x811c9dc5;
        for (var i = 0; i < s.length(); i++) { t ^= s.charAt(i); t *= 16777619; }
        t ^= t >>> 16; t *= 0x85ebca6b; t ^= t >>> 13; t *= 0xc2b2ae35; t ^= t >>> 16;
        return String.format("%08x", t);
    }

    static String proof(String seed, String difficulty, ArrayNode c) throws IOException {
        var t0 = System.nanoTime();
        for (var n = 0; n < 5_000_000; n++) {
            c.set(3, n);
            c.set(9, (int) ((System.nanoTime() - t0) / 1_000_000));
            var b = b64(c);
            if (hash(seed + b).substring(0, difficulty.length()).compareTo(difficulty) <= 0) return "gAAAAAB" + b + "~S";
        }
        throw new IOException("no proof of work found for difficulty " + difficulty);
    }

    /** Returns {chatRequirementsToken, proofToken} for one send. */
    public String[] tokens() throws IOException {
        var prep = web.json("POST", "/sentinel/chat-requirements/prepare", M.createObjectNode().put("p", "gAAAAAC" + b64(config())));
        var pow = prep.path("proofofwork");
        var proof = pow.path("required").asBoolean(true) ? proof(pow.path("seed").asText(), pow.path("difficulty").asText(), config()) : "";
        var fin = web.json("POST", "/sentinel/chat-requirements/finalize", M.createObjectNode().put("prepare_token", prep.path("prepare_token").asText()).put("proofofwork", proof));
        return new String[] {fin.path("token").asText(), proof};
    }
}
