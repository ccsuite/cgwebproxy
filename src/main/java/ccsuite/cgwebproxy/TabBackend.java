package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import com.fasterxml.jackson.databind.JsonNode;

import static ccsuite.cgwebproxy.Tab.M;

/** Rung (b), kept as the fallback and as the way to re-learn: the logged-in tab sends, the page mints every token. */
public class TabBackend implements Backend {
    final Tab tab;
    final Path outDir;

    public TabBackend(Tab tab, Path outDir) { this.tab = tab; this.outDir = outDir; }

    @Override public JsonNode limits() throws IOException {
        tab.ensureDriver();
        return tab.evalJson("(async()=>JSON.stringify((await __cgw.limits()).limits))()", 30000);
    }

    @Override public Generation run(String prompt, Path ref, String chatId, long timeoutMs) throws IOException {
        tab.openChat(chatId);
        var args = M.createObjectNode().put("prompt", prompt).put("timeoutMs", timeoutMs);
        if (ref != null)
            args.put("refB64", Base64.getEncoder().encodeToString(Files.readAllBytes(ref))).put("refMime", Upload.mimeOf(ref)).put("refName", ref.getFileName().toString());
        var r = tab.evalJson("(async()=>{try{return JSON.stringify(await __cgw.send(" + args + "))}catch(e){return JSON.stringify({error:e.message,id:__cgw.chatId()})}})()", timeoutMs + 120000);
        if (r.has("error")) throw new IOException(r.path("error").asText() + " (chat " + r.path("id").asText("-") + ")");
        var g = new Generation().conversationId(r.path("conversationId").asText()).currentNode(r.path("currentNode").asText()).text(r.path("text").asText()).quotaBefore(r.path("before")).quotaAfter(r.path("after"));
        Files.createDirectories(outDir);
        for (var im : r.path("images")) g.files().add(save(im.path("fileId").asText(), g.conversationId(), g.files().size()));
        return g;
    }

    Path save(String fileId, String chat, int n) throws IOException {
        var img = tab.evalJson("(async()=>JSON.stringify(await __cgw.image(" + M.valueToTree(fileId) + "," + M.valueToTree(chat) + ")))()", 120000);
        var ext = img.path("mime").asText("image/png").contains("jpeg") ? ".jpg" : ".png";
        return Images.write(outDir, chat, n, ext, Base64.getDecoder().decode(img.path("b64").asText()));
    }
}
