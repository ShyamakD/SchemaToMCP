package com.schematomcp.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.io.Manifest;
import com.schematomcp.plan.PlannerOptions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Integration test for {@link GenerationPipeline} against the sample shop database.
 *
 * <p>The test starts a {@code postgres:16} Testcontainers instance seeded from
 * {@code sample-db/shop.sql}. When Docker is unavailable it falls back to the
 * {@code TEST_DB_URL}, {@code TEST_DB_USER} and {@code TEST_DB_PASSWORD} environment variables
 * and skips the test when none are configured.</p>
 */
class GenerationPipelineIT {

    private static final String SERVER_NAME = "shop-mcp";
    private static final String JAVA_PACKAGE = "com.example.shopmcp";
    private static final String GROUP_ID = "com.example";

    private static PostgreSQLContainer<?> container;
    private static ConnectionConfig config;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void setUp() {
        config = createConfig();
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
    void fullRunPublishesTheProjectAndReportsEveryStage() throws Exception {
        Path output = tempDir.resolve("generated");
        RecordingListener listener = new RecordingListener();

        GenerationResult result = new GenerationPipeline()
                .run(request(output, false, false), listener, new CancellationToken());

        assertThat(result.outputDir()).isEqualTo(output.toAbsolutePath().normalize());
        assertThat(result.backupDir()).isNull();
        assertThat(result.plan().tools()).hasSize(16);
        assertThat(result.validation().checks()).hasSize(16);
        assertThat(result.validation().allPassed()).isTrue();
        assertThat(result.compile().ok()).isTrue();
        assertThat(result.fileCount()).isPositive();
        assertThat(result.total()).isGreaterThan(Duration.ZERO);

        assertThat(output.resolve("pom.xml")).exists();
        assertThat(output.resolve("README.md")).exists();
        assertThat(output.resolve(".schematomcp/manifest.json")).exists();
        assertThat(output.resolve("src/main/java/com/example/shopmcp/McpServer.java")).exists();
        assertThat(output.resolve("target")).doesNotExist();
        assertThat(Manifest.verify(output)).isEmpty();
        assertThat(stagingSiblings(output)).isEmpty();

        List<String> expectedEvents = new ArrayList<>();
        for (Stage stage : Stage.values()) {
            expectedEvents.add("start:" + stage);
            expectedEvents.add("finish:" + stage);
        }
        assertThat(listener.events).containsExactlyElementsOf(expectedEvents);
        assertThat(listener.results).containsEntry(Stage.ENHANCE, StageResult.SKIPPED)
                .containsEntry(Stage.PUBLISH, StageResult.SUCCESS);
    }

    @Test
    void failureInRenderHookLeavesNoTargetAndNoStaging() {
        Path output = tempDir.resolve("hook-failure");
        GenerationPipeline pipeline = new GenerationPipeline(new GenerationPipeline.Hooks() {
            @Override
            public void afterRenderStarted(Path stagingDir) throws IOException {
                throw new IOException("injected render failure");
            }
        });

        assertThatThrownBy(() -> pipeline.run(request(output, false, false),
                ProgressListener.NOOP, new CancellationToken()))
                .isInstanceOfSatisfying(PipelineException.class, failure -> {
                    assertThat(failure.stage()).isEqualTo(Stage.RENDER);
                    assertThat(failure.exitCode()).isEqualTo(5);
                });

        assertThat(output).doesNotExist();
        assertThat(stagingSiblings(output)).isEmpty();
    }

    @Test
    void failureBeforePublishLeavesNoTargetAndNoStaging() {
        Path output = tempDir.resolve("publish-hook-failure");
        GenerationPipeline pipeline = new GenerationPipeline(new GenerationPipeline.Hooks() {
            @Override
            public void beforePublish(Path stagingDir) throws IOException {
                throw new IOException("injected publish failure");
            }
        });

        assertThatThrownBy(() -> pipeline.run(request(output, false, false),
                ProgressListener.NOOP, new CancellationToken()))
                .isInstanceOfSatisfying(PipelineException.class, failure -> {
                    assertThat(failure.stage()).isEqualTo(Stage.PUBLISH);
                    assertThat(failure.exitCode()).isEqualTo(5);
                });

        assertThat(output).doesNotExist();
        assertThat(stagingSiblings(output)).isEmpty();
    }

    @Test
    void cancelledTokenFailsWith130AndWritesNothing() {
        Path output = tempDir.resolve("cancelled");
        CancellationToken token = new CancellationToken();
        token.cancel();

        assertThatThrownBy(() -> new GenerationPipeline()
                .run(request(output, false, false), ProgressListener.NOOP, token))
                .isInstanceOfSatisfying(PipelineException.class, failure -> {
                    assertThat(failure.exitCode()).isEqualTo(130);
                });

        assertThat(output).doesNotExist();
        assertThat(stagingSiblings(output)).isEmpty();
    }

    @Test
    void existingTargetWithoutOverwriteFailsWith5AndKeepsOldFiles() throws Exception {
        Path output = tempDir.resolve("existing");
        Files.createDirectories(output);
        Files.writeString(output.resolve("keep.txt"), "old content");

        assertThatThrownBy(() -> new GenerationPipeline()
                .run(request(output, false, false), ProgressListener.NOOP, new CancellationToken()))
                .isInstanceOfSatisfying(PipelineException.class, failure -> {
                    assertThat(failure.stage()).isEqualTo(Stage.PUBLISH);
                    assertThat(failure.exitCode()).isEqualTo(5);
                });

        assertThat(output.resolve("keep.txt")).hasContent("old content");
        assertThat(stagingSiblings(output)).isEmpty();
    }

    @Test
    void overwriteBacksUpTheExistingTarget() throws Exception {
        Path output = tempDir.resolve("existing");
        Files.createDirectories(output);
        Files.writeString(output.resolve("keep.txt"), "old content");

        GenerationResult result = new GenerationPipeline()
                .run(request(output, false, true), ProgressListener.NOOP, new CancellationToken());

        assertThat(result.backupDir()).isNotNull().exists();
        assertThat(result.backupDir().getFileName().toString())
                .startsWith("existing.bak-");
        assertThat(result.backupDir().resolve("keep.txt")).hasContent("old content");
        assertThat(output.resolve("pom.xml")).exists();
        assertThat(output.resolve("keep.txt")).doesNotExist();
        assertThat(stagingSiblings(output)).isEmpty();
    }

    @Test
    void dryRunWritesNothingAndReturnsNoOutputDir() throws Exception {
        Path output = tempDir.resolve("dry-run");

        GenerationResult result = new GenerationPipeline()
                .run(request(output, true, false), ProgressListener.NOOP, new CancellationToken());

        assertThat(result.outputDir()).isNull();
        assertThat(result.backupDir()).isNull();
        assertThat(result.fileCount()).isZero();
        assertThat(result.plan().tools()).hasSize(16);
        assertThat(result.validation().allPassed()).isTrue();
        assertThat(output).doesNotExist();
        assertThat(stagingSiblings(output)).isEmpty();
    }

    @Test
    void wrongPasswordFailsWithExitCode2() {
        Path output = tempDir.resolve("wrong-password");
        ConnectionConfig badPassword = ConnectionConfig.fromJdbcUrl(config.jdbcUrl(),
                config.user(), "definitely-wrong-password".toCharArray(), "public");
        GenerationRequest request = new GenerationRequest(badPassword, "public", null,
                new PlannerOptions(SERVER_NAME, JAVA_PACKAGE),
                new OutputOptions(output.toString(), SERVER_NAME, JAVA_PACKAGE, GROUP_ID, false),
                false);

        assertThatThrownBy(() -> new GenerationPipeline()
                .run(request, ProgressListener.NOOP, new CancellationToken()))
                .isInstanceOfSatisfying(PipelineException.class, failure -> {
                    assertThat(failure.stage()).isEqualTo(Stage.INTROSPECT);
                    assertThat(failure.exitCode()).isEqualTo(2);
                });

        assertThat(output).doesNotExist();
    }

    private GenerationRequest request(Path output, boolean dryRun, boolean overwrite) {
        return new GenerationRequest(config, "public", null,
                new PlannerOptions(SERVER_NAME, JAVA_PACKAGE),
                new OutputOptions(output.toString(), SERVER_NAME, JAVA_PACKAGE, GROUP_ID,
                        overwrite),
                dryRun);
    }

    private static List<Path> stagingSiblings(Path target) {
        Path parent = target.toAbsolutePath().getParent();
        if (parent == null || !Files.isDirectory(parent)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(parent)) {
            return entries.filter(path -> {
                String name = path.getFileName().toString();
                return name.startsWith(".") && name.contains(".staging-");
            }).toList();
        } catch (IOException e) {
            throw new AssertionError("Cannot list " + parent, e);
        }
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

        private final List<String> events = Collections.synchronizedList(new ArrayList<>());
        private final Map<Stage, StageResult> results = Collections.synchronizedMap(
                new EnumMap<>(Stage.class));

        @Override
        public void stageStarted(Stage stage, int totalUnits) {
            events.add("start:" + stage);
        }

        @Override
        public void unitCompleted(Stage stage, String unitName) {
        }

        @Override
        public void log(LogLevel level, String message) {
        }

        @Override
        public void stageFinished(Stage stage, StageResult result) {
            events.add("finish:" + stage);
            results.put(stage, result);
        }
    }
}
