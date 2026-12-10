package com.schematomcp.drift;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.schematomcp.app.CliMain;
import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.PlanFile;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.io.Manifest;
import com.schematomcp.model.ParamDef;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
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
 * End-to-end drift scenario for {@code --check}, {@code --sync} and {@link SchemaWatcher}.
 *
 * <p>The test runs its own {@code postgres:16} container seeded from {@code sample-db/shop.sql}
 * because it alters the schema. When Docker is unavailable it falls back to the
 * {@code TEST_DB_URL}, {@code TEST_DB_USER} and {@code TEST_DB_PASSWORD} environment variables and
 * skips when none are configured.</p>
 */
class SchemaDriftIT {

    private static final String PASSWORD_VARIABLE = "SCHEMATOMCP_DRIFT_PASSWORD";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static PostgreSQLContainer<?> container;
    private static String jdbcUrl;
    private static String user;
    private static String password;

    @TempDir
    Path tempDir;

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
    void checkSyncAndWatchKeepTheProjectInStep() throws Exception {
        Path out = tempDir.resolve("project");

        // a. Generate the project.
        CliResult generated = run(generateArgs("--out", out.toString()));
        assertThat(generated.code()).as(generated.err()).isZero();
        Path schemaJson = out.resolve(".schematomcp/schema.json");
        assertThat(schemaJson).isRegularFile();
        assertThat(Files.readString(schemaJson)).doesNotContain("password_hash");

        // b. A check without connection flags defaults from plan.json.
        CliResult cleanCheck = run(projectArgs("--check", "--out", out.toString()));
        assertThat(cleanCheck.code()).as(cleanCheck.err()).isZero();
        assertThat(cleanCheck.out()).contains("No schema drift.");

        // c. Edit a tool description; sync must preserve it.
        String editedTool = editFirstCustomerToolDescription(
                out.resolve(".schematomcp/plan.json"));

        // d. Change the schema under the generated project.
        execute(
                "ALTER TABLE customers ADD COLUMN api_token text",
                "CREATE TABLE reviews (id serial primary key, "
                        + "product_id bigint references products(id), body text)",
                "ALTER TABLE products DROP COLUMN attributes");

        // e. The drift check reports the breakage and the additions.
        CliResult driftedCheck = run(projectArgs("--check", "--out", out.toString()));
        assertThat(driftedCheck.code()).isEqualTo(6);
        assertThat(driftedCheck.out())
                .contains("BREAKING")
                .contains("attributes")
                .contains("ADDITIVE")
                .contains("reviews");

        // f. Sync regenerates, hides the sensitive new column and backs up the old project.
        CliResult synced = run(projectArgs("--sync", "--out", out.toString()));
        assertThat(synced.code()).as(synced.err()).isZero();
        assertThat(synced.out()).contains("Regenerated");

        ToolPlan plan = planOf(out);
        assertThat(plan.tools()).extracting(ToolDef::table).contains("reviews");
        assertThat(plan.tools()).allSatisfy(tool -> {
            assertThat(tool.sql()).doesNotContain("attributes");
            assertThat(tool.outputColumns()).doesNotContain("attributes");
            assertThat(tool.params()).extracting(ParamDef::column)
                    .doesNotContain("attributes");
        });
        ToolDef edited = plan.tools().stream()
                .filter(tool -> tool.name().equals(editedTool))
                .findFirst().orElseThrow(() -> new AssertionError("missing " + editedTool));
        assertThat(edited.description()).isEqualTo("EDITED DESCRIPTION");
        // plan.json records hidden column names in its saved selection (password_hash is
        // there from the first generation), so api_token may appear only in that metadata;
        // it must never leak into the snapshot or any generated source file.
        Path planJson = out.resolve(".schematomcp/plan.json");
        assertThat(filesContaining(out, "api_token").stream()
                .filter(path -> !path.equals(planJson))
                .toList()).isEmpty();
        assertThat(Files.readString(out.resolve(".schematomcp/schema.json")))
                .doesNotContain("api_token");
        try (Stream<Path> siblings = Files.list(out.getParent())) {
            assertThat(siblings.map(path -> path.getFileName().toString())
                    .anyMatch(name -> name.startsWith(out.getFileName() + ".bak-"))).isTrue();
        }
        assertThat(Manifest.verify(out)).isEmpty();

        // g. The project is clean again.
        CliResult afterSyncCheck = run(projectArgs("--check", "--out", out.toString()));
        assertThat(afterSyncCheck.code()).as(afterSyncCheck.err()).isZero();

        // h. A second sync has nothing left to do.
        CliResult secondSync = run(projectArgs("--sync", "--out", out.toString()));
        assertThat(secondSync.code()).as(secondSync.err()).isZero();
        assertThat(secondSync.out()).contains("nothing to do");

        // i. The watcher regenerates once after a schema change, then is cancelled.
        CancellationToken token = new CancellationToken();
        AtomicInteger sleeps = new AtomicInteger();
        AtomicInteger syncs = new AtomicInteger();
        SchemaWatcher.Sleeper sleeper = duration -> {
            int call = sleeps.incrementAndGet();
            if (call == 1) {
                try {
                    execute("ALTER TABLE orders ADD COLUMN note text");
                } catch (SQLException e) {
                    throw new RuntimeException(e);
                }
            } else if (call == 2) {
                token.cancel();
            }
        };
        SchemaWatcher watcher = new SchemaWatcher(
                ConnectionConfig.fromJdbcUrl(jdbcUrl, user, password.toCharArray(), "public"),
                null, Duration.ofMillis(10), sleeper);

        assertTimeoutPreemptively(Duration.ofSeconds(120), () ->
                watcher.watch(out, ProgressListener.NOOP, token,
                        result -> syncs.incrementAndGet()));

        assertThat(syncs).hasValue(1);
        assertThat(Files.readString(out.resolve(".schematomcp/plan.json"))).contains("note");
    }

