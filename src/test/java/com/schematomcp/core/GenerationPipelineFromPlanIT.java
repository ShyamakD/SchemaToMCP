package com.schematomcp.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.db.SchemaIntrospector;
import com.schematomcp.db.SimpleConnectionPool;
import com.schematomcp.io.AtomicPublisher;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ToolEdits;
import com.schematomcp.plan.ToolPlanner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/** Integration test for {@link GenerationPipeline#generate} on an already edited plan. */
class GenerationPipelineFromPlanIT {

    private static final String SERVER_NAME = "shop-mcp";
    private static final String JAVA_PACKAGE = "com.example.shopmcp";
    private static final String GROUP_ID = "com.example";

    private static PostgreSQLContainer<?> container;
    private static ConnectionConfig config;
    private static SchemaModel model;
    private static ToolPlan defaultPlan;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void setUp() throws Exception {
        config = createConfig();
        SimpleConnectionPool pool = new SimpleConnectionPool(config::open);
        try {
            model = new SchemaIntrospector(pool, pool.maxSize())
                    .introspect("public", ProgressListener.NOOP, new CancellationToken());
        } finally {
            pool.shutdown();
        }
        defaultPlan = ToolPlanner.plan(model, Selection.defaults(model),
                new PlannerOptions(SERVER_NAME, JAVA_PACKAGE));
    }

    @AfterAll
    static void tearDown() {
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
    void editedPlanIsRenderedAndOnlyPostPlanningStagesAreReported() throws Exception {
        Path output = tempDir.resolve("edited");
        RecordingListener listener = new RecordingListener();

        GenerationResult result = new GenerationPipeline()
                .generate(request(output), model, editedPlan(), listener, new CancellationToken());

        Path toolsDir = output.resolve("src/main/java/com/example/shopmcp/tools");
        assertThat(Files.readString(toolsDir.resolve("CustomerTools.java")))
                .contains("\"browse_customers\"").doesNotContain("\"list_customers\"");
        assertThat(Files.readString(toolsDir.resolve("OrderTools.java")))
                .doesNotContain("\"get_order_by_id\"");
        assertThat(result.plan().tools()).hasSize(16);
        assertThat(result.plan().tools().stream().filter(ToolDef::enabled).toList()).hasSize(15);
        assertThat(AtomicPublisher.findStaleStaging(tempDir)).isEmpty();
        assertThat(listener.started).containsExactly(Stage.ENHANCE, Stage.VALIDATE,
                Stage.RENDER, Stage.COMPILE, Stage.PUBLISH);
        assertThat(listener.results).containsExactly("ENHANCE:SKIPPED", "VALIDATE:SUCCESS",
                "RENDER:SUCCESS", "COMPILE:SUCCESS", "PUBLISH:SUCCESS");
    }

    @Test
    void cancelledTokenFailsWith130AndCreatesNothing() throws Exception {
        Path output = tempDir.resolve("cancelled");
        CancellationToken token = new CancellationToken();
        token.cancel();

        assertThatThrownBy(() -> new GenerationPipeline()
                .generate(request(output), model, defaultPlan, ProgressListener.NOOP, token))
                .isInstanceOfSatisfying(PipelineException.class,
                        failure -> assertThat(failure.exitCode()).isEqualTo(130));

        assertThat(output).doesNotExist();
        assertThat(AtomicPublisher.findStaleStaging(tempDir)).isEmpty();
    }

    @Test
    void existingTargetWithoutOverwriteFailsWith5AndKeepsOldFiles() throws Exception {
        Path output = tempDir.resolve("existing");
        Files.createDirectories(output);
        Files.writeString(output.resolve("keep.txt"), "old content");

        assertThatThrownBy(() -> new GenerationPipeline()
                .generate(request(output), model, defaultPlan, ProgressListener.NOOP,
                        new CancellationToken()))
                .isInstanceOfSatisfying(PipelineException.class,
                        failure -> assertThat(failure.exitCode()).isEqualTo(5));

        assertThat(output.resolve("keep.txt")).hasContent("old content");
        assertThat(AtomicPublisher.findStaleStaging(tempDir)).isEmpty();
    }

    private GenerationRequest request(Path output) {
        return new GenerationRequest(config, "public", null,
                new PlannerOptions(SERVER_NAME, JAVA_PACKAGE),
                new OutputOptions(output.toString(), SERVER_NAME, JAVA_PACKAGE, GROUP_ID, false),
                false);
    }

    private static ToolPlan editedPlan() {
        List<ToolDef> tools = defaultPlan.tools().stream().map(tool ->
                switch (tool.name()) {
                    case "list_customers" -> ToolEdits.rename(tool, "browse_customers");
                    case "get_order_by_id" -> ToolEdits.enable(tool, false);
                    default -> tool;
                }).toList();
        return ToolEdits.replaceAll(defaultPlan, tools);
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

    private static final class RecordingListener implements ProgressListener {
        private final List<Stage> started = Collections.synchronizedList(new ArrayList<>());
        private final List<String> results = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void stageStarted(Stage stage, int totalUnits) {
            started.add(stage);
        }

        @Override
        public void unitCompleted(Stage stage, String unitName) { }

        @Override
        public void log(LogLevel level, String message) { }

        @Override
        public void stageFinished(Stage stage, StageResult result) {
            results.add(stage + ":" + result);
        }
    }
}
