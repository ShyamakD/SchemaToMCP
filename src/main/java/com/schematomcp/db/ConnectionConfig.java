package com.schematomcp.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Immutable PostgreSQL connection settings.
 *
 * <p>The configuration can either be assembled from individual connection fields or created
 * from a fully pasted JDBC URL. The password is stored as a {@code char[]} and is never
 * included in {@link #jdbcUrl()} or exposed by {@link #toString()}.</p>
 */
public final class ConnectionConfig {

    private static final String JDBC_PREFIX = "jdbc:postgresql://";

    private final String host;
    private final int port;
    private final String database;
    private final String user;
    private final char[] password;
    private final String sslMode;
    private final String schema;
    private final String explicitJdbcUrl;

    private ConnectionConfig(String host, int port, String database, String user, char[] password,
                             String sslMode, String schema, String explicitJdbcUrl) {
        this.host = host;
        this.port = port;
        this.database = database;
        this.user = Objects.requireNonNull(user, "user");
        this.password = password == null ? new char[0] : password.clone();
        this.sslMode = sslMode;
        this.schema = Objects.requireNonNull(schema, "schema");
        this.explicitJdbcUrl = explicitJdbcUrl;
    }

    /**
     * Creates a configuration from the individual PostgreSQL connection fields.
     *
     * @param host     server host name or address
     * @param port     server port, between 1 and 65535
     * @param database database name
     * @param user     login user
     * @param password password characters, or {@code null} for an empty password
     * @param sslMode  PostgreSQL {@code sslmode} value; {@code null} or blank defaults to
     *                 {@code prefer}
     * @param schema   schema to introspect
     * @return a new immutable configuration
     * @throws IllegalArgumentException if {@code port} is outside the valid range
     * @throws NullPointerException     if {@code host}, {@code database}, {@code user} or
     *                                  {@code schema} is {@code null}
     */
    public static ConnectionConfig of(String host, int port, String database, String user,
                                      char[] password, String sslMode, String schema) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(database, "database");
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("port must be between 1 and 65535, was " + port);
        }
        return new ConnectionConfig(host, port, database, user, password, sslMode, schema, null);
    }

    /**
     * Creates a configuration from an already assembled JDBC URL.
     *
     * <p>The supplied URL is returned verbatim by {@link #jdbcUrl()}; callers must ensure it
     * does not contain a password. The password is passed separately to
     * {@link #open()}.</p>
     *
     * @param jdbcUrl  full PostgreSQL JDBC URL, for example
     *                 {@code jdbc:postgresql://localhost:5432/shop}
     * @param user     login user
     * @param password password characters, or {@code null} for an empty password
     * @param schema   schema to introspect
     * @return a new immutable configuration
     * @throws NullPointerException if {@code jdbcUrl}, {@code user} or {@code schema} is
     *                              {@code null}
     */
    public static ConnectionConfig fromJdbcUrl(String jdbcUrl, String user, char[] password,
                                               String schema) {
        Objects.requireNonNull(jdbcUrl, "jdbcUrl");
        return new ConnectionConfig(null, -1, null, user, password, null, schema, jdbcUrl);
    }

    /**
     * Returns the JDBC URL for this configuration.
     *
     * <p>Configurations created with {@link #fromJdbcUrl(String, String, char[], String)}
     * return the original pasted URL. Configurations created with
     * {@link #of(String, int, String, String, char[], String, String)} build
     * {@code jdbc:postgresql://host:port/db?sslmode=...&ApplicationName=SchemaToMCP}.
     * The URL never contains the password.</p>
     *
     * @return the password-free JDBC URL
     */
    public String jdbcUrl() {
        if (explicitJdbcUrl != null) {
            return explicitJdbcUrl;
        }
        String mode = sslMode == null || sslMode.isBlank() ? "prefer" : sslMode;
        return JDBC_PREFIX + host + ":" + port + "/" + database
                + "?sslmode=" + mode + "&ApplicationName=SchemaToMCP";
    }

    /**
     * Returns the schema to introspect.
     *
     * @return the schema name
     */
    public String schema() {
        return schema;
    }

    /**
     * Returns the login user.
     *
     * @return the user name
     */
    public String user() {
        return user;
    }

    /**
     * Returns a copy of the password characters.
     *
     * <p>The returned array is a defensive copy; callers may clear it after use. The password is
     * never included in {@link #jdbcUrl()} or {@link #toString()}.</p>
     *
     * @return a new array containing the password characters; never {@code null}
     */
    public char[] password() {
        return password.clone();
    }

    /**
     * Opens a new JDBC connection using this configuration.
     *
     * @return a new connection that the caller must close
     * @throws SQLException if the connection cannot be established
     */
    public Connection open() throws SQLException {
        return DriverManager.getConnection(jdbcUrl(), user, new String(password));
    }

    /**
     * Returns a diagnostic representation with the password masked.
     *
     * @return a string that never contains the password
     */
    @Override
    public String toString() {
        return "ConnectionConfig{host='" + host + "', port=" + port + ", database='" + database
                + "', user='" + user + "', password=****, sslMode='" + sslMode + "', schema='"
                + schema + "', jdbcUrl='" + jdbcUrl() + "'}";
    }
}