    private record CliResult(int code, String out, String err) {
    }

    private static CliResult run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        try {
            System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
            int code = CliMain.run(args, environment()::get);
            return new CliResult(code, out.toString(StandardCharsets.UTF_8),
                    err.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
    }

    private static String[] generateArgs(String... extra) {
        List<String> args = new ArrayList<>(List.of(
                "--cli",
                "--url", jdbcUrl,
                "--user", user,
                "--password-env", PASSWORD_VARIABLE,
                "--schema", "public"));
        args.addAll(List.of(extra));
        return args.toArray(String[]::new);
    }

    private static String[] projectArgs(String... extra) {
        List<String> args = new ArrayList<>(List.of(
                "--cli",
                "--password-env", PASSWORD_VARIABLE,
                "--schema", "public"));
        args.addAll(List.of(extra));
        return args.toArray(String[]::new);
    }

    private static Map<String, String> environment() {
        Map<String, String> env = new HashMap<>();
        env.put(PASSWORD_VARIABLE, password);
        return env;
    }

    private static String editFirstCustomerToolDescription(Path planJson) throws Exception {
        JsonNode root = MAPPER.readTree(planJson.toFile());
        String edited = null;
        for (JsonNode tool : root.path("plan").path("tools")) {
            if (tool.path("enabled").asBoolean()
                    && "customers".equals(tool.path("table").asText())) {
                ((ObjectNode) tool).put("description", "EDITED DESCRIPTION");
                edited = tool.path("name").asText();
                break;
            }
        }
        assertThat(edited).isNotNull();
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(planJson.toFile(), root);
        return edited;
    }

    private static ToolPlan planOf(Path out) throws Exception {
        return PlanFile.load(out.resolve(".schematomcp/plan.json")).plan();
    }

    private static List<Path> filesContaining(Path root, String text) throws Exception {
        List<Path> matches = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                String content = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
                if (content.contains(text)) {
                    matches.add(path);
                }
            }
        }
        return matches;
    }

    private static void execute(String... statements) throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
    }

    private static boolean isDockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable dockerFailure) {
            return false;
        }
    }
}
