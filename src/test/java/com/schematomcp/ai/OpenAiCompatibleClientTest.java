package com.schematomcp.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleClientTest {

    private static final String API_KEY = "sk-test-secret-key-12345";
    private static final String SUCCESS_BODY =
            "{\"choices\":[{\"message\":{\"content\":\"enhanced text\"}}]}";

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void postsChatCompletionRequestAndReturnsFirstChoiceContent() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        String baseUrl = startServer(exchange -> {
            path.set(exchange.getRequestURI().getPath());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestBody.set(new String(
                    exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, SUCCESS_BODY);
        });

        String answer = client(baseUrl)
                .complete("be a system prompt", "be a user prompt")
                .get(10, TimeUnit.SECONDS);

        assertThat(answer).isEqualTo("enhanced text");
        assertThat(path.get()).isEqualTo("/chat/completions");
        assertThat(authorization.get()).isEqualTo("Bearer " + API_KEY);
        JsonNode json = new ObjectMapper().readTree(requestBody.get());
        assertThat(json.path("model").asText()).isEqualTo("test-model");
        JsonNode messages = json.path("messages");
        assertThat(messages).hasSize(2);
        assertThat(messages.get(0).path("role").asText()).isEqualTo("system");
        assertThat(messages.get(0).path("content").asText()).isEqualTo("be a system prompt");
        assertThat(messages.get(1).path("role").asText()).isEqualTo("user");
        assertThat(messages.get(1).path("content").asText()).isEqualTo("be a user prompt");
    }

    @Test
    void retriesOnceAfterServerError() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        String baseUrl = startServer(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if (requests.incrementAndGet() == 1) {
                respond(exchange, 503, "");
            } else {
                respond(exchange, 200, SUCCESS_BODY);
            }
        });

        String answer = client(baseUrl).complete("system", "user").get(10, TimeUnit.SECONDS);

        assertThat(answer).isEqualTo("enhanced text");
        assertThat(requests.get()).isEqualTo(2);
    }

    @Test
    void failsWithoutLeakingApiKeyWhenServerKeepsFailing() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        String baseUrl = startServer(exchange -> {
            exchange.getRequestBody().readAllBytes();
            requests.incrementAndGet();
            respond(exchange, 500, "");
        });

        ExecutionException error = assertThrows(ExecutionException.class,
                () -> client(baseUrl).complete("system", "user").get(10, TimeUnit.SECONDS));

        assertThat(requests.get()).isEqualTo(2);
        assertThat(error).hasMessageNotContaining(API_KEY);
    }

    @Test
    void doesNotRetryOnClientError() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        String baseUrl = startServer(exchange -> {
            exchange.getRequestBody().readAllBytes();
            requests.incrementAndGet();
            respond(exchange, 400, "");
        });

        assertThatThrownBy(() -> client(baseUrl).complete("system", "user").get(10, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class);
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test
    void failsOnMalformedJsonAnswer() throws Exception {
        String baseUrl = startServer(exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 200, "<html>not json</html>");
        });

        assertThatThrownBy(() -> client(baseUrl).complete("system", "user").get(10, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class);
    }

    @Test
    void aiConfigFromMapRequiresAllNonBlankValuesAndHidesApiKey() {
        AiConfig config = AiConfig.from(Map.of(
                "AI_BASE_URL", "http://localhost:1234///",
                "AI_API_KEY", API_KEY,
                "AI_MODEL", "test-model")).orElseThrow();

        assertThat(config).isEqualTo(new AiConfig("http://localhost:1234", API_KEY, "test-model"));
        assertThat(config.toString()).doesNotContain(API_KEY);

        assertThat(AiConfig.from(Map.of("AI_BASE_URL", "http://x"))).isEmpty();
        assertThat(AiConfig.from(Map.of(
                "AI_BASE_URL", " ", "AI_API_KEY", API_KEY, "AI_MODEL", "m"))).isEmpty();
    }

    private OpenAiCompatibleClient client(String baseUrl) {
        return new OpenAiCompatibleClient(new AiConfig(baseUrl, API_KEY, "test-model"),
                HttpClient.newHttpClient(), Duration.ofSeconds(10), Duration.ofMillis(10));
    }

    private String startServer(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", handler);
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
