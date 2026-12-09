package com.schematomcp.generated;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.schematomcp.generated.GeneratedServerHarness.RunningHttp;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end test of the generated MCP server's HTTP security hardening.
 *
 * <p>Covers optional bearer-token authentication and the request body size limit configured
 * through the generated server's environment variables. Each case starts its own server
 * process with its own limits.</p>
 */
class GeneratedHttpSecurityIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TOKEN = "secret-token";
    private static final HttpClient CLIENT =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    @TempDir
    static Path tempDir;

    private static GeneratedServerHarness harness;

    @BeforeAll
    static void generateServer() throws Exception {
        harness = GeneratedServerHarness.create(tempDir);
    }

    @AfterAll
    static void closeHarness() {
        if (harness != null) {
            harness.close();
            harness = null;
        }
    }

    @Test
    void toolsListWorksWithoutAToken() throws Exception {
        try (RunningHttp http = harness.startHttp(env("", "1048576", "32"))) {
            Exchange response = post(http, toolsList(), Map.of());

            assertThat(response.status()).isEqualTo(200);
            JsonNode tools = response.json().path("result").path("tools");
            assertThat(tools.isArray()).isTrue();
            assertThat(tools.size()).isPositive();
        }
    }

    @Test
    void bearerTokenGuardsMcpButNotHealth() throws Exception {
        try (RunningHttp http = harness.startHttp(env(TOKEN, "1048576", "32"))) {
            Exchange missing = post(http, toolsList(), Map.of());
            assertThat(missing.status()).isEqualTo(401);
            assertThat(missing.header("WWW-Authenticate")).contains("Bearer");
            assertThat(missing.json().path("error").path("code").asInt()).isEqualTo(-32001);
            assertThat(missing.body()).doesNotContain(TOKEN);

            Exchange wrong = post(http, toolsList(), Map.of("Authorization", "Bearer wrong-token"));
            assertThat(wrong.status()).isEqualTo(401);
            assertThat(wrong.json().path("error").path("code").asInt()).isEqualTo(-32001);
            assertThat(wrong.body()).doesNotContain(TOKEN);

            Exchange basic = post(http, toolsList(),
                    Map.of("Authorization", "Basic c2VjcmV0LXRva2Vu"));
            assertThat(basic.status()).isEqualTo(401);
            assertThat(basic.json().path("error").path("code").asInt()).isEqualTo(-32001);
            assertThat(basic.body()).doesNotContain(TOKEN);

            Exchange authorized = post(http, toolsList(),
                    Map.of("Authorization", "Bearer " + TOKEN));
            assertThat(authorized.status()).isEqualTo(200);
            JsonNode tools = authorized.json().path("result").path("tools");
            assertThat(tools.isArray()).isTrue();
            assertThat(tools.size()).isPositive();
            assertThat(authorized.body()).doesNotContain(TOKEN);

            Exchange health = get(http, "/health");
            assertThat(health.status()).isEqualTo(200);
            assertThat(health.body()).doesNotContain(TOKEN);
        }
    }

    @Test
    void bodySizeLimitAcceptsTheLimitAndRejectsOneByteMore() throws Exception {
        try (RunningHttp http = harness.startHttp(env("", "2000", "32"))) {
            String atLimit = initializeBody(2000);
            assertThat(atLimit.getBytes(StandardCharsets.UTF_8)).hasSize(2000);
            Exchange accepted = post(http, atLimit, Map.of());
            assertThat(accepted.status()).isEqualTo(200);
            assertThat(accepted.json().path("result").isObject()).isTrue();

            String overLimit = initializeBody(2001);
            assertThat(overLimit.getBytes(StandardCharsets.UTF_8)).hasSize(2001);
            Exchange rejected = post(http, overLimit, Map.of());
            assertThat(rejected.status()).isEqualTo(413);
            assertThat(rejected.json().path("error").path("code").asInt()).isEqualTo(-32600);
        }
    }

    private static Map<String, String> env(String token, String maxBodyBytes,
            String maxConcurrent) {
        Map<String, String> environment = new LinkedHashMap<>();
        environment.put("MCP_AUTH_TOKEN", token);
        environment.put("MCP_MAX_BODY_BYTES", maxBodyBytes);
        environment.put("MCP_MAX_CONCURRENT", maxConcurrent);
        return environment;
    }

    private static String toolsList() {
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
    }

    private static String initializeBody(int size) throws IOException {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("protocolVersion", "2025-11-25");
        params.putObject("capabilities");
        params.putObject("clientInfo").put("name", "generated-http-security-it")
                .put("version", "1.0");
        ObjectNode request = MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "initialize");
        request.set("params", params);
        String json = MAPPER.writeValueAsString(request);
        int padding = size - json.getBytes(StandardCharsets.UTF_8).length;
        assertThat(padding).as("room for %s bytes of padding", size).isPositive();
        return json + " ".repeat(padding);
    }

    private static Exchange post(RunningHttp http, String body, Map<String, String> headers) {
        return send(http, "POST", "/mcp", body, headers);
    }

    private static Exchange get(RunningHttp http, String path) {
        return send(http, "GET", path, null, Map.of());
    }

    private static Exchange send(RunningHttp http, String method, String path, String body,
            Map<String, String> headers) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + http.port() + path));
        if (body != null && headers.keySet().stream()
                .noneMatch(name -> name.equalsIgnoreCase("Content-Type"))) {
            builder.header("Content-Type", "application/json");
        }
        headers.forEach(builder::header);
        builder.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        try {
            HttpResponse<String> response = CLIENT.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            String text = response.body();
            JsonNode json = text == null || text.isBlank() ? null : MAPPER.readTree(text);
            return new Exchange(response.statusCode(), response.headers().map(), text, json);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while calling the server", e);
        }
    }

    private record Exchange(int status, Map<String, List<String>> headers, String body,
            JsonNode json) {
        String header(String name) {
            for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(name) && !entry.getValue().isEmpty()) {
                    return entry.getValue().get(0);
                }
            }
            return null;
        }
    }
}
