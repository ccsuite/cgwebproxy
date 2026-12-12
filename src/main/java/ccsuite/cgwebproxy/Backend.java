package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.file.Path;

import com.fasterxml.jackson.databind.JsonNode;

/** Where a generation actually runs: straight over HTTP (WebBackend) or inside a logged-in tab (TabBackend, the fallback). */
public interface Backend {
    /** feature -> {remaining, resetAfter} */
    JsonNode limits() throws IOException;

    /** Sends one prompt (new chat when chatId is null), saves the images, returns the result with quota before and after. */
    Generation run(String prompt, Path ref, String chatId, long timeoutMs) throws IOException;

    /** Text only, new chat, no quota reading. Backends may override to skip the extra calls. */
    default Generation chat(String prompt, long timeoutMs) throws IOException { return run(prompt, null, null, timeoutMs); }
}
