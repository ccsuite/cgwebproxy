package ccsuite.cgwebproxy;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import cdpai.curlimpersonate.Reply;

import static ccsuite.cgwebproxy.Tab.M;

/** WebBackend.chat against a scripted fake of chatgpt.com: the exact request sequence, no network, no account. */
class WebBackendChatTest {
    static final String NEW_ID = "11111111-2222-3333-4444-555555555555";
    static final String OLD_ID = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";

    /** Answers each backend call from a script and records "METHOD path". Only send() is overridden; json() goes through it. */
    static class FakeWeb extends Web {
        final List<String> calls = new ArrayList<>();
        final List<JsonNode> bodies = new ArrayList<>();
        boolean answerFinishes = true, sendHasNoId;
        String answer = "[1]";

        FakeWeb() { super(Session.create("T1"), "chrome152"); }

        Reply reply(String body) { var r = new Reply(); r.setStatus(200); r.setBody(body); return r; }

        @Override public Reply send(String method, String path, Object body, String... extra) throws IOException {
            calls.add(method + " " + path);
            bodies.add(body instanceof JsonNode n ? n : null);
            return switch (method + " " + path) {
                case "POST /f/conversation/prepare" -> reply("{\"conduit_token\":\"ct\"}");
                case "POST /sentinel/chat-requirements/prepare" -> reply("{\"prepare_token\":\"pt\",\"proofofwork\":{\"required\":false}}");
                case "POST /sentinel/chat-requirements/finalize" -> reply("{\"token\":\"tok\"}");
                case "POST /f/conversation" -> reply(sendHasNoId ? "data: {}" : "data: {\"conversation_id\": \"" + NEW_ID + "\"}");
                case "PATCH /conversation/" + NEW_ID, "PATCH /conversation/" + OLD_ID -> reply("{\"success\":true}");
                default -> {
                    if (!method.equals("GET") || !path.startsWith("/conversations/")) throw new IOException("unexpected call: " + method + " " + path);
                    yield reply(conversation().toString());
                }
            };
        }

        ObjectNode conversation() {
            var c = M.createObjectNode().put("current_node", "n2");
            var now = System.currentTimeMillis() / 1000.0;
            var msgs = c.putArray("messages");
            msgs.addObject().put("id", "n1").put("create_time", now).putObject("author").put("role", "user");
            var a = msgs.addObject().put("id", "n2").put("create_time", now).put("status", answerFinishes ? "finished_successfully" : "in_progress");
            a.putObject("author").put("role", "assistant");
            a.putObject("content").put("content_type", "text").putArray("parts").add(answerFinishes ? answer : "");
            return c;
        }

        JsonNode sentConversationBody() {
            for (var i = 0; i < calls.size(); i++) if (calls.get(i).equals("POST /f/conversation")) return bodies.get(i);
            return fail("no POST /f/conversation was made: " + calls);
        }

        long count(String call) { return calls.stream().filter(call::equals).count(); }
    }

    FakeWeb web;
    WebBackend backend;

    @BeforeEach void setUp(@TempDir Path dir) throws Exception {
        web = new FakeWeb();
        backend = new WebBackend(web, dir);
    }

    @Test void newChatSendsOneTextMessageFromTheRootAndReturnsTheAnswer() throws Exception {
        var g = backend.chat("What is 1+1?", null, false, 5000);
        assertEquals("[1]", g.text());
        assertEquals(NEW_ID, g.conversationId());
        assertEquals("n2", g.currentNode());
        var body = web.sentConversationBody();
        assertEquals("client-created-root", body.path("parent_message_id").asText());
        assertFalse(body.has("conversation_id"));
        var content = body.path("messages").path(0).path("content");
        assertEquals("text", content.path("content_type").asText());
        assertEquals("What is 1+1?", content.path("parts").path(0).asText());
        assertEquals(1, content.path("parts").size(), "no attachment part for a text chat");
    }

    @Test void chatNeverReadsTheImageQuota() throws Exception {
        backend.chat("x", null, false, 5000);
        assertFalse(web.calls.contains("POST /conversation/init"), web.calls.toString());
    }

    @Test void aNewChatIsDeletedAfterTheAnswer() throws Exception {
        backend.chat("x", null, false, 5000);
        assertEquals(1, web.count("PATCH /conversation/" + NEW_ID), web.calls.toString());
        var patch = web.bodies.get(web.calls.indexOf("PATCH /conversation/" + NEW_ID));
        assertFalse(patch.path("is_visible").asBoolean(true));
        assertEquals("PATCH /conversation/" + NEW_ID, web.calls.get(web.calls.size() - 1), "the delete comes last");
    }

    @Test void keepLeavesTheChatAlone() throws Exception {
        backend.chat("x", null, true, 5000);
        assertTrue(web.calls.stream().noneMatch(c -> c.startsWith("PATCH")), web.calls.toString());
    }

    @Test void continuingSendsTheNextTurnOnTheChatsCurrentNodeAndNeverDeletes() throws Exception {
        var g = backend.chat("and then?", OLD_ID, false, 5000);
        assertEquals(OLD_ID, g.conversationId());
        assertEquals("GET /conversations/" + OLD_ID, web.calls.get(0), "reads the chat's current node first");
        var body = web.sentConversationBody();
        assertEquals(OLD_ID, body.path("conversation_id").asText());
        assertEquals("n2", body.path("parent_message_id").asText());
        assertTrue(web.calls.stream().noneMatch(c -> c.startsWith("PATCH")), web.calls.toString());
    }

    @Test void aTimedOutNewChatIsStillDeleted() {
        web.answerFinishes = false;
        var e = assertThrows(IOException.class, () -> backend.chat("x", null, false, 300));
        assertTrue(e.getMessage().contains("did not finish"), e.getMessage());
        assertEquals(1, web.count("PATCH /conversation/" + NEW_ID), web.calls.toString());
    }

    @Test void aSendWithoutAConversationIdFails() {
        web.sendHasNoId = true;
        var e = assertThrows(IOException.class, () -> backend.chat("x", null, false, 5000));
        assertTrue(e.getMessage().contains("no conversation id"), e.getMessage());
    }

    @Test void aFailingDeleteDoesNotLoseTheAnswer() throws Exception {
        var failing = new FakeWeb() {
            @Override public Reply send(String method, String path, Object body, String... extra) throws IOException {
                if (method.equals("PATCH")) throw new IOException("HTTP 500");
                return super.send(method, path, body, extra);
            }
        };
        var g = new WebBackend(failing, Path.of(System.getProperty("java.io.tmpdir"))).chat("x", null, false, 5000);
        assertEquals("[1]", g.text());
    }

    @Test void webBackendRunsChatsInParallel() { assertTrue(backend.parallelChats()); }
}
