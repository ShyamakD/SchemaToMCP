package com.schematomcp.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.history.HistoryEntry;
import com.schematomcp.history.HistoryStore;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Integration test for project history: generation records an entry, regenerating upserts it,
 * dry runs and failures record nothing, and {@code --list-history} works without a database URL.
 *
 * <p>Uses a {@code postgres:16} Testcontainers instance seeded from {@code sample-db/shop.sql},
 * falling back to {@code TEST_DB_URL}, {@code TEST_DB_USER} and {@code TEST_DB_PASSWORD} (tests
 * are skipped when neither is available).</p>
 */
class CliHistoryIT {

    private static final String PASSWORD_VARIABLE = "SCHEMATOMCP_CLI_PASSWORD";
    private static final String HOME_PROPERTY = "schematomcp.home";

    private static PostgreSQLContainer<?> container;
    private static String jdbcUrl;
    private static String user;
    private static String password;

    @TempDir
    Path tempDir;

    private String lastOut = "";

    @BeforeAll
    static void setUp() {
        if (isDockerAvailable()) {
            container = new PostgreSQLContainer<>("postgres:16")
                    .withDatabaseName("shop")
                    .withUsername("shop")
                    .withPassword("shop")
                    .withCopyFileToContainer(
                            MountableFile.forHostPath(Path.of("sample-db/shop.sql")),
                            "/docker-entrypoint-initdb.d/shop.sql");
            container.start();
            jdbcUrl = container.getJdbcUrl();
            user = container.getUsername();
            password = container.getPassword();
        } else {
            jdbcUrl = System.getenv("TEST_DB_URL");
            user = System.getenv().getOrDefault("TEST_DB_USER", "");
            password = System.getenv().getOrDefault("TEST_DB_PASSWORD", "");
            Assumptions.assumeTrue(jdbcUrl != null && !jdbcUrl.isBlank(),
                    "Docker is unavailable and TEST_DB_URL is not set");
        }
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
    void generationRecordsOneHistoryEntry() throws Exception {
        Path output = tempDir.resolve("out");
        withHome(store -> {
            assertThat(runCli(args("--out", output.toString(), "--server-name", "history-it")))
                    .isZero();
            List<HistoryEntry> entries = store.load();
            assertThat(entries).hasSize(1);
            HistoryEntry entry = entries.get(0);
            assertThat(entry.name()).isEqualTo("history-it");
            assertThat(entry.outputDir())
                    .isEqualTo(output.toAbsolutePath().normalize().toString());
            assertThat(entry.toolCount()).isEqualTo(16);
            assertThat(store.planExists(entry)).isTrue();
        });
    }

    @Test
    void regeneratingWithOverwriteKeepsOneEntry() throws Exception {
        Path output = tempDir.resolve("out");
        withHome(store -> {
            assertThat(runCli(args("--out", output.toString()))).isZero();
            assertThat(runCli(args("--out", output.toString(), "--overwrite"))).isZero();
            assertThat(store.load()).hasSize(1);
        });
    }

    @Test
    void dryRunRecordsNothing() throws Exception {
        withHome(store -> {
            assertThat(runCli(args("--dry-run", "--out", tempDir.resolve("dry").toString())))
                    .isZero();
            assertThat(lastOut).contains("get_customer_by_id");
            assertThat(store.load()).isEmpty();
        });
    }

    @Test
    void failedGenerationRecordsNothing() throws Exception {
        withHome(store -> {
            int code = runCli("--cli", "--url", "jdbc:postgresql://127.0.0.1:1/shop",
                    "--user", user, "--password-env", PASSWORD_VARIABLE, "--schema", "public",
                    "--out", tempDir.resolve("failed").toString());
            assertThat(code).isNotZero();
            assertThat(store.load()).isEmpty();
        });
    }

    @Test
    void listHistoryPrintsProjectsOrNoProjectsYet() throws Exception {
        Path output = tempDir.resolve("listed");
        withHome(store -> {
            assertThat(runCli("--cli", "--list-history")).isZero();
            assertThat(lastOut).contains("No projects yet.");

            store.record(HistoryEntry.from("listed-project", output,
                    "jdbc:postgresql://localhost:5432/shop", "public", "shop", 3));

            assertThat(runCli("--cli", "--list-history")).isZero();
            assertThat(lastOut).contains("listed-project")
                    .contains(output.toAbsolutePath().normalize().toString())
                    .contains("(3 tools)");
        });
    }

    @FunctionalInterface
    private interface HomeAction {
        void run(HistoryStore store) throws Exception;
    }

    private void withHome(HomeAction action) throws Exception {
        Path home = tempDir.resolve("home");
        String previous = System.getProperty(HOME_PROPERTY);
        System.setProperty(HOME_PROPERTY, home.toString());
        try {
            action.run(new HistoryStore(home));
        } finally {
            if (previous == null) System.clearProperty(HOME_PROPERTY);
            else System.setProperty(HOME_PROPERTY, previous);
        }
    }

    private int runCli(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintStream original = System.out;
        int code;
        try {
            System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
            code = CliMain.run(args, environment()::get);
        } finally {
            System.setOut(original);
        }
        lastOut = out.toString(StandardCharsets.UTF_8);
        return code;
    }

    private static String[] args(String... extra) {
        List<String> args = new ArrayList<>(List.of("--cli", "--url", jdbcUrl, "--user", user,
                "--password-env", PASSWORD_VARIABLE, "--schema", "public"));
        args.addAll(List.of(extra));
        return args.toArray(String[]::new);
    }

    private static Map<String, String> environment() {
        Map<String, String> env = new HashMap<>();
        env.put(PASSWORD_VARIABLE, password);
        return env;
    }

    private static boolean isDockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable dockerFailure) {
            return false;
        }
    }
}
