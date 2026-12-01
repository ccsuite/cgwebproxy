package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;

import com.fasterxml.jackson.databind.JsonNode;

import lombok.Data;
import lombok.experimental.Accessors;

import static ccsuite.cgwebproxy.Tab.M;

/** A reference image attached to ChatGPT: reservation, PUT to the signed storage URL (no cookies, no bearer), claim. */
@Data @Accessors(fluent = true)
public class Upload {
    String id, name, mime, libraryFileId;
    int width, height;
    long size;

    static String mimeOf(Path p) {
        var n = p.getFileName().toString().toLowerCase();
        return n.endsWith(".jpg") || n.endsWith(".jpeg") ? "image/jpeg" : n.endsWith(".webp") ? "image/webp" : "image/png";
    }

    public static Upload of(Web web, Path file) throws IOException {
        var bytes = Files.readAllBytes(file);
        var u = new Upload().name(file.getFileName().toString()).mime(mimeOf(file)).size(bytes.length);
        var img = ImageIO.read(file.toFile());
        if (img != null) u.width(img.getWidth()).height(img.getHeight());
        var res = web.json("POST", "/files/upload_reservations", M.createObjectNode().put("intended_use_case", "my_files").put("entry_surface", "chat_composer")
            .put("requires_gizmo_id", false).put("store_in_library", true).put("library_persistence_mode", "opportunistic"));
        u.id(res.path("reservation_id").asText());
        web.bytes("PUT", res.path("upload_url").asText(), List.of("x-ms-blob-type: BlockBlob", "x-ms-version: 2020-04-08", "x-ms-blob-content-type: " + u.mime(), "Content-Type: " + u.mime()), bytes, false);
        var claim = M.createObjectNode().put("file_name", u.name()).put("file_size", u.size()).put("use_case", "multimodal").put("index_for_retrieval", false)
            .put("store_in_library", true).put("library_persistence_mode", "opportunistic").put("mime_type", u.mime()).put("entry_surface", "chat_composer");
        claim.putObject("metadata").put("store_in_library", true).put("is_project_thread", false);
        var done = web.send("POST", "/files/upload_reservations/" + u.id() + "/claim_and_finish", claim).getBody();
        if (done.startsWith("{")) u.libraryFileId(M.readTree(done).path("library_file_id").asText(null));
        return u;
    }

    /** The user message part for this image. */
    public JsonNode part() {
        return M.createObjectNode().put("content_type", "image_asset_pointer").put("asset_pointer", "sediment://" + id).put("width", width).put("height", height).put("size_bytes", size);
    }

    public JsonNode attachment() {
        var a = M.createObjectNode().put("id", id).put("mime_type", mime).put("name", name).put("size", size).put("source", "local").put("width", width).put("height", height);
        if (libraryFileId != null) a.put("library_file_id", libraryFileId);
        return a;
    }
}
