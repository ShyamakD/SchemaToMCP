package com.schematomcp.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * {@link AiClient} that talks to an OpenAI-compatible {@code /chat/completions} endpoint.
 *
 * <p>Requests are sent asynchronously with {@link HttpClient#sendAsync}. A single retry is made
 * after a short delay when the server answers with HTTP 429 or any 5xx status. Every failure
 * message is sanitized so it can never contain the configured API key.</p>
 */
public final class OpenAiCompatibleClient implements AiClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration DEFAULT_RETRY_DELAY = Duration.ofMillis(500);

    private final AiConfig config;
    private final HttpClient http;
    private final Duration timeout;
    private final Duration retryDelay;

    /**
     * Creates a client with default transport settings: a new {@link HttpClient}, a 30 second
     * timeout and a 500 millisecond retry delay.
     *
     * @param config endpoint configuration
     * @throws NullPointerException if {@code config} is {@code null}
     */
    public OpenAiCompatibleClient(AiConfig config) {
        this(config, HttpClient.newHttpClient(), DEFAULT_TIMEOUT, DEFAULT_RETRY_DELAY);
    }

    /**
     * Creates a client with explicit transport settings.
     *
     * @param config     endpoint configuration
     * @param http       HTTP client used to send requests
     * @param timeout    per-request timeout; {@code null} means 30 seconds
     * @param retryDelay delay before the single retry; {@code null} means 500 milliseconds
     * @throws NullPointerException if {@code config} or {@code http} is {@code null}
     */
    public OpenAiCompatibleClient(AiConfig config, HttpClient http, Duration timeout,
                                  Duration retryDelay) {
        this.config = Objects.requireNonNull(config, "config");
        this.http = Objects.requireNonNull(http, "http");
        this.timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
        this.retryDelay = retryDelay == null ? DEFAULT_RETRY_DELAY : retryDelay;
    }

    /**
     * Sends one chat completion request and returns the first choice's message content.
     *
     * @param system system prompt
     * @param user   user prompt
     * @return a future completing with the answer text, or exceptionally on failure
     */
    @Override
    public CompletableFuture<String> complete(String system, String user) {
        HttpRequest request;
        try {
            request = request(system, user);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(failure("Could not build AI request", e));
        }
        return send(request, system, user, true);
    }

    private CompletableFuture<String> send(HttpRequest request, String system, String user,
                                           boolean mayRetry) {
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .handle((response, error) -> {
                    if (error != null) {
                        return Outcome.failed(failure("AI request failed", unwrap(error)), false);
                    }
                    int status = response.statusCode();
                    if (status >= 200 && status < 300) {
                        try {
                            return Outcome.ok(parse(response.body()));
                        } catch (RuntimeException e) {
                            return Outcome.failed(failure("Malformed AI response", e), false);
                        }
                    }
                    boolean retryable = status == 429 || status >= 500;
                    return Outcome.failed(
                            failure("AI request failed with HTTP " + status, null), retryable);
                })
                .thenCompose(outcome -> {
                    if (outcome.content() != null) {
                        return CompletableFuture.completedFuture(outcome.content());
                    }
                    if (outcome.retryable() && mayRetry) {
                        return retryLater(system, user);
                    }
                    return CompletableFuture.failedFuture(outcome.error());
                });
    }

    private CompletableFuture<String> retryLater(String system, String user) {
        CompletableFuture<String> result = new CompletableFuture<>();
        Executor delayed = CompletableFuture.delayedExecutor(
                Math.max(0L, retryDelay.toMillis()), TimeUnit.MILLISECONDS);
        delayed.execute(() -> {
            HttpRequest request;
            try {
                request = request(system, user);
            } catch (RuntimeException e) {
                result.completeExceptionally(failure("Could not build AI request", e));
                return;
            }
            send(request, system, user, false).whenComplete((value, error) -> {
                if (error != null) {
                    result.completeExceptionally(error);
                } else {
                    result.complete(value);
                }
            });
        });
        return result;
    }

    private HttpRequest request(String system, String user) {
        String json;
        try {
            json = MAPPER.writeValueAsString(payload(system, user));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize AI request");
        }
        return HttpRequest.newBuilder(URI.create(config.baseUrl() + "/chat/completions"))
                .timeout(timeout)
                .header("Authorization", "Bearer " + config.apiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
    }

    private ObjectNode payload(String system, String user) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("model", config.model());
        root.put("temperature", 0.2);
        ArrayNode messages = root.putArray("messages");
        ObjectNode systemMessage = messages.addObject();
        systemMessage.put("role", "system");
        systemMessage.put("content", system == null ? "" : system);
        ObjectNode userMessage = messages.addObject();
        userMessage.put("role", "user");
        userMessage.put("content", user == null ? "" : user);
        return root;
    }

    private static String parse(String body) {
        JsonNode root;
        try {
            root = MAPPER.readTree(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("AI answer was not valid JSON");
        }
        if (root == null) {
            throw new IllegalStateException("AI answer was empty");
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new IllegalStateException("AI answer contained no choices");
        }
        JsonNode content = choices.get(0).path("message").get("content");
        if (content == null || content.isNull() || !content.isTextual()) {
            throw new IllegalStateException("AI answer contained no message content");
        }
        return content.asText();
    }

    private RuntimeException failure(String message, Throwable cause) {
        String detail = cause == null ? "" : ": " + describe(cause);
        return new IllegalStateException(sanitize(message + detail));
    }

    private String sanitize(String message) {
        String key = config.apiKey();
        if (key == null || key.isEmpty()) {
            return message;
        }
        return message.replace(key, "***");
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank()
                ? throwable.getClass().getSimpleName() : message;
    }

    private static Throwable unwrap(Throwable throwable) {
        Throwable current = throwable;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private record Outcome(String content, RuntimeException error, boolean retryable) {

        static Outcome ok(String content) {
            return new Outcome(content, null, false);
        }

        static Outcome failed(RuntimeException error, boolean retryable) {
            return new Outcome(null, error, retryable);
        }
    }
}
