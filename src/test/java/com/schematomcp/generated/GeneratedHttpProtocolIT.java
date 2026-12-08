package com.schematomcp.generated;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.schematomcp.generated.GeneratedServerHarness.RunningHttp;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end test of the generated MCP server's JSON-RPC protocol over HTTP.
 *
 * <p>Exercises version negotiation, tool discovery, argument validation, error codes,
 * notifications, stateless calls and transport headers from SPEC sections 10.4, 10.5 and 16.</p>
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class GeneratedHttpProtocolIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Map<String, String> JSON_HEADERS = Map.of("Content-Type", "application/json");
    private static final List<String> EXPECTED_TOOLS = List.of(
            "get_customer_by_id",
            "get_customer_by_email",
            "list_customers",
            "list_customers_by_country",
            "get_order_item_by_order_id_and_product_id",
            "list_order_items",
            "list_order_items_by_order_id",
            "list_order_items_by_product_id",
            "get_order_by_id",
            "list_orders",
            "list_orders_by_customer_id",
            "list_orders_by_status",
            "get_product_by_id",
            "get_product_by_sku",
            "list_products",
            "list_products_by_active");

    @TempDir
    static Path tempDir;

    private static GeneratedServerHarness harness;
    private static RunningHttp http;

    @BeforeAll
    static void startServer() throws Exception {
        harness = GeneratedServerHarness.create(tempDir);
        http = harness.startHttp();
    }

    @AfterAll
    static void stopServer() throws Exception {
        if (http != null) {
            http.close();
            http = null;
        }
        if (harness != null) {
            harness.close();
            harness = null;
        }
    }

    @Test
    @Order(1)
    void toolsCallWorksWithoutInitialize() {
        JsonNode response = http.call("list_products", MAPPER.createObjectNode().put("limit", 1));

        assertThat(response.path("error").isMissingNode()).as("response %s", response).isTrue();
        JsonNode result = response.path("result");
        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(result.path("content").path(0).path("type").asText()).isEqualTo("text");
        assertThat(result.path("structuredContent").path("rows").size()).isEqualTo(1);
    }

    @Test
    void initializeNegotiatesVersions() {
        assertThat(initialize("2025-11-25")).isEqualTo("2025-11-25");
        assertThat(initialize("2025-06-18")).isEqualTo("2025-06-18");
        assertThat(initialize("1999-01-01")).isEqualTo("2025-11-25");
    }

    @Test
    void pingReturnsAnEmptyResult() {
        JsonNode response = http.rpc("ping", null);

        assertThat(response.path("result").isObject()).isTrue();
        assertThat(response.path("result").size()).isZero();
    }

    @Test
    void toolsListExposesTheSixteenDefaultTools() {
        var response = http.post("/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\"}", JSON_HEADERS);

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body()).doesNotContain("password_hash");
        JsonNode tools = response.json().path("result").path("tools");
        assertThat(tools.isArray()).isTrue();
        assertThat(tools.size()).isEqualTo(16);

        List<String> names = new ArrayList<>();
        for (JsonNode tool : tools) {
            String name = tool.path("name").asText();
            names.add(name);
            JsonNode schema = tool.path("inputSchema");
            assertThat(schema.path("type").asText()).as("schema type of %s", name).isEqualTo("object");
            assertThat(schema.path("additionalProperties").isBoolean())
                    .as("additionalProperties of %s", name).isTrue();
            assertThat(schema.path("additionalProperties").asBoolean())
                    .as("additionalProperties of %s", name).isFalse();
            assertThat(tool.path("annotations").path("readOnlyHint").asBoolean())
                    .as("readOnlyHint of %s", name).isTrue();
        }
        assertThat(names).containsExactlyInAnyOrderElementsOf(EXPECTED_TOOLS);

        JsonNode statusEnum = tool(tools, "list_orders_by_status")
                .path("inputSchema").path("properties").path("status").path("enum");
        List<String> enumValues = new ArrayList<>();
        statusEnum.forEach(value -> enumValues.add(value.asText()));
        assertThat(enumValues).containsExactlyInAnyOrder("pending", "paid", "shipped", "cancelled");
    }

    @Test
    void unknownMethodReturnsMethodNotFound() {
        JsonNode response = http.rpc("no/such/method", null);

        assertThat(response.path("error").path("code").asInt()).isEqualTo(-32601);
    }

    @Test
    void malformedJsonReturnsParseError() {
        var response = http.post("/mcp", "{\"jsonrpc\":\"2.0\",", JSON_HEADERS);

        assertThat(response.json()).isNotNull();
        assertThat(response.json().path("error").path("code").asInt()).isEqualTo(-32700);
    }

    @Test
    void nonObjectPayloadReturnsInvalidRequest() {
        for (String body : List.of("[1,2]", "42")) {
            var response = http.post("/mcp", body, JSON_HEADERS);
            assertThat(response.json()).as("body %s", body).isNotNull();
            assertThat(response.json().path("error").path("code").asInt())
                    .as("body %s", body).isEqualTo(-32600);
        }
    }

    @Test
    void toolsCallWithMissingRequiredArgumentReturnsInvalidParams() {
        JsonNode response = http.call("get_customer_by_id", MAPPER.createObjectNode());

        assertThat(response.path("error").path("code").asInt()).isEqualTo(-32602);
    }

    @Test
    void toolsCallWithWrongTypedArgumentReturnsInvalidParams() {
        ObjectNode arguments = MAPPER.createObjectNode();
        arguments.putObject("id").put("not", "a number");

        JsonNode response = http.call("get_customer_by_id", arguments);
        assertThat(response.path("error").path("code").asInt()).isEqualTo(-32602);
    }

    @Test
    void notificationGets202WithEmptyBody() {
        var response = http.post("/mcp",
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", JSON_HEADERS);

        assertThat(response.status()).isEqualTo(202);
        assertThat(response.body()).isEmpty();
    }

    @Test
    void getOnMcpEndpointIsMethodNotAllowed() {
        assertThat(http.get("/mcp", Map.of()).status()).isEqualTo(405);
    }

    @Test
    void healthReportsOk() {
        var response = http.get("/health", Map.of());

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.json().path("status").asText()).isEqualTo("ok");
    }

    @Test
    void originHeaderIsRestrictedToLocalhost() {
        String ping = "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"ping\"}";

        var forbidden = http.post("/mcp", ping,
                Map.of("Content-Type", "application/json", "Origin", "http://evil.example"));
        assertThat(forbidden.status()).isEqualTo(403);

        var allowed = http.post("/mcp", ping,
                Map.of("Content-Type", "application/json", "Origin", "http://localhost:3000"));
        assertThat(allowed.status()).isEqualTo(200);
        assertThat(allowed.json().path("result").size()).isZero();
    }

    @Test
    void unsupportedProtocolVersionHeaderIsRejected() {
        var response = http.post("/mcp", "{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"ping\"}",
                Map.of("Content-Type", "application/json",
                        "MCP-Protocol-Version", "1999-01-01"));

        assertThat(response.status()).isEqualTo(400);
    }

    private static String initialize(String version) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("protocolVersion", version);
        params.putObject("capabilities");
        params.putObject("clientInfo").put("name", "generated-http-protocol-it").put("version", "1.0");

        JsonNode response = http.rpc("initialize", params);
        JsonNode result = response.path("result");
        assertThat(result.isObject()).as("initialize response %s", response).isTrue();
        return result.path("protocolVersion").asText();
    }

    private static JsonNode tool(JsonNode tools, String name) {
        for (JsonNode tool : tools) {
            if (tool.path("name").asText().equals(name)) {
                return tool;
            }
        }
        throw new AssertionError("Missing tool " + name);
    }
}
