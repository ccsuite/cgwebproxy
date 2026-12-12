package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static ccsuite.cgwebproxy.Tab.M;

/** Rung (c): no browser. Session cookies + libcurl-impersonate; the chat send is the page's own sequence minus Turnstile. */
public class WebBackend implements Backend {
    static final Pattern CONV = Pattern.compile("\"conversation_id\":\\s*\"([0-9a-f-]{36})\"");
    final Web web;
    final Sentinel sentinel;
    final Path outDir;

    public WebBackend(Web web, Path outDir) throws IOException { this.web = web; this.sentinel = new Sentinel(web); this.outDir = outDir; }

    static int offsetMinutes() { return -ZonedDateTime.now().getOffset().getTotalSeconds() / 60; }

    @Override public JsonNode limits() throws IOException {
        var j = web.json("POST", "/conversation/init", M.createObjectNode().putNull("conversation_id").putNull("gizmo_id").putNull("requested_default_model").putNull("system_hints")
            .put("timezone", ZoneId.systemDefault().getId()).put("timezone_offset_min", offsetMinutes()));
        var o = M.createObjectNode();
        j.path("limits_progress").forEach(l -> o.putObject(l.path("feature_name").asText()).put("remaining", l.path("remaining").asInt()).put("resetAfter", l.path("reset_after").asText()));
        o.set("_blocked", j.path("blocked_features"));
        o.set("_model_limits", j.path("model_limits"));
        return o;
    }

    @Override public Generation run(String prompt, Path ref, String chatId, long timeoutMs) throws IOException {
        var before = limits();
        var up = ref == null ? null : Upload.of(web, ref);
        var parent = chatId == null ? "client-created-root" : web.json("GET", "/conversations/" + chatId, null).path("current_node").asText();
        var since = System.currentTimeMillis() / 1000.0 - 2;
        var id = send(prompt, up, chatId, parent);
        var res = Outcome.await(web, id, since, timeoutMs);
        var g = new Generation().conversationId(id).currentNode(res.currentNode).text(res.text).quotaBefore(before).quotaAfter(limits());
        Files.createDirectories(outDir);
        for (var fileId : res.images) g.files().add(Images.save(web, outDir, fileId, id, g.files().size()));
        return g;
    }

    @Override public boolean parallelChats() { return true; }

    /** Text-only turn: no image quota read. A new chat is deleted afterwards (ChatGPT treats is_visible=false as a delete; best effort, also after a timeout) unless keep. */
    @Override public Generation chat(String prompt, String chatId, boolean keep, long timeoutMs) throws IOException {
        var parent = chatId == null ? "client-created-root" : web.json("GET", "/conversations/" + chatId, null).path("current_node").asText();
        var since = System.currentTimeMillis() / 1000.0 - 2;
        var id = send(prompt, null, chatId, parent);
        try {
            var res = Outcome.await(web, id, since, timeoutMs);
            return new Generation().conversationId(id).currentNode(res.currentNode).text(res.text);
        } finally {
            if (chatId == null && !keep)
                try { web.json("PATCH", "/conversation/" + id, M.createObjectNode().put("is_visible", false)); } catch (Exception ignored) { }
        }
    }

    ObjectNode body(String prompt, Upload up, String chatId, String parent) {
        var b = M.createObjectNode().put("action", "next").put("model", "auto").put("parent_message_id", parent).put("timezone", ZoneId.systemDefault().getId())
            .put("timezone_offset_min", offsetMinutes()).put("client_prepare_state", "success").put("is_do_not_remember", false);
        b.putArray("supported_encodings").add("v1");
        b.putObject("turn_attribution").put("turn_trigger", "composer");
        b.putObject("client_contextual_info").put("app_name", "chatgpt.com").put("app_surface", "codex_browser");
        if (chatId != null) b.put("conversation_id", chatId);
        var msg = b.putArray("messages").addObject().put("id", UUID.randomUUID().toString()).put("create_time", System.currentTimeMillis() / 1000.0).put("recipient", "all")
            .put("status", "finished_successfully").put("weight", 1);
        msg.putObject("author").put("role", "user");
        var parts = msg.putObject("content").put("content_type", up == null ? "text" : "multimodal_text").putArray("parts");
        if (up != null) parts.add(up.part());
        parts.add(prompt);
        var md = msg.putObject("metadata");
        if (up != null) md.putArray("attachments").add(up.attachment());
        return b;
    }

    String send(String prompt, Upload up, String chatId, String parent) throws IOException {
        var prep = M.createObjectNode().put("client_prepare_state", "sent").put("action", "next").put("model", "auto").put("parent_message_id", parent)
            .put("timezone", ZoneId.systemDefault().getId()).put("timezone_offset_min", offsetMinutes()).put("is_do_not_remember", false)
            .put("client_prepare_dispatch", "debounced").put("client_prepare_source", "composer_editor_state");
        if (chatId != null) prep.put("conversation_id", chatId);
        var conduit = web.json("POST", "/f/conversation/prepare", prep).path("conduit_token").asText();
        var t = sentinel.tokens();
        var stream = web.send("POST", "/f/conversation", body(prompt, up, chatId, parent), "Accept: text/event-stream", "OpenAI-Sentinel-Chat-Requirements-Token: " + t[0],
            "OpenAI-Sentinel-Proof-Token: " + t[1], "x-conduit-token: " + conduit, "x-oai-turn-trace-id: " + UUID.randomUUID(), "x-openai-web-frontend: codex_webview", "x-oai-mcp-form-version: 2").getBody();
        if (chatId != null) return chatId;
        var m = CONV.matcher(stream);
        if (!m.find()) throw new IOException("send returned no conversation id: " + stream.substring(0, Math.min(200, stream.length())).replace('\n', ' '));
        return m.group(1);
    }
}
