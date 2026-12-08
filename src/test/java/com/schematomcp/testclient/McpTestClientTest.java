package com.schematomcp.testclient;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class McpTestClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final BlockingQueue<String> requests = new LinkedBlockingQueue<>();
    private final BlockingQueue<Reply> replies = new LinkedBlockingQueue<>();

    private HttpServer server;
    private ExecutorService executor;
    private McpTestClient client;

    private record Reply(int status, String body) {
    }

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", this::handle);
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.start();
        URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
        client = new McpTestClient(uri);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        executor.shutdownNow();
    }

    @Test
    void initializeSendsMethodWithIntegerIdAndReturnsResult() throws Exception {
        replies.add(new Reply(200, """
                {"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-11-25",
                 "capabilities":{"tools":{}},"serverInfo":{"name":"fake","version":"1"}}}
                """));

        Exchange exchange = client.initialize().get(5, TimeUnit.SECONDS);

        JsonNode request = nextRequest();
        assertThat(request.path("method").asText()).isEqualTo("initialize");
        assertThat(request.path("id").isIntegralNumber()).isTrue();
        assertThat(exchange.response().has("result")).isTrue();
        assertThat(exchange.httpStatus()).isEqualTo(200);
        assertThat(exchange.millis()).isGreaterThanOrEqualTo(0L);
        assertThat(exchange.requestJson()).isNotBlank();
        assertThat(exchange.responseJson()).isNotBlank();
    }

    @Test
    void notifyInitializedSendsNoIdAndAcceptsEmpty202() throws Exception {
        replies.add(new Reply(202, ""));

        Exchange exchange = client.notifyInitialized().get(5, TimeUnit.SECONDS);

        JsonNode request = nextRequest();
        assertThat(request.has("id")).isFalse();
        assertThat(request.has("method")).isTrue();
        assertThat(exchange.httpStatus()).isEqualTo(202);
    }

    @Test
    void listToolsParsesNamesAndInputSchemas() throws Exception {
        replies.add(new Reply(200, """
                {"jsonrpc":"2.0","id":1,"result":{"tools":[
                  {"name":"get_customer","title":"Get customer","description":"Fetch one",
                   "inputSchema":{"type":"object","properties":{"id":{"type":"integer"}},"required":["id"]}},
                  {"name":"list_orders","description":"List orders",
                   "inputSchema":{"type":"object","properties":{}}}
                ]}}
                """));

        Exchange exchange = client.listTools().get(5, TimeUnit.SECONDS);
        List<ToolInfo> tools = McpTestClient.parseTools(exchange.response());

        assertThat(tools).extracting(ToolInfo::name).containsExactly("get_customer", "list_orders");
        assertThat(tools.get(0).title()).isEqualTo("Get customer");
        assertThat(tools.get(0).inputSchema().path("properties").has("id")).isTrue();
        assertThat(tools.get(1).inputSchema().path("type").asText()).isEqualTo("object");
    }

    @Test
    void callToolSendsParamsNameAndArguments() throws Exception {
        replies.add(new Reply(200,
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":[],\"isError\":false}}"));

        ObjectNode arguments = MAPPER.createObjectNode().put("id", 7).put("name", "Ada");
        Exchange exchange = client.callTool("update_customer", arguments).get(5, TimeUnit.SECONDS);

        JsonNode request = nextRequest();
        assertThat(request.path("params").path("name").asText()).isEqualTo("update_customer");
        assertThat(request.path("params").path("arguments")).isEqualTo(arguments);
        assertThat(exchange.response().path("result").path("isError").asBoolean()).isFalse();
    }

    @Test
    void isErrorCoversTopLevelAndToolErrors() throws Exception {
        assertThat(McpTestClient.isError(MAPPER.readTree(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32601,\"message\":\"Unknown\"}}"))).isTrue();
        assertThat(McpTestClient.isError(MAPPER.readTree(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"isError\":true}}"))).isTrue();
        assertThat(McpTestClient.isError(MAPPER.readTree(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"isError\":false}}"))).isFalse();
        assertThat(McpTestClient.isError(MAPPER.readTree(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[]}}"))).isFalse();
    }

    @Test
    void prettyLeavesNonJsonTextUnchanged() {
        assertThat(McpTestClient.pretty("server ready")).isEqualTo("server ready");
        assertThat(McpTestClient.pretty("<html>oops</html>")).isEqualTo("<html>oops</html>");
    }

    private JsonNode nextRequest() throws Exception {
        String body = requests.poll(5, TimeUnit.SECONDS);
        assertThat(body).as("recorded request").isNotNull();
        return MAPPER.readTree(body);
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        Reply reply = replies.poll();
        if (reply == null) {
            reply = new Reply(500, "{\"error\":\"unexpected request\"}");
        }
        byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        if (body.length == 0) {
            exchange.sendResponseHeaders(reply.status(), -1);
        } else {
            exchange.sendResponseHeaders(reply.status(), body.length);
            exchange.getResponseBody().write(body);
        }
        exchange.close();
    }
}
