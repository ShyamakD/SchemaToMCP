package com.schematomcp.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Integration test for {@link ConnectionProbe} against the sample shop database.
 *
 * <p>A {@code postgres:16} Testcontainers instance is seeded from
 * {@code sample-db/shop.sql}. Without Docker the test falls back to
 * {@code TEST_DB_URL}, {@code TEST_DB_USER} and {@code TEST_DB_PASSWORD} and is skipped when
 * none are configured.</p>
 */
class ConnectionProbeIT {

    private static final String READ_ONLY_ROLE = "probe_read_only";
    private static final String READ_ONLY_PASSWORD = "probe_read_only_pw";

    private static PostgreSQLContainer<?> container;
    private static ConnectionConfig ownerConfig;

    @BeforeAll
    static void setUp() {
        ownerConfig = createConfig();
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
    void reportsServerUserSchemasAndWriteAccessOfTheOwner() throws SQLException {
        ConnectionProbe.Result result = ConnectionProbe.probe(ownerConfig);

        assertThat(result.serverVersion()).contains("PostgreSQL");
        assertThat(result.currentUser()).isEqualTo(ownerConfig.user());
        assertThat(result.schemas()).contains("public")
                .doesNotContain("pg_catalog", "information_schema")
                .noneMatch(schema -> schema.startsWith("pg_toast"));
        assertThat(result.hasWritePrivileges()).isTrue();
        assertThat(result.writableTables()).isNotEmpty().hasSizeLessThanOrEqualTo(5)
                .allSatisfy(table -> assertThat(table).matches("[A-Za-z0-9_]+\\.[A-Za-z0-9_]+"));
    }

    @Test
    void reportsNoWriteAccessForAReadOnlyRole() throws SQLException {
        Assumptions.assumeTrue(container != null,
                "Creating a second role requires the disposable Testcontainers database");
        try (Connection owner = ownerConfig.open(); Statement statement = owner.createStatement()) {
            statement.execute("CREATE ROLE " + READ_ONLY_ROLE + " LOGIN PASSWORD '"
                    + READ_ONLY_PASSWORD + "'");
            statement.execute("GRANT USAGE ON SCHEMA public TO " + READ_ONLY_ROLE);
            statement.execute("GRANT SELECT ON ALL TABLES IN SCHEMA public TO " + READ_ONLY_ROLE);
        }
        ConnectionConfig readOnlyConfig = ConnectionConfig.fromJdbcUrl(ownerConfig.jdbcUrl(),
                READ_ONLY_ROLE, READ_ONLY_PASSWORD.toCharArray(), "public");

        ConnectionProbe.Result result = ConnectionProbe.probe(readOnlyConfig);

        assertThat(result.hasWritePrivileges()).isFalse();
        assertThat(result.writableTables()).isEmpty();
    }

    @Test
    void rejectsAWrongPassword() {
        ConnectionConfig wrongPassword = ConnectionConfig.fromJdbcUrl(ownerConfig.jdbcUrl(),
                ownerConfig.user(), "definitely-not-the-password".toCharArray(), "public");

        assertThatThrownBy(() -> ConnectionProbe.probe(wrongPassword))
                .isInstanceOf(SQLException.class);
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
