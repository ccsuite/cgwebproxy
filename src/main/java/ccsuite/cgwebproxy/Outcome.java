package ccsuite.cgwebproxy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/** Reads a conversation until the turn that started at `since` is finished: image file ids and the assistant's text. */
public class Outcome {
    boolean done;
    List<String> images = new ArrayList<>();
    String text = "", currentNode = "";

    static Outcome read(JsonNode conv, double since) {
        var o = new Outcome();
        o.currentNode = conv.path("current_node").asText("");
        var finished = false;
        for (var m : conv.path("messages")) {
            if (m.path("create_time").asDouble(0) < since) continue;
            var role = m.path("author").path("role").asText();
            if (role.equals("tool"))
                m.path("content").path("parts").forEach(p -> { if (p.path("content_type").asText().equals("image_asset_pointer")) o.images.add(p.path("asset_pointer").asText().replaceFirst("^.*://", "")); });
            if (role.equals("assistant")) {
                var sb = new StringBuilder();
                m.path("content").path("parts").forEach(p -> { if (p.isTextual()) sb.append(p.asText()); });
                if (m.path("content").path("content_type").asText().equals("text") && !sb.isEmpty()) o.text = sb.toString();
            }
        }
        var all = conv.path("messages");
        var last = all.size() == 0 ? null : all.get(all.size() - 1);
        for (var m : all) if (m.path("id").asText().equals(o.currentNode)) last = m;
        finished = last != null && last.path("status").asText().equals("finished_successfully") && last.path("create_time").asDouble(0) >= since;
        o.done = finished && (!o.images.isEmpty() || !o.text.isEmpty());
        return o;
    }

    static Outcome await(Web web, String id, double since, long timeoutMs) throws IOException {
        var end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            var o = read(web.json("GET", "/conversations/" + id, null), since);
            if (o.done) return o;
            try { Thread.sleep(3000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
        }
        throw new IOException("generation did not finish within " + timeoutMs / 1000 + " s (chat " + id + ")");
    }
}
