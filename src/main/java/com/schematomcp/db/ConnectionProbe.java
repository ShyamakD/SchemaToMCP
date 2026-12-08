package com.schematomcp.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Lightweight connectivity and privilege check for a PostgreSQL database.
 *
 * <p>{@link #probe(ConnectionConfig)} opens exactly one connection through
 * {@link ConnectionConfig#open()}, reads the server version, the current user, the visible
 * non-system schemas and whether the user may write to any ordinary table, and always closes
 * the connection again. The probe performs no DDL and leaves the database unchanged.</p>
 */
public final class ConnectionProbe {

    /**
     * Result of a successful probe.
     *
     * @param serverVersion      server version reported by the JDBC driver
     * @param currentUser        name of the authenticated database user
     * @param schemas            non-system schemas visible to the user, sorted by name
     * @param hasWritePrivileges {@code true} when the user may {@code INSERT}, {@code UPDATE}
     *                           or {@code DELETE} on at least one ordinary table
     * @param writableTables     up to five writable tables formatted as {@code schema.table}
     */
    public record Result(String serverVersion, String currentUser, List<String> schemas,
                         boolean hasWritePrivileges, List<String> writableTables) {

        /**
         * Creates an immutable result, replacing {@code null} lists with empty ones.
         */
        public Result {
            schemas = schemas == null ? List.of() : List.copyOf(schemas);
            writableTables = writableTables == null ? List.of() : List.copyOf(writableTables);
        }
    }

    private ConnectionProbe() {
    }

    /**
     * Probes the database described by the given configuration.
     *
     * @param config connection settings, never {@code null}
     * @return the probe result
     * @throws SQLException         if the connection cannot be opened or a query fails
     * @throws NullPointerException if {@code config} is {@code null}
     */
    public static Result probe(ConnectionConfig config) throws SQLException {
        Objects.requireNonNull(config, "config");
        try (Connection connection = config.open()) {
            String rawVersion = connection.getMetaData().getDatabaseProductVersion();
            String serverVersion = rawVersion.startsWith("PostgreSQL") ? rawVersion : "PostgreSQL " + rawVersion;
            String currentUser = readCurrentUser(connection);
            List<String> schemas = readSchemas(connection);
            List<String> writableTables = readWritableTables(connection);
            return new Result(serverVersion, currentUser, schemas, !writableTables.isEmpty(),
                    writableTables);
        }
    }

    private static String readCurrentUser(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT current_user")) {
            return resultSet.next() ? resultSet.getString(1) : null;
        }
    }

    private static List<String> readSchemas(Connection connection) throws SQLException {
        String sql = """
                SELECT nspname
                  FROM pg_namespace
                 WHERE nspname <> 'pg_catalog'
                   AND nspname <> 'information_schema'
                   AND nspname NOT LIKE 'pg_toast%'
                 ORDER BY nspname
                """;
        List<String> schemas = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                schemas.add(resultSet.getString(1));
            }
        }
        return schemas;
    }

    private static List<String> readWritableTables(Connection connection) throws SQLException {
        String sql = """
                SELECT n.nspname, c.relname
                  FROM pg_class c
                  JOIN pg_namespace n ON n.oid = c.relnamespace
                 WHERE c.relkind = 'r'
                   AND n.nspname <> 'pg_catalog'
                   AND n.nspname <> 'information_schema'
                   AND n.nspname NOT LIKE 'pg_toast%'
                   AND (has_table_privilege(c.oid, 'INSERT')
                        OR has_table_privilege(c.oid, 'UPDATE')
                        OR has_table_privilege(c.oid, 'DELETE'))
                 ORDER BY n.nspname, c.relname
                 LIMIT 5
                """;
        List<String> tables = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                tables.add(resultSet.getString(1) + "." + resultSet.getString(2));
            }
        }
        return tables;
    }
}
