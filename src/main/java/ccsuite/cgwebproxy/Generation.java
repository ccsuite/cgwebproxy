package ccsuite.cgwebproxy;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

import lombok.Data;
import lombok.experimental.Accessors;

/** What one send produced: the chat to continue, the text, the saved images, and the quota left. */
@Data @Accessors(fluent = true)
public class Generation {
    String conversationId, currentNode, text;
    List<Path> files = new ArrayList<>();
    JsonNode quotaBefore, quotaAfter;

    public int imagesUsed() {
        return quotaBefore == null || quotaAfter == null ? -1 : quotaBefore.path("image_gen").path("remaining").asInt() - quotaAfter.path("image_gen").path("remaining").asInt();
    }
}
