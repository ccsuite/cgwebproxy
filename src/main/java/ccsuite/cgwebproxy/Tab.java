package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import cdpai.gate.client.GateClient;
import cdpai.gate.client.ScopeRequest;

/** One attached chatgpt.com tab of a profile, reached through cdpgate. Runs JS in it and nothing else. */
public class Tab implements AutoCloseable {
    static final ObjectMapper M = new ObjectMapper();
    static final String HOST = "chatgpt.com";

    final GateClient gate;
    final String sessionId;
    int seq = 1;

    Tab(GateClient gate, String sessionId) { this.gate = gate; this.sessionId = sessionId; }

    /** Connects with a narrow scope (one profile, one site) and attaches to the first tab whose URL contains `urlPart`. */
    public static Tab open(String profile, String urlPart, int minutes) throws IOException {
        var gate = GateClient.connect(GateClient.PIPE_NAME, "cgwebproxy", new ScopeRequest(List.of(HOST), List.of(profile), minutes), null);
        var tab = new Tab(gate, null);
        var targets = tab.raw("Target.getTargets", M.createObjectNode(), null, 20000).path("targetInfos");
        for (var t : targets)
            if ("page".equals(t.path("type").asText()) && t.path("url").asText().contains(HOST + (urlPart == null ? "" : urlPart))) {
                var sid = tab.raw("Target.attachToTarget", M.createObjectNode().put("targetId", t.path("targetId").asText()).put("flatten", true), null, 20000).path("sessionId").asText();
                return new Tab(gate, sid);
            }
        gate.close();
        throw new IOException("no open " + HOST + " tab in profile " + profile + (urlPart == null ? "" : " matching " + urlPart) + " (log in and open one)");
    }

    String targetId, contextId, url;

    /** Every chatgpt.com tab of the profile that answers, each attached on the one gate connection (a profile can hold several accounts: other windows, private ones). */
    public static List<Tab> openAll(String profile, int minutes) throws IOException {
        var gate = GateClient.connect(GateClient.PIPE_NAME, "cgwebproxy", new ScopeRequest(List.of(HOST), List.of(profile), minutes), null);
        var probe = new Tab(gate, null);
        var out = new java.util.ArrayList<Tab>();
        for (var t : probe.raw("Target.getTargets", M.createObjectNode(), null, 20000).path("targetInfos")) {
            if (!"page".equals(t.path("type").asText()) || !t.path("url").asText().contains(HOST)) continue;
            try {
                var sid = probe.raw("Target.attachToTarget", M.createObjectNode().put("targetId", t.path("targetId").asText()).put("flatten", true), null, 8000).path("sessionId").asText();
                var tab = new Tab(gate, sid);
                tab.targetId = t.path("targetId").asText();
                tab.contextId = t.path("browserContextId").asText();
                tab.url = t.path("url").asText();
                out.add(tab);
            } catch (IOException e) { System.err.println("skipped a tab that did not answer: " + t.path("url").asText()); }
        }
        if (out.isEmpty()) { gate.close(); throw new IOException("no open " + HOST + " tab in profile " + profile + " (log in and open one)"); }
        return out;
    }

    synchronized JsonNode raw(String method, JsonNode params, String sid, long timeoutMs) throws IOException {
        var id = seq++;
        var req = M.createObjectNode().put("id", id).put("method", method);
        req.set("params", params);
        if (sid != null) req.put("sessionId", sid);
        gate.send(req.toString());
        var watchdog = Thread.ofVirtual().start(() -> {
            try { TimeUnit.MILLISECONDS.sleep(timeoutMs); gate.cancelPendingIo(); } catch (InterruptedException e) { /* finished in time */ }
        });
        try {
            for (String frame; (frame = gate.receive()) != null; ) {
                var o = M.readTree(frame);
                if (o.path("id").asInt(-1) != id) continue;
                if (o.has("error")) throw new IOException(method + ": " + o.path("error").path("message").asText());
                return o.path("result");
            }
            throw new IOException(method + ": no reply within " + timeoutMs + " ms (connection closed or tab frozen)");
        } finally { watchdog.interrupt(); }
    }

    /** Evaluates JS in the tab (awaiting a returned promise) and returns the resulting string. */
    public String eval(String js, long timeoutMs) throws IOException {
        var p = M.createObjectNode().put("expression", js).put("returnByValue", true).put("awaitPromise", true);
        var r = raw("Runtime.evaluate", p, sessionId, timeoutMs);
        if (r.has("exceptionDetails")) {
            var d = r.path("exceptionDetails");
            throw new IOException(d.path("exception").path("description").asText(d.path("text").asText("js error")));
        }
        return r.path("result").path("value").asText();
    }

    public JsonNode evalJson(String js, long timeoutMs) throws IOException { return M.readTree(eval(js, timeoutMs)); }

    static String resource(String name) throws IOException {
        try (var in = Tab.class.getResourceAsStream(name)) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
    }

    /** Idempotent: injects driver.js unless this version is already there (a reload loses it). */
    public void ensureDriver() throws IOException {
        if (!"true".equals(eval("String(window.__cgw?.v === 2)", 10000))) eval(resource("driver.js"), 15000);
    }

    /** Goes to a new chat (chatId null) or an existing one, waits for the composer, injects the driver. */
    public void openChat(String chatId) throws IOException {
        var url = "https://" + HOST + (chatId == null ? "/" : "/c/" + chatId);
        eval("location.href=" + M.valueToTree(url) + ";'go'", 10000);
        var deadline = System.currentTimeMillis() + 60000;
        for (;;) {
            try {
                if ("true".equals(eval("String(document.readyState==='complete'&&!!document.querySelector('form .ProseMirror')&&location.href===" + M.valueToTree(url) + ")", 5000))) break;
            } catch (IOException e) { /* execution context gone while navigating */ }
            if (System.currentTimeMillis() > deadline) throw new IOException("chatgpt composer did not appear at " + url);
            try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
        }
        ensureDriver();
    }

    /** The next-auth session-token chunks of the profile, nothing else: the only cookies the tool needs (measured), read once by `cgw login`. */
    public java.util.Map<String, String> sessionCookies() throws IOException {
        var out = new java.util.LinkedHashMap<String, String>();
        for (var c : raw("Network.getAllCookies", M.createObjectNode(), sessionId, 20000).path("cookies"))
            if (c.path("domain").asText().endsWith(HOST) && c.path("name").asText().startsWith(Session.PREFIX)) out.put(c.path("name").asText(), c.path("value").asText());
        return out;
    }

    @Override public void close() { gate.close(); }
}
