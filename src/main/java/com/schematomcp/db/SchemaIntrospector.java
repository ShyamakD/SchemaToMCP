package com.schematomcp.db;

import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.Stage;
import com.schematomcp.core.StageResult;
import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.IndexInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.UniqueConstraintInfo;
import java.sql.Array;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Hand-written PostgreSQL schema introspector implementing the introspection stage.
 *
 * <p>One connection is used to read the server version and the table list. Every table is
 * then processed by a separate task on a fixed thread pool named {@code introspect-N}; each
 * task borrows its own connection from the supplied {@link SimpleConnectionPool}. The stage
 * reports progress through a {@link ProgressListener} and observes cooperative cancellation
 * through a {@link CancellationToken}.</p>
 *
 * <p>This class is thread-safe: the processed-thread registry is concurrent and every
 * introspection task owns its JDBC connection for the duration of the task.</p>
 */
public final class SchemaIntrospector {

    private static final Duration BORROW_TIMEOUT = Duration.ofSeconds(30);
    private static final long POLL_INTERVAL_MS = 100L;
    private static final Set<String> EXCLUDED_SCHEMAS = Set.of("pg_catalog", "information_schema");

    private final SimpleConnectionPool pool;
    private final int threads;
    private final Set<String> workerThreads = ConcurrentHashMap.newKeySet();

    /**
     * Creates an introspector.
     *
     * @param pool    connection pool used by the introspection tasks
     * @param threads number of worker threads, must be positive
     * @throws IllegalArgumentException if {@code threads} is not positive
     * @throws NullPointerException     if {@code pool} is {@code null}
     */
    public SchemaIntrospector(SimpleConnectionPool pool, int threads) {
        this.pool = Objects.requireNonNull(pool, "pool");
        if (threads <= 0) {
            throw new IllegalArgumentException("threads must be positive, was " + threads);
        }
        this.threads = threads;
    }

