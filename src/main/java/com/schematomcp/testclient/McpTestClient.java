package com.schematomcp.testclient;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Asynchronous JSON-RPC client for a generated MCP server running over HTTP.
 *
 * <p>Every request is sent with {@link HttpClient#sendAsync} and carries an incrementing integer
 * id. Network errors, malformed responses and non-2xx HTTP statuses complete the returned future
 * exceptionally.</p>
 */
public final class McpTestClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PROTOCOL_VERSION = "2025-11-25";
    private static final String CLIENT_NAME = "schema-to-mcp-test";
    private static final String CLIENT_VERSION = "1.0.0";

    private final URI mcpUri;
    private final HttpClient http;
    private final AtomicInteger nextId = new AtomicInteger();

    /**
     * Creates a client with a shared default {@link HttpClient}.
     *
     * @param mcpUri absolute URL of the server's {@code /mcp} endpoint
     * @throws NullPointerException if {@code mcpUri} is {@code null}
     */
    public McpTestClient(URI mcpUri) {
        this(mcpUri, HttpClient.newHttpClient());
    }

    /**
     * Creates a client with an explicit HTTP client.
     *
     * @param mcpUri absolute URL of the server's {@code /mcp} endpoint
     * @param http   HTTP client used to send requests
     * @throws NullPointerException if {@code mcpUri} or {@code http} is {@code null}
     */
    public McpTestClient(URI mcpUri, HttpClient http) {
        this.mcpUri = Objects.requireNonNull(mcpUri, "mcpUri");
        this.http = Objects.requireNonNull(http, "http");
    }

    /**
     * Sends the MCP {@code initialize} request.
     *
     * @return a future completing with the exchange, or exceptionally on failure
     */
    public CompletableFuture<Exchange> initialize() {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("protocolVersion", PROTOCOL_VERSION);
        ObjectNode clientInfo = params.putObject("clientInfo");
        clientInfo.put("name", CLIENT_NAME);
        clientInfo.put("version", CLIENT_VERSION);
        return post(request("initialize", nextId(), params), false);
    }

    /**
     * Sends the {@code notifications/initialized} notification.
     *
     * <p>The generated server answers with HTTP 202 and no body, so the returned response node is
     * a missing node in that case.</p>
     *
     * @return a future completing with the exchange, or exceptionally on failure
     */
    public CompletableFuture<Exchange> notifyInitialized() {
        return post(request("notifications/initialized", null, null), true);
    }

    /**
     * Sends the MCP {@code tools/list} request.
     *
     * @return a future completing with the exchange, or exceptionally on failure
     */
    public CompletableFuture<Exchange> listTools() {
        return post(request("tools/list", nextId(), null), false);
    }

    /**
     * Sends a MCP {@code tools/call} request.
     *
     * @param name      tool name
     * @param arguments JSON argument object; {@code null} is sent as an empty object
     * @return a future completing with the exchange, or exceptionally on failure
     * @throws NullPointerException if {@code name} is {@code null}
     */
    public CompletableFuture<Exchange> callTool(String name, ObjectNode arguments) {
        Objects.requireNonNull(name, "name");
        ObjectNode params = MAPPER.createObjectNode();
        params.put("name", name);
        params.set("arguments", arguments == null ? MAPPER.createObjectNode() : arguments);
        return post(request("tools/call", nextId(), params), false);
    }

    /**
     * Reads tool metadata from a {@code tools/list} response.
     *
     * @param response parsed JSON-RPC response, or {@code null}
     * @return the listed tools; empty when the response contains no tool array
     */
    public static List<ToolInfo> parseTools(JsonNode response) {
        if (response == null) {
            return List.of();
        }
        JsonNode tools = response.path("result").path("tools");
        if (!tools.isArray()) {
            return List.of();
        }
        List<ToolInfo> result = new ArrayList<>();
        for (JsonNode tool : tools) {
            JsonNode schema = tool.get("inputSchema");
            ObjectNode inputSchema = schema != null && schema.isObject()
                    ? (ObjectNode) schema : MAPPER.createObjectNode();
            result.add(new ToolInfo(textOrNull(tool.get("name")), textOrNull(tool.get("title")),
                    textOrNull(tool.get("description")), inputSchema));
        }
        return result;
    }

    /**
     * Reports whether a response represents an error.
     *
     * @param response parsed JSON-RPC response, or {@code null}
     * @return {@code true} when the response has a top-level {@code error} or
     *         {@code result.isError} is {@code true}
     */
    public static boolean isError(JsonNode response) {
        if (response == null) {
            return false;
        }
        if (response.has("error")) {
            return true;
        }
        return response.path("result").path("isError").asBoolean(false);
    }

    /**
     * Pretty-prints a JSON string with Jackson's default indentation.
     *
     * @param json JSON text
     * @return the pretty-printed text, or the input unchanged when it is not valid JSON
     */
    public static String pretty(String json) {
        if (json == null || json.isBlank()) {
            return json;
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            if (node == null) {
                return json;
            }
            return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(node);
        } catch (JsonProcessingException | RuntimeException e) {
            return json;
        }
    }

    private CompletableFuture<Exchange> post(ObjectNode request, boolean allowEmptyResponse) {
        String requestJson;
        try {
            requestJson = MAPPER.writeValueAsString(request);
        } catch (JsonProcessingException e) {
            return CompletableFuture.failedFuture(
                    new IOException("Could not serialize JSON-RPC request", e));
        }
        HttpRequest httpRequest = HttpRequest.newBuilder(mcpUri)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestJson, StandardCharsets.UTF_8))
                .build();
        long start = System.nanoTime();
        return http.sendAsync(httpRequest,
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .thenApply(response -> {
                    long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                    int status = response.statusCode();
                    if (status < 200 || status >= 300) {
                        throw new CompletionException(
                                new IOException("Server returned HTTP " + status));
                    }
                    String body = response.body();
                    if (body == null) {
                        body = "";
                    }
                    JsonNode node;
                    if (body.isBlank()) {
                        if (!allowEmptyResponse) {
                            throw new CompletionException(
                                    new IOException("Server returned an empty response"));
                        }
                        node = MissingNode.getInstance();
                    } else {
                        try {
                            node = MAPPER.readTree(body);
                        } catch (JsonProcessingException e) {
                            throw new CompletionException(
                                    new IOException("Server returned invalid JSON", e));
                        }
                    }
                    return new Exchange(requestJson, body, node, millis, status);
                });
    }

    private ObjectNode request(String method, Integer id, ObjectNode params) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("jsonrpc", "2.0");
        if (id != null) {
            node.put("id", id);
        }
        node.put("method", method);
        if (params != null) {
            node.set("params", params);
        }
        return node;
    }

    private int nextId() {
        return nextId.incrementAndGet();
    }

    private static String textOrNull(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }
}
