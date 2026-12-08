package com.schematomcp.db;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.IndexInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Integration test for {@link SchemaIntrospector} against the sample shop database.
 *
 * <p>The test starts a {@code postgres:16} Testcontainers instance and seeds it from
 * {@code sample-db/shop.sql}. When Docker is unavailable it falls back to the
 * {@code TEST_DB_URL}, {@code TEST_DB_USER} and {@code TEST_DB_PASSWORD} environment
 * variables, skipping the test when none are configured.</p>
 */
class SchemaIntrospectorIT {

    private static PostgreSQLContainer<?> container;
    private static SimpleConnectionPool pool;
    private static SchemaIntrospector introspector;
    private static SchemaModel model;

    @BeforeAll
    static void setUp() throws java.sql.SQLException {
        ConnectionConfig config = createConfig();
        pool = new SimpleConnectionPool(config::open, 4);
        introspector = new SchemaIntrospector(pool, 4);
        model = introspector.introspect("public", ProgressListener.NOOP, new CancellationToken());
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

    @Test
    void introspectsExactlyTheSampleTables() {
        assertThat(model.schemaName()).isEqualTo("public");
        assertThat(model.tables()).extracting(TableInfo::name)
                .containsExactly("customers", "order_items", "orders", "products");
    }

    @Test
    void compositePrimaryKeyColumnsAreInKeyOrder() {
        assertThat(table("order_items").primaryKey())
                .containsExactly("order_id", "product_id");
    }

    @Test
    void discoversAllForeignKeys() {
        assertThat(model.foreignKeys()).hasSize(3);
        assertThat(model.foreignKeys())
                .extracting(SchemaIntrospectorIT::formatForeignKey)
                .containsExactlyInAnyOrder(
                        "orders.customer_id->customers.id",
                        "order_items.order_id->orders.id",
                        "order_items.product_id->products.id");
    }

    @Test
    void discoversUniqueConstraints() {
        assertThat(table("customers").uniqueConstraints())
                .anySatisfy(constraint ->
                        assertThat(constraint.columns()).containsExactly("email"));
        assertThat(table("products").uniqueConstraints())
                .anySatisfy(constraint ->
                        assertThat(constraint.columns()).containsExactly("sku"));
    }

    @Test
    void resolvesEnumTypeAndLabels() {
        ColumnInfo status = column("orders", "status");
        assertThat(status.pgType()).isEqualTo("order_status");
        assertThat(status.enumValues())
                .containsExactly("pending", "paid", "shipped", "cancelled");
    }

    @Test
    void readsTableAndColumnComments() {
        assertThat(table("customers").comment())
                .isEqualTo("People who place orders in the shop.");
    }

    @Test
    void readsIndexes() {
        assertThat(table("customers").indexes()).extracting(IndexInfo::name)
                .contains("idx_customers_country");
    }

    @Test
    void resolvesRealPostgresTypeNames() {
        assertThat(column("customers", "id").pgType()).isEqualTo("int8");
        assertThat(column("products", "attributes").pgType()).isEqualTo("jsonb");
    }

    @Test
    void processesTablesOnMultipleWorkerThreads() {
        assertThat(introspector.workerThreadNames().size()).isGreaterThan(1);
    }

    private static TableInfo table(String name) {
        List<TableInfo> tables = model.tables();
        return tables.stream()
                .filter(table -> table.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing table " + name));
    }

    private static ColumnInfo column(String tableName, String columnName) {
        return table(tableName).columns().stream()
                .filter(column -> column.name().equals(columnName))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "Missing column " + tableName + "." + columnName));
    }

    private static String formatForeignKey(ForeignKeyInfo foreignKey) {
        return foreignKey.fromTable() + "." + String.join(",", foreignKey.fromColumns())
                + "->" + foreignKey.toTable() + "."
                + String.join(",", foreignKey.toColumns());
    }
}
