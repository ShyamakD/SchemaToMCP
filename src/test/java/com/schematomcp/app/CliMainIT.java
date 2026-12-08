package com.schematomcp.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.core.PlanFile;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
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
 * Integration test for {@link CliMain} against the sample shop database.
 *
 * <p>The test uses a {@code postgres:16} Testcontainers instance seeded from
 * {@code sample-db/shop.sql}. When Docker is unavailable it falls back to the
 * {@code TEST_DB_URL}, {@code TEST_DB_USER} and {@code TEST_DB_PASSWORD} environment variables and
 * skips the tests when none are configured.</p>
 */
class CliMainIT {

    private static final String PASSWORD_VARIABLE = "SCHEMATOMCP_CLI_PASSWORD";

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
    void dryRunPrintsEveryToolWithoutWriting() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        int code;
        try {
            System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
            code = CliMain.run(args("--dry-run"), environment()::get);
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }

        assertThat(code).isZero();
        List<String> lines = out.toString(StandardCharsets.UTF_8).lines()
                .filter(line -> !line.isBlank()).toList();
        assertThat(lines).hasSize(16);
        assertThat(lines).anySatisfy(line -> assertThat(line).contains("get_customer_by_id"));
        assertThat(lines).anySatisfy(line -> assertThat(line).contains("list_orders_by_status"));
    }

    @Test
    void fullGenerationCreatesProjectPom() throws Exception {
        Path output = tempDir.resolve("generated");

        int code = CliMain.run(args("--out", output.toString()), environment()::get);

        assertThat(code).isZero();
        assertThat(output.resolve("pom.xml")).isRegularFile();
        assertThat(output.resolve(".schematomcp/plan.json")).isRegularFile();
    }

    @Test
    void wrongPasswordReturnsDatabaseError() {
        Map<String, String> env = new HashMap<>(environment());
        env.put(PASSWORD_VARIABLE, "definitely-wrong-password");
        Path output = tempDir.resolve("wrong-password");

        int code = CliMain.run(args("--out", output.toString()), env::get);

        assertThat(code).isEqualTo(2);
    }

    @Test
    void hiddenColumnIsRemovedFromGeneratedSql() throws Exception {
        Path output = tempDir.resolve("hidden");

        int code = CliMain.run(args("--out", output.toString(), "--hide", "orders.amount"),
                environment()::get);

        assertThat(code).isZero();
        ToolPlan plan = PlanFile.load(output.resolve(".schematomcp/plan.json")).plan();
        ToolDef tool = plan.tools().stream()
                .filter(candidate -> candidate.name().equals("get_order_by_id"))
                .findFirst().orElseThrow(() -> new AssertionError("missing get_order_by_id"));
        assertThat(tool.sql()).doesNotContain("amount");
        assertThat(tool.outputColumns()).doesNotContain("amount");
    }

    @Test
    void tableLimitYieldsOnlyCustomerTools() throws Exception {
        Path output = tempDir.resolve("customers");

        int code = CliMain.run(args("--out", output.toString(), "--tables", "customers"),
                environment()::get);

        assertThat(code).isZero();
        ToolPlan plan = PlanFile.load(output.resolve(".schematomcp/plan.json")).plan();
        assertThat(plan.tools()).isNotEmpty();
        assertThat(plan.tools()).allSatisfy(tool ->
                assertThat(tool.table()).isEqualTo("customers"));
        assertThat(plan.tools()).extracting(ToolDef::name).containsExactlyInAnyOrder(
                "get_customer_by_id", "get_customer_by_email", "list_customers",
                "list_customers_by_country");
    }

    private static String[] args(String... extra) {
        List<String> args = new ArrayList<>(List.of(
                "--cli",
                "--url", jdbcUrl,
                "--user", user,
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

    private static boolean isDockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable dockerFailure) {
            return false;
        }
    }
}
