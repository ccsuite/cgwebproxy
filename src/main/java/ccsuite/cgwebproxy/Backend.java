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

    /**
     * Text only, no quota reading. A new chat when chatId is null, else the next turn of that chat. A new chat is deleted on
     * ChatGPT afterwards unless keep is true (deleted for good: it cannot be continued), and a continued chat is never deleted. Backends may override to skip the extra calls.
     */
    default Generation chat(String prompt, String chatId, boolean keep, long timeoutMs) throws IOException { return run(prompt, null, chatId, timeoutMs); }

    /** True when several chat() calls may run at the same time. False (the default) makes Cgw run them one at a time, like generate(). */
    default boolean parallelChats() { return false; }
}
