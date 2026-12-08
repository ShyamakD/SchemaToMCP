package com.schematomcp.generated;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end test of the generated server over the stdio transport.
 *
 * <p>Starts the generated MCP server, performs an initialize handshake, lists the tools and calls
 * {@code get_customer_by_id}. It verifies that stdout carries nothing but JSON-RPC responses, that
 * the initialized notification produces no line, and that closing stdin shuts the server down with
 * exit code 0.</p>
 */
class GeneratedServerStdioIT {

    private static final Duration READ_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration EXIT_TIMEOUT = Duration.ofSeconds(10);
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path tempDir;

    @Test
    void servesJsonRpcOverStdioAndExitsCleanlyOnStdinEof() throws Exception {
        try (GeneratedServerHarness harness = GeneratedServerHarness.create(tempDir);
                GeneratedServerHarness.StdioServer server = harness.startStdio()) {
            server.send(request("initialize", 1, initializeParams()));
            server.send(notification("notifications/initialized"));
            server.send(request("tools/list", 2, JSON.createObjectNode()));

            ObjectNode callParams = JSON.createObjectNode();
            callParams.put("name", "get_customer_by_id");
            callParams.set("arguments", JSON.createObjectNode().put("id", 1));
            server.send(request("tools/call", 3, callParams));

            List<JsonNode> responses = readResponses(server, 3);
            Set<Integer> ids = new HashSet<>();
            for (JsonNode response : responses) {
                assertThat(response.path("jsonrpc").asText())
                        .as("every stdout line is a JSON-RPC 2.0 message")
                        .isEqualTo("2.0");
                assertThat(response.has("id")).as("every response carries an id").isTrue();
                assertThat(ids.add(response.path("id").asInt()))
                        .as("id %s is answered exactly once", response.path("id"))
                        .isTrue();
            }
            assertThat(ids).containsExactlyInAnyOrder(1, 2, 3);

            String unexpected = server.readLine(Duration.ofSeconds(1));
            assertThat(unexpected)
                    .as("the initialized notification must not produce a line on stdout")
                    .isNull();

            JsonNode initialize = responseWithId(responses, 1);
            assertThat(initialize.path("result").path("serverInfo").path("name").asText())
                    .as("initialize result carries the server name")
                    .isNotBlank();

            JsonNode tools = responseWithId(responses, 2).path("result").path("tools");
            assertThat(tools.isArray()).isTrue();
            assertThat(tools.size())
                    .as("tools/list exposes the 16 default tools")
                    .isEqualTo(16);

            JsonNode call = responseWithId(responses, 3).path("result");
            assertThat(call.path("isError").asBoolean(false)).isFalse();
            assertThat(call.path("structuredContent").path("row").path("name").asText())
                    .as("get_customer_by_id(1) returns the first seeded customer")
                    .isEqualTo("Customer 1");

            assertThat(server.closeStdinAndWait(EXIT_TIMEOUT))
                    .as("server exits with code 0 after stdin is closed")
                    .isZero();
        }
    }

    private static List<JsonNode> readResponses(GeneratedServerHarness.StdioServer server, int count)
            throws Exception {
        List<JsonNode> responses = new ArrayList<>();
        while (responses.size() < count) {
            String line = server.readLine(READ_TIMEOUT);
            assertThat(line)
                    .as("stdout line %s of %s", responses.size() + 1, count)
                    .isNotNull();
            responses.add(parseJson(line));
        }
        return responses;
    }

    private static JsonNode parseJson(String line) {
        JsonNode node;
        try {
            node = JSON.readTree(line);
        } catch (Exception notJson) {
            throw new AssertionError("stdout must contain only JSON lines, got: " + line, notJson);
        }
        if (node == null || node.isMissingNode()) {
            throw new AssertionError("stdout must contain only JSON lines, got: " + line);
        }
        return node;
    }

    private static JsonNode responseWithId(List<JsonNode> responses, int id) {
        return responses.stream()
                .filter(response -> response.path("id").asInt() == id)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing response with id " + id));
    }

    private static String request(String method, int id, JsonNode params) throws Exception {
        ObjectNode request = JSON.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", id);
        request.put("method", method);
        request.set("params", params);
        return JSON.writeValueAsString(request);
    }

    private static String notification(String method) throws Exception {
        ObjectNode message = JSON.createObjectNode();
        message.put("jsonrpc", "2.0");
        message.put("method", method);
        return JSON.writeValueAsString(message);
    }

    private static ObjectNode initializeParams() {
        ObjectNode params = JSON.createObjectNode();
        params.put("protocolVersion", "2025-11-25");
        params.set("capabilities", JSON.createObjectNode());
        ObjectNode clientInfo = params.putObject("clientInfo");
        clientInfo.put("name", "generated-server-stdio-it");
        clientInfo.put("version", "1.0");
        return params;
    }
}