    /**
     * Introspects every base table in the given schema.
     *
     * <p>The method reads the product version and table list on a single borrowed connection,
     * then processes one table per task. A failure in any table aborts the stage, names the
     * failing table in the thrown exception and discards all partial results.</p>
     *
     * @param schema   schema to introspect
     * @param listener progress listener, called from the introspection thread and workers
     * @param token    cooperative cancellation token
     * @return an immutable model sorted by table name with foreign keys sorted by name
     * @throws SQLException         if the schema cannot be read or a table fails
     * @throws CancellationException if the token was cancelled
     */
    public SchemaModel introspect(String schema, ProgressListener listener,
                                  CancellationToken token) throws SQLException {
        Objects.requireNonNull(schema, "schema");
        Objects.requireNonNull(listener, "listener");
        Objects.requireNonNull(token, "token");

        String productVersion;
        List<String> tableNames = new ArrayList<>();
        try (PooledConnection pooled = borrow()) {
            Connection connection = pooled.connection();
            productVersion = connection.getMetaData().getDatabaseProductVersion();
            try (ResultSet resultSet = connection.getMetaData()
                    .getTables(null, schema, "%", new String[] {"TABLE"})) {
                while (resultSet.next()) {
                    tableNames.add(resultSet.getString("TABLE_NAME"));
                }
            }
        }
        tableNames.sort(Comparator.naturalOrder());

        ExecutorService executor = Executors.newFixedThreadPool(threads, threadFactory());
        CompletionService<TableResult> completion = new ExecutorCompletionService<>(executor);
        Map<Future<TableResult>, String> futureTables = new HashMap<>();
        boolean stageStarted = false;
        boolean stageFinished = false;
        try {
            listener.stageStarted(Stage.INTROSPECT, tableNames.size());
            stageStarted = true;

            for (String tableName : tableNames) {
                token.throwIfCancelled();
                Future<TableResult> future = completion.submit(() -> {
                    token.throwIfCancelled();
                    return introspectTable(schema, tableName);
                });
                futureTables.put(future, tableName);
            }

            List<TableInfo> tables = new ArrayList<>(tableNames.size());
            List<ForeignKeyInfo> foreignKeys = new ArrayList<>();
            int completed = 0;
            while (completed < tableNames.size()) {
                token.throwIfCancelled();
                Future<TableResult> future;
                try {
                    future = completion.poll(POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SQLException("Interrupted while introspecting tables", e);
                }
                if (future == null) {
                    continue;
                }
                completed++;
                String tableName = futureTables.get(future);
                try {
                    TableResult result = future.get();
                    tables.add(result.table());
                    foreignKeys.addAll(result.foreignKeys());
                    listener.unitCompleted(Stage.INTROSPECT, tableName);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SQLException(
                            "Interrupted while introspecting table '" + tableName + "'", e);
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (token.isCancelled() || cause instanceof CancellationException) {
                        throw new CancellationException("Operation cancelled");
                    }
                    String detail = cause == null || cause.getMessage() == null
                            ? String.valueOf(cause) : cause.getMessage();
                    throw new SQLException(
                            "Failed to introspect table '" + tableName + "': " + detail, cause);
                }
            }

            tables.sort(Comparator.comparing(TableInfo::name));
            foreignKeys.sort(Comparator.comparing(ForeignKeyInfo::name));
            SchemaModel model = new SchemaModel(productVersion, schema, tables, foreignKeys);
            stageFinished = true;
            listener.stageFinished(Stage.INTROSPECT, StageResult.SUCCESS);
            return model;
        } catch (CancellationException e) {
            if (stageStarted && !stageFinished) {
                listener.stageFinished(Stage.INTROSPECT, StageResult.CANCELLED);
            }
            throw e;
        } catch (SQLException e) {
            if (stageStarted && !stageFinished) {
                listener.stageFinished(Stage.INTROSPECT,
                        token.isCancelled() ? StageResult.CANCELLED : StageResult.FAILED);
            }
            throw e;
        } catch (RuntimeException e) {
            if (stageStarted && !stageFinished) {
                listener.stageFinished(Stage.INTROSPECT,
                        token.isCancelled() ? StageResult.CANCELLED : StageResult.FAILED);
            }
            throw e;
        } finally {
            for (Future<TableResult> future : futureTables.keySet()) {
                future.cancel(true);
            }
            executor.shutdownNow();
        }
    }

    /**
     * Returns the names of the worker threads that processed at least one table.
     *
     * <p>The returned set is an immutable snapshot intended for tests and diagnostics.</p>
     *
     * @return thread names such as {@code introspect-1}
     */
    public Set<String> workerThreadNames() {
        return Set.copyOf(workerThreads);
    }

    /**
     * Lists the non-system schemas visible to the configured user.
     *
     * <p>{@code pg_catalog}, {@code information_schema} and schemas whose name starts with
     * {@code pg_toast} are excluded. The result is sorted by name.</p>
     *
     * @return visible schema names
     * @throws SQLException if the schema list cannot be read
     */
    public List<String> listSchemas() throws SQLException {
        List<String> schemas = new ArrayList<>();
        try (PooledConnection pooled = borrow()) {
            DatabaseMetaData metaData = pooled.connection().getMetaData();
            try (ResultSet resultSet = metaData.getSchemas()) {
                while (resultSet.next()) {
                    String name = resultSet.getString("TABLE_SCHEM");
                    if (name == null || EXCLUDED_SCHEMAS.contains(name)
                            || name.startsWith("pg_toast")) {
                        continue;
                    }
                    schemas.add(name);
                }
            }
        }
        Collections.sort(schemas);
        return schemas;
    }

    private TableResult introspectTable(String schema, String tableName) throws SQLException {
        workerThreads.add(Thread.currentThread().getName());
        try (PooledConnection pooled = borrow()) {
            Connection connection = pooled.connection();
            List<ColumnInfo> columns = readColumns(connection, schema, tableName);
            List<String> primaryKey = readPrimaryKey(connection, schema, tableName);
            List<ForeignKeyInfo> foreignKeys = readForeignKeys(connection, schema, tableName);
            List<IndexInfo> indexes = readIndexes(connection, schema, tableName);
            List<UniqueConstraintInfo> uniqueConstraints =
                    readUniqueConstraints(connection, schema, tableName);
            TableMeta tableMeta = readTableMeta(connection, schema, tableName);
            TableInfo table = new TableInfo(tableName, tableMeta.comment(), columns, primaryKey,
                    uniqueConstraints, indexes, tableMeta.estimatedRows());
            return new TableResult(table, foreignKeys);
        }
    }

    private List<ColumnInfo> readColumns(Connection connection, String schema, String table)
            throws SQLException {
        Map<String, ColumnExtras> extras = readColumnExtras(connection, schema, table);
        List<ColumnInfo> columns = new ArrayList<>();
        DatabaseMetaData metaData = connection.getMetaData();
        try (ResultSet resultSet = metaData.getColumns(null, schema, table, "%")) {
            while (resultSet.next()) {
                String name = resultSet.getString("COLUMN_NAME");
                int ordinal = resultSet.getInt("ORDINAL_POSITION");
                int jdbcType = resultSet.getInt("DATA_TYPE");
                boolean nullable = resultSet.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls;
                boolean hasDefault = resultSet.getString("COLUMN_DEF") != null;

                ColumnExtras extra = extras.get(name);
                String pgType = extra != null && extra.typeName() != null
                        ? extra.typeName() : resultSet.getString("TYPE_NAME");
                String comment = extra != null ? extra.comment() : resultSet.getString("REMARKS");
                List<String> enumValues = extra != null ? extra.enumValues() : List.of();

                Integer maxLength = null;
                int size = resultSet.getInt("COLUMN_SIZE");
                if (!resultSet.wasNull() && isCharacterType(jdbcType) && size > 0
                        && !"text".equals(pgType)) {
                    maxLength = size;
                }

                columns.add(new ColumnInfo(name, ordinal, pgType, jdbcType, nullable, hasDefault,
                        maxLength, comment, enumValues));
            }
        }
        columns.sort(Comparator.comparingInt(ColumnInfo::ordinal));
        return columns;
    }

    private Map<String, ColumnExtras> readColumnExtras(Connection connection, String schema,
                                                        String table) throws SQLException {
        String sql = """
                SELECT a.attname,
                       t.typname,
                       t.typtype,
                       col_description(c.oid, a.attnum) AS comment,
                       (SELECT array_agg(e.enumlabel ORDER BY e.enumsortorder)
                          FROM pg_enum e
                         WHERE e.enumtypid = t.oid) AS enum_labels
                  FROM pg_attribute a
                  JOIN pg_class c ON c.oid = a.attrelid
                  JOIN pg_namespace n ON n.oid = c.relnamespace
                  JOIN pg_type t ON t.oid = a.atttypid
                 WHERE n.nspname = ? AND c.relname = ?
                   AND a.attnum > 0 AND NOT a.attisdropped
                 ORDER BY a.attnum
                """;
        Map<String, ColumnExtras> extras = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    String name = resultSet.getString("attname");
                    String typeName = resultSet.getString("typname");
                    String comment = resultSet.getString("comment");
                    List<String> enumValues = List.of();
                    if ("e".equals(resultSet.getString("typtype"))) {
                        enumValues = readEnumLabels(resultSet.getArray("enum_labels"));
                    }
                    extras.put(name, new ColumnExtras(typeName, comment, enumValues));
                }
            }
        }
        return extras;
    }

    private static List<String> readEnumLabels(Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        try {
            Object raw = array.getArray();
            if (!(raw instanceof Object[] values)) {
                return List.of();
            }
            List<String> labels = new ArrayList<>(values.length);
            for (Object value : values) {
                labels.add(String.valueOf(value));
            }
            return labels;
        } finally {
            array.free();
        }
    }

    private List<String> readPrimaryKey(Connection connection, String schema, String table)
            throws SQLException {
        List<KeyPart> parts = new ArrayList<>();
        try (ResultSet resultSet = connection.getMetaData()
                .getPrimaryKeys(null, schema, table)) {
            while (resultSet.next()) {
                parts.add(new KeyPart(resultSet.getInt("KEY_SEQ"),
                        resultSet.getString("COLUMN_NAME"), null, null));
            }
        }
        parts.sort(Comparator.comparingInt(KeyPart::sequence));
        List<String> primaryKey = new ArrayList<>(parts.size());
        for (KeyPart part : parts) {
            primaryKey.add(part.fromColumn());
        }
        return primaryKey;
    }

    private List<ForeignKeyInfo> readForeignKeys(Connection connection, String schema, String table)
            throws SQLException {
        Map<String, List<KeyPart>> grouped = new LinkedHashMap<>();
        try (ResultSet resultSet = connection.getMetaData()
                .getImportedKeys(null, schema, table)) {
            while (resultSet.next()) {
                String name = resultSet.getString("FK_NAME");
                if (name == null) {
                    name = "fk_" + table + "_" + resultSet.getString("PKTABLE_NAME")
                            + "_" + resultSet.getInt("KEY_SEQ");
                }
                KeyPart part = new KeyPart(resultSet.getInt("KEY_SEQ"),
                        resultSet.getString("FKCOLUMN_NAME"),
                        resultSet.getString("PKTABLE_NAME"),
                        resultSet.getString("PKCOLUMN_NAME"));
                grouped.computeIfAbsent(name, key -> new ArrayList<>()).add(part);
            }
        }
        List<ForeignKeyInfo> foreignKeys = new ArrayList<>(grouped.size());
        for (Map.Entry<String, List<KeyPart>> entry : grouped.entrySet()) {
            List<KeyPart> parts = entry.getValue();
            parts.sort(Comparator.comparingInt(KeyPart::sequence));
            List<String> fromColumns = new ArrayList<>(parts.size());
            List<String> toColumns = new ArrayList<>(parts.size());
            for (KeyPart part : parts) {
                fromColumns.add(part.fromColumn());
                toColumns.add(part.toColumn());
            }
            String toTable = parts.isEmpty() ? null : parts.get(0).toTable();
            foreignKeys.add(new ForeignKeyInfo(entry.getKey(), table, fromColumns, toTable,
                    toColumns));
        }
        return foreignKeys;
    }

    private List<IndexInfo> readIndexes(Connection connection, String schema, String table)
            throws SQLException {
        Map<String, List<IndexPart>> grouped = new LinkedHashMap<>();
        Map<String, Boolean> uniqueByName = new HashMap<>();
        try (ResultSet resultSet = connection.getMetaData()
                .getIndexInfo(null, schema, table, false, true)) {
            while (resultSet.next()) {
                if (resultSet.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic) {
                    continue;
                }
                String name = resultSet.getString("INDEX_NAME");
                if (name == null) {
                    continue;
                }
                String column = resultSet.getString("COLUMN_NAME");
                boolean unique = !resultSet.getBoolean("NON_UNIQUE");
                uniqueByName.put(name, unique);
                List<IndexPart> parts = grouped.computeIfAbsent(name, key -> new ArrayList<>());
                if (column != null) {
                    parts.add(new IndexPart(resultSet.getInt("ORDINAL_POSITION"), column));
                }
            }
        }
        List<IndexInfo> indexes = new ArrayList<>(grouped.size());
        for (Map.Entry<String, List<IndexPart>> entry : grouped.entrySet()) {
            List<IndexPart> parts = entry.getValue();
            parts.sort(Comparator.comparingInt(IndexPart::position));
            List<String> columns = new ArrayList<>(parts.size());
            for (IndexPart part : parts) {
                columns.add(part.column());
            }
            indexes.add(new IndexInfo(entry.getKey(), columns,
                    uniqueByName.getOrDefault(entry.getKey(), false)));
        }
        indexes.sort(Comparator.comparing(IndexInfo::name));
        return indexes;
    }

    private List<UniqueConstraintInfo> readUniqueConstraints(Connection connection, String schema,
                                                             String table) throws SQLException {
        String sql = """
                SELECT con.conname, a.attname
                  FROM pg_constraint con
                  JOIN pg_class c ON c.oid = con.conrelid
                  JOIN pg_namespace n ON n.oid = c.relnamespace
                  CROSS JOIN LATERAL unnest(con.conkey) WITH ORDINALITY AS k(attnum, ord)
                  JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum = k.attnum
                 WHERE n.nspname = ? AND c.relname = ? AND con.contype = 'u'
                 ORDER BY con.conname, k.ord
                """;
        Map<String, List<String>> grouped = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    grouped.computeIfAbsent(resultSet.getString("conname"),
                            key -> new ArrayList<>()).add(resultSet.getString("attname"));
                }
            }
        }
        List<UniqueConstraintInfo> constraints = new ArrayList<>(grouped.size());
        for (Map.Entry<String, List<String>> entry : grouped.entrySet()) {
            constraints.add(new UniqueConstraintInfo(entry.getKey(), entry.getValue()));
        }
        constraints.sort(Comparator.comparing(UniqueConstraintInfo::name));
        return constraints;
    }

    private TableMeta readTableMeta(Connection connection, String schema, String table)
            throws SQLException {
        String sql = """
                SELECT obj_description(c.oid, 'pg_class') AS comment,
                       c.reltuples AS estimated_rows
                  FROM pg_class c
                  JOIN pg_namespace n ON n.oid = c.relnamespace
                 WHERE n.nspname = ? AND c.relname = ?
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    String comment = resultSet.getString("comment");
                    long estimatedRows = resultSet.getLong("estimated_rows");
                    if (resultSet.wasNull() || estimatedRows < 0) {
                        estimatedRows = -1;
                    }
                    return new TableMeta(comment, estimatedRows);
                }
            }
        }
        return new TableMeta(null, -1);
    }

    private PooledConnection borrow() throws SQLException {
        try {
            return pool.borrow(BORROW_TIMEOUT);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while waiting for a pooled connection", e);
        }
    }

    private static boolean isCharacterType(int jdbcType) {
        return switch (jdbcType) {
            case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR, Types.NCHAR, Types.NVARCHAR,
                 Types.LONGNVARCHAR -> true;
            default -> false;
        };
    }

    private static ThreadFactory threadFactory() {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, "introspect-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    private record TableResult(TableInfo table, List<ForeignKeyInfo> foreignKeys) {
    }

    private record ColumnExtras(String typeName, String comment, List<String> enumValues) {
    }

    private record TableMeta(String comment, long estimatedRows) {
    }

    private record KeyPart(int sequence, String fromColumn, String toTable, String toColumn) {
    }

    private record IndexPart(int position, String column) {
    }
}
