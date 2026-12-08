package com.schematomcp.ai;

import java.util.concurrent.CompletableFuture;

/**
 * Minimal asynchronous client for an OpenAI-compatible chat completion endpoint.
 *
 * <p>Implementations send a system prompt and a user prompt to a model and return its text answer.
 * The engine only uses the answer to improve tool titles and descriptions; it never derives SQL,
 * parameters or tool names from it.</p>
 */
public interface AiClient {

    /**
     * Sends one system and one user message and returns the model's text answer.
     *
     * @param system system prompt that constrains the answer format
     * @param user   user prompt containing the schema and tool facts to improve
     * @return a future completing with the model answer, or completing exceptionally on failure
     */
    CompletableFuture<String> complete(String system, String user);
}
