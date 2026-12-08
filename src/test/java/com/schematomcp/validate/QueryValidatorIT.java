package com.schematomcp.validate;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.db.SchemaIntrospector;
import com.schematomcp.db.SimpleConnectionPool;
import com.schematomcp.model.QueryCheck;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.model.ValidationReport;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ToolPlanner;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Integration test for {@link QueryValidator} against the sample shop database.
 *
 * <p>The test starts a {@code postgres:16} Testcontainers instance seeded from
 * {@code sample-db/shop.sql}. When Docker is unavailable it falls back to the
 * {@code TEST_DB_URL}, {@code TEST_DB_USER} and {@code TEST_DB_PASSWORD} environment variables
 * and skips the test when none are configured.</p>
 */
class QueryValidatorIT {

    private static final int THREADS = 4;

    private static PostgreSQLContainer<?> container;
    private static SimpleConnectionPool pool;
    private static SchemaModel model;
    private static ToolPlan plan;

    @BeforeAll
    static void setUp() throws SQLException {
        ConnectionConfig config = createConfig();
        pool = new SimpleConnectionPool(config::open, THREADS);
        model = new SchemaIntrospector(pool, THREADS)
                .introspect("public", ProgressListener.NOOP, new CancellationToken());
        plan = ToolPlanner.plan(model, Selection.defaults(model),
                new PlannerOptions("shop-mcp", "com.example.shopmcp"));
    }

    @AfterAll
    static void tearDown() {
        if (pool != null) {
            pool.shutdown();
            pool = null;
        }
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
    void validatesEveryToolIncludingEnumFiltersOnMultipleThreads() {
        QueryValidator validator = new QueryValidator(pool, THREADS);

        ValidationReport report = validator.validate(plan, model, ProgressListener.NOOP,
                new CancellationToken());

        assertThat(plan.tools()).hasSize(16);
        assertThat(report.checks()).hasSize(16);
        assertThat(report.failures()).isEmpty();
        assertThat(report.allPassed()).isTrue();
        QueryCheck enumCheck = report.checks().stream()
                .filter(check -> check.toolName().equals("list_orders_by_status"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing list_orders_by_status check"));
        assertThat(enumCheck.ok()).isTrue();
        assertThat(validator.workerThreadNames()).hasSizeGreaterThan(1);
    }

    @Test
    void reportsAFailingQueryButStillValidatesTheOthers() {
        ToolPlan brokenPlan = planWithBrokenTool();
        QueryValidator validator = new QueryValidator(pool, THREADS);

        ValidationReport report = validator.validate(brokenPlan, model, ProgressListener.NOOP,
                new CancellationToken());

        assertThat(report.allPassed()).isFalse();
        assertThat(report.failures()).hasSize(1);
        QueryCheck failure = report.failures().get(0);
        assertThat(failure.toolName()).isEqualTo("list_orders_by_status");
        assertThat(failure.ok()).isFalse();
        assertThat(failure.error()).isNotNull().isNotBlank();
        assertThat(report.checks().stream().filter(QueryCheck::ok).count()).isEqualTo(15);
    }

    private static ToolPlan planWithBrokenTool() {
        List<ToolDef> tools = new ArrayList<>(plan.tools());
        for (int i = 0; i < tools.size(); i++) {
            ToolDef tool = tools.get(i);
            if (!tool.name().equals("list_orders_by_status")) {
                continue;
            }
            String brokenSql = tool.sql().replace("\"status\" = ?", "\"no_such_column\" = ?");
            tools.set(i, new ToolDef(tool.name(), tool.title(), tool.description(), tool.kind(),
                    tool.table(), tool.relatedTable(), tool.params(), tool.outputColumns(),
                    brokenSql, tool.returnsSingleRow(), tool.enabled()));
        }
        return new ToolPlan(plan.serverName(), plan.javaPackage(), tools, plan.warnings());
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
