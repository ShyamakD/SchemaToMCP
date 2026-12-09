package com.schematomcp.generated;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Field;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Limits, startup guard and rendered security source of the generated server. */
class GeneratedLimitsIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @TempDir
    static Path tempDir;

    private static GeneratedServerHarness harness;
    private static Map<String, String> databaseEnv;

    @BeforeAll
    static void setUp() throws Exception {
        harness = GeneratedServerHarness.create(tempDir);
        databaseEnv = Map.of(
                "DB_URL", harnessField("dbUrl"),
                "DB_USER", harnessField("dbUser"),
                "DB_PASSWORD", harnessField("dbPassword"));
    }

    @AfterAll
    static void tearDown() {
        if (harness != null) {
            harness.close();
        }
    }

    @Test
    void stdioDiscardsAnOversizedLineAndContinues() throws Exception {
        Process process = launch(false, -1, null, Map.of("MCP_MAX_BODY_BYTES", "1000"));
        try (Stdio stdio = new Stdio(process)) {
            stdio.send("x".repeat(5000));
            stdio.send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{"
                    + "\"protocolVersion\":\"2025-11-25\",\"capabilities\":{},"
                    + "\"clientInfo\":{\"name\":\"generated-limits-it\",\"version\":\"1.0\"}}}");

            JsonNode tooLarge = stdio.readJson();
            assertThat(tooLarge.path("error").path("code").asInt()).isEqualTo(-32600);
            assertThat(tooLarge.path("id").isNull()).isTrue();

            JsonNode initialize = stdio.readJson();
            assertThat(initialize.path("id").asInt()).isEqualTo(1);
            assertThat(initialize.path("result").path("protocolVersion").asText())
                    .isEqualTo("2025-11-25");
            assertThat(process.isAlive()).as("the server keeps running").isTrue();
        } finally {
            process.destroyForcibly();
        }
    }

    @Test
    void refusesANonLoopbackBindWithoutATokenAndStartsWithOne() throws Exception {
        Process refused = launch(true, freePort(), "0.0.0.0", Map.of());
        try {
            assertThat(refused.waitFor(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
            assertThat(refused.exitValue()).isEqualTo(2);
            assertThat(new String(refused.getErrorStream().readAllBytes(),
                    StandardCharsets.UTF_8)).contains("Refusing to listen on 0.0.0.0");
        } finally {
            refused.destroyForcibly();
        }

        int port = freePort();
        Process secured = launch(true, port, "0.0.0.0", Map.of("MCP_AUTH_TOKEN", "s3cret"));
        try {
            assertThat(waitForHealth(port)).as("/health stays open").isEqualTo(200);
        } finally {
            secured.destroyForcibly();
        }
    }

    @Test
    void rendersServerLimitsWithTheSecurityKnobs() throws Exception {
        Path source = harness.root().resolve("src/main/java")
                .resolve(harness.pkg().replace('.', '/'))
                .resolve("transport/ServerLimits.java");
        assertThat(source).exists();
        assertThat(Files.readString(source))
                .contains("MCP_AUTH_TOKEN", "MCP_MAX_BODY_BYTES", "MCP_MAX_CONCURRENT");
    }

    /** The harness keeps the database coordinates private, so read them to launch servers. */
    private static String harnessField(String name) throws Exception {
        Field field = GeneratedServerHarness.class.getDeclaredField(name);
        field.setAccessible(true);
        return (String) field.get(harness);
    }

    private static Process launch(boolean http, int port, String host,
            Map<String, String> extraEnv) throws Exception {
        String classpath = harness.root().resolve("target/classes") + File.pathSeparator
                + System.getProperty("java.class.path", "");
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", classpath, harness.pkg() + ".McpServer"));
        if (http) {
            command.addAll(List.of("--http", "--port", Integer.toString(port)));
            if (host != null) {
                command.addAll(List.of("--host", host));
            }
        }
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().putAll(databaseEnv);
        builder.environment().putAll(extraEnv);
        if (!extraEnv.containsKey("MCP_AUTH_TOKEN")) {
            builder.environment().remove("MCP_AUTH_TOKEN");
        }
        return builder.start();
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static int waitForHealth(int port) throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/health")).GET().build();
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            try {
                return client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
            } catch (IOException retry) {
                Thread.sleep(100L);
            }
        }
        return -1;
    }

    /** Line-oriented stdio client with a bounded read. */
    private static final class Stdio implements AutoCloseable {
        private final BufferedWriter stdin;
        private final BufferedReader stdout;

        Stdio(Process process) {
            this.stdin = new BufferedWriter(
                    new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            this.stdout = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        }

        void send(String line) throws Exception {
            stdin.write(line);
            stdin.newLine();
            stdin.flush();
        }

        JsonNode readJson() throws Exception {
            long deadline = System.nanoTime() + TIMEOUT.toNanos();
            while (System.nanoTime() < deadline) {
                if (stdout.ready()) {
                    String line = stdout.readLine();
                    if (line != null) {
                        return JSON.readTree(line);
                    }
                    break;
                }
                Thread.sleep(20L);
            }
            throw new AssertionError("Timed out waiting for a JSON line on stdout");
        }

        @Override public void close() throws Exception { stdin.close(); }
    }
}
