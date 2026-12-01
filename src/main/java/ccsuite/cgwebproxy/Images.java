package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Downloads a generated image: files/download gives a signed estuary link, which gives the bytes. */
public class Images {
    static Path save(Web web, Path dir, String fileId, String chat, int n) throws IOException {
        var info = web.json("GET", "/files/download/" + fileId + "?conversation_id=" + chat + "&download_intent=false", null);
        var bytes = web.bytes("GET", info.path("download_url").asText(), List.of(), null, true);
        var jpeg = bytes.length > 2 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8;
        return write(dir, chat, n, jpeg ? ".jpg" : ".png", bytes);
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC);

    /** The one place images are named and written: UTC time to the millisecond, the FULL chat id, the image index. Never overwrites: CREATE_NEW, and on a clash a -2, -3 ... suffix. */
    static Path write(Path dir, String chat, int n, String ext, byte[] bytes) throws IOException {
        var base = STAMP.format(Instant.now()) + "-" + chat + "-" + n;
        for (var k = 1; ; k++) {
            var f = dir.resolve(base + (k == 1 ? "" : "-" + k) + ext);
            try {
                Files.write(f, bytes, StandardOpenOption.CREATE_NEW);
                return f;
            } catch (FileAlreadyExistsException e) {
                // try the next suffix
            }
        }
    }
}
