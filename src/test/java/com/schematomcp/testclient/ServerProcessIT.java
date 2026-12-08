package com.schematomcp.testclient;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.GenerationPipeline;
import com.schematomcp.core.GenerationRequest;
import com.schematomcp.core.OutputOptions;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.plan.PlannerOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Integration test for {@link ServerProcess} and {@link McpTestClient}.
 *
 * <p>The test starts a {@code postgres:16} Testcontainers instance seeded from
 * {@code sample-db/shop.sql}, generates the shop project, starts the generated server over HTTP
 * and exercises the MCP protocol against it. When Docker is unavailable it falls back to the
 * {@code TEST_DB_URL}, {@code TEST_DB_USER} and {@code TEST_DB_PASSWORD} environment variables
 * and skips the test when none are configured.</p>
 */
class ServerProcessIT {

    private static final String SERVER_NAME = "shop-mcp";
    private static final String JAVA_PACKAGE = "shopmcp";
    private static final String GROUP_ID = "com.example";
    private static final long TIMEOUT_SECONDS = 30;

    private static PostgreSQLContainer<?> container;
    private static ConnectionConfig config;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void connectToSampleDatabase() {
        config = createConfig();
    }

    @AfterAll
    static void stopSampleDatabase() {
        if (container != null) {
            try {
                container.stop();
            } catch (RuntimeException ignored) {
                // The container was never usable or has already stopped.
            }
            container = null;
        }
    }

    @Test
    void startsTheGeneratedServerAndCallsToolsOverHttp() throws Exception {
        Path outputDir = tempDir.resolve("generated");
        new GenerationPipeline().run(request(outputDir), ProgressListener.NOOP,
                new CancellationToken());
        assertThat(outputDir.resolve("pom.xml")).exists();

        ServerProcess process = ServerProcess.start(outputDir, JAVA_PACKAGE, config, line -> { });
        try {
            assertThat(process.isAlive()).isTrue();
            assertThat(process.port()).isPositive();

            McpTestClient client = new McpTestClient(process.mcpUri());
            client.initialize().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            client.notifyInitialized().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

            List<ToolInfo> tools = McpTestClient.parseTools(
                    client.listTools().get(TIMEOUT_SECONDS, TimeUnit.SECONDS).response());
            assertThat(tools).hasSize(16);
            assertThat(tools.stream().map(ToolInfo::name).toList()).contains("get_customer_by_id");

            ObjectMapper mapper = new ObjectMapper();
            Exchange hit = client.callTool("get_customer_by_id",
                    mapper.createObjectNode().put("id", 1)).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(McpTestClient.isError(hit.response())).isFalse();
            assertThat(resultText(hit)).contains("customer1@example.com");

            Exchange miss = client.callTool("get_customer_by_id",
                    mapper.createObjectNode().put("id", 999999))
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(McpTestClient.isError(miss.response())).isTrue();
        } finally {
            process.close();
        }

        assertThat(process.isAlive()).isFalse();
        process.close();
        assertThat(Files.exists(outputDir.resolve("target"))).isFalse();
    }

    private static String resultText(Exchange exchange) {
        JsonNode text = exchange.response().path("result").path("content").path(0).path("text");
        return text.isTextual() ? text.asText() : exchange.responseJson();
    }

    private static GenerationRequest request(Path outputDir) {
        return new GenerationRequest(config, "public", null,
                new PlannerOptions(SERVER_NAME, JAVA_PACKAGE),
                new OutputOptions(outputDir.toString(), SERVER_NAME, JAVA_PACKAGE, GROUP_ID, false),
                false);
    }

    private static ConnectionConfig createConfig() {
        if (!isDockerAvailable()) {
            return environmentConfig();
        }
        container = new PostgreSQLContainer<>("postgres:16")
                .withDatabaseName("shop")
                .withUsername("shop")
                .withPassword("shop")
                .withCopyFileToContainer(
                        MountableFile.forHostPath(Path.of("sample-db/shop.sql")),
                        "/docker-entrypoint-initdb.d/shop.sql");
        container.start();
        return ConnectionConfig.fromJdbcUrl(container.getJdbcUrl(), container.getUsername(),
                container.getPassword().toCharArray(), "public");
    }

    private static boolean isDockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable dockerFailure) {
            return false;
        }
    }

    private static ConnectionConfig environmentConfig() {
        String url = System.getenv("TEST_DB_URL");
        String user = System.getenv("TEST_DB_USER");
        String password = System.getenv("TEST_DB_PASSWORD");
        Assumptions.assumeTrue(url != null && !url.isBlank(),
                "Docker is unavailable and TEST_DB_URL is not set");
        return ConnectionConfig.fromJdbcUrl(url, user == null ? "" : user,
                password == null ? new char[0] : password.toCharArray(), "public");
    }
}
