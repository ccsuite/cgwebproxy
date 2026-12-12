package ccsuite.cgwebproxy;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

import io.javalin.Javalin;

import static ccsuite.cgwebproxy.Tab.M;

/** POST /v1/chat/completions and Cgw.chat against a fake backend: no network, no ChatGPT account. */
class ChatCompletionsTest {
    /** Records what it was asked and counts quota reads; answers "answer to: <prompt>". */
    static class FakeBackend implements Backend {
        final AtomicInteger limitsCalls = new AtomicInteger();
        volatile String lastPrompt;
        volatile IOException failWith;

        @Override public JsonNode limits() { limitsCalls.incrementAndGet(); return M.createObjectNode(); }

        @Override public Generation run(String prompt, Path ref, String chatId, long timeoutMs) { throw new AssertionError("chat must not use run()"); }

        @Override public Generation chat(String prompt, long timeoutMs) throws IOException {
            if (failWith != null) throw failWith;
            lastPrompt = prompt;
            return new Generation().conversationId("conv-1").text("answer to: " + prompt);
        }
    }

    FakeBackend backend;
    Javalin app;
    HttpClient http = HttpClient.newHttpClient();

    @BeforeEach void start(@TempDir Path dir) {
        backend = new FakeBackend();
        app = new Server(new Cgw(backend, 2, new UsageLog(dir.resolve("usage.jsonl"), "T1")), 5000).start(0);
    }

    @AfterEach void stop() { app.stop(); }

    HttpResponse<String> post(String json) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + "/v1/chat/completions"))
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void answerComesBackAsChoiceZeroMessageContent() throws Exception {
        var r = post("{\"messages\":[{\"role\":\"user\",\"content\":\"hello\"}]}");
        assertEquals(200, r.statusCode());
        var j = M.readTree(r.body());
        assertEquals("chat.completion", j.path("object").asText());
        assertEquals("assistant", j.path("choices").path(0).path("message").path("role").asText());
        assertEquals("answer to: hello", j.path("choices").path(0).path("message").path("content").asText());
        assertEquals("stop", j.path("choices").path(0).path("finish_reason").asText());
    }

    @Test void systemMessageGoesFirstAndIsLabelled() throws Exception {
        post("{\"messages\":[{\"role\":\"system\",\"content\":\"Be terse.\"},{\"role\":\"user\",\"content\":\"Q\"}]}");
        var p = backend.lastPrompt;
        assertTrue(p.startsWith("Instructions (follow them for the whole answer):\nBe terse."), p);
        assertTrue(p.endsWith("Q"), p);
    }

    @Test void textPartsInAnArrayAreJoined() throws Exception {
        post("{\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"a\"},{\"type\":\"text\",\"text\":\"b\"}]}]}");
        assertEquals("ab", backend.lastPrompt);
    }

    @Test void imageContentIsRefusedWith400() throws Exception {
        var r = post("{\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"image_url\",\"image_url\":{\"url\":\"data:image/png;base64,AA\"}}]}]}");
        assertEquals(400, r.statusCode());
        assertNull(backend.lastPrompt);
    }

    @Test void noMessagesIs400() throws Exception {
        assertEquals(400, post("{\"messages\":[]}").statusCode());
        assertEquals(400, post("{}").statusCode());
    }

    @Test void upstreamFailureIs502() throws Exception {
        backend.failWith = new IOException("session expired");
        var r = post("{\"messages\":[{\"role\":\"user\",\"content\":\"x\"}]}");
        assertEquals(502, r.statusCode());
        assertTrue(r.body().contains("session expired"));
    }

    @Test void chatNeverReadsTheImageQuota() throws Exception {
        post("{\"messages\":[{\"role\":\"user\",\"content\":\"x\"}]}");
        assertEquals(0, backend.limitsCalls.get());
    }

    @Test void chatIsLoggedWithoutThePrompt(@TempDir Path dir) throws Exception {
        var file = dir.resolve("u.jsonl");
        new Cgw(backend, 2, new UsageLog(file, "T1")).chat("secret prompt text", 1000);
        var log = java.nio.file.Files.readString(file);
        assertTrue(log.contains("\"chat\""), log);
        assertFalse(log.contains("secret prompt text"), log);
    }

    @Test void defaultBackendChatIsATextOnlyRunInANewChat() throws Exception {
        var seen = new Object[3];
        Backend b = new Backend() {
            public JsonNode limits() { return M.createObjectNode(); }
            public Generation run(String prompt, Path ref, String chatId, long t) { seen[0] = prompt; seen[1] = ref; seen[2] = chatId; return new Generation().text("ok"); }
        };
        assertEquals("ok", b.chat("hi", 1000).text());
        assertEquals("hi", seen[0]);
        assertNull(seen[1]);
        assertNull(seen[2]);
    }
}
