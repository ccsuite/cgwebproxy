package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.javalin.Javalin;
import io.javalin.http.Context;

import static ccsuite.cgwebproxy.Tab.M;

/** Local, localhost-only, OpenAI-shaped: GET /v1/usage, POST /v1/images/generations (json), POST /v1/images/edits (multipart), POST /v1/chat/completions (text). */
public class Server {
    final Cgw cgw;
    final long timeoutMs;

    public Server(Cgw cgw, long timeoutMs) { this.cgw = cgw; this.timeoutMs = timeoutMs; }

    public Javalin start(int port) {
        var app = Javalin.create(c -> c.showJavalinBanner = false);
        app.get("/health", ctx -> ctx.result("ok"));
        app.get("/v1/usage", ctx -> ctx.json(cgw.usage()));
        app.post("/v1/images/generations", this::generations);
        app.post("/v1/images/edits", this::edits);
        app.post("/v1/chat/completions", this::completions);
        app.exception(QuotaException.class, (e, ctx) -> ctx.status(429).json(err("quota_exhausted", e.getMessage())));
        app.exception(JsonProcessingException.class, (e, ctx) -> ctx.status(400).json(err("invalid_request", "body is not valid JSON")));
        app.exception(IOException.class, (e, ctx) -> ctx.status(502).json(err("upstream_failed", e.getMessage())));
        return app.start("127.0.0.1", port);
    }

    /**
     * OpenAI-shaped text chat: the messages become one prompt (system first), the answer is choices[0].message.content. Text only.
     * Extra fields: "chat_id" continues that conversation (send only the NEW message then, the chat already holds the earlier ones),
     * "keep": true keeps a new chat; by default it is deleted after the answer and cannot be continued. The reply carries "conversation_id" to continue with.
     */
    void completions(Context ctx) throws IOException {
        var sb = new StringBuilder();
        var request = M.readTree(ctx.body());
        for (var m : request.path("messages")) {
            var c = m.path("content");
            var text = new StringBuilder();
            if (c.isTextual()) text.append(c.asText());
            else for (var p : c) {
                if (!p.path("type").asText("text").equals("text")) { ctx.status(400).json(err("invalid_request", "text only: images are not supported on chat/completions")); return; }
                text.append(p.path("text").asText());
            }
            if (m.path("role").asText("user").equals("system")) sb.append("Instructions (follow them for the whole answer):\n").append(text).append("\n\n");
            else sb.append(text).append("\n\n");
        }
        if (sb.isEmpty()) { ctx.status(400).json(err("invalid_request", "messages required")); return; }
        var g = cgw.chat(sb.toString().strip(), request.path("chat_id").asText(null), request.path("keep").asBoolean(false), timeoutMs);
        var out = M.createObjectNode().put("id", "chatcmpl-" + g.conversationId()).put("object", "chat.completion").put("created", System.currentTimeMillis() / 1000).put("model", "chatgpt-web")
            .put("conversation_id", g.conversationId()).put("last_message_id", g.currentNode());
        // OpenAI wraps the answer as choices[0].message.content
        var message = M.createObjectNode().put("role", "assistant").put("content", g.text());
        var choice = M.createObjectNode().put("index", 0).put("finish_reason", "stop");
        choice.set("message", message);
        out.putArray("choices").add(choice);
        ctx.json(out);
    }

    void generations(Context ctx) throws IOException {
        var body = M.readTree(ctx.body());
        Path ref = null;
        if (body.hasNonNull("image_b64")) ref = Files.write(Files.createTempFile("cgw-ref", ".png"), Base64.getDecoder().decode(body.get("image_b64").asText()));
        reply(ctx, body.path("prompt").asText(), ref, body.path("chat_id").asText(null), body.path("response_format").asText("b64_json"));
    }

    void edits(Context ctx) throws IOException {
        var up = ctx.uploadedFile("image");
        Path ref = null;
        if (up != null) { ref = Files.createTempFile("cgw-ref", up.extension()); Files.copy(up.content(), ref, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        reply(ctx, ctx.formParam("prompt"), ref, ctx.formParam("chat_id"), ctx.formParam("response_format") == null ? "b64_json" : ctx.formParam("response_format"));
    }

    void reply(Context ctx, String prompt, Path ref, String chatId, String format) throws IOException {
        if (prompt == null || prompt.isBlank()) { ctx.status(400).json(err("invalid_request", "prompt required")); return; }
        try {
            var g = cgw.generate(prompt, ref, chatId, timeoutMs);
            var out = M.createObjectNode().put("created", System.currentTimeMillis() / 1000).put("conversation_id", g.conversationId()).put("last_message_id", g.currentNode()).put("text", g.text());
            var data = out.putArray("data");
            for (var f : g.files()) {
                ObjectNode d = data.addObject().put("path", f.toString());
                if ("b64_json".equals(format)) d.put("b64_json", Base64.getEncoder().encodeToString(Files.readAllBytes(f)));
            }
            var left = g.quotaAfter().path("image_gen");
            out.putObject("usage").put("images_used", g.imagesUsed()).put("image_gen_remaining", left.path("remaining").asInt()).put("image_gen_resets", left.path("resetAfter").asText());
            ctx.json(out);
        } finally { if (ref != null) Files.deleteIfExists(ref); }
    }

    static JsonNode err(String type, String msg) { return M.createObjectNode().set("error", M.createObjectNode().put("type", type).put("message", msg)); }
}
