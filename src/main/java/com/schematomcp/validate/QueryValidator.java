package com.schematomcp.validate;
import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.LogLevel;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.Stage;
import com.schematomcp.core.StageResult;
import com.schematomcp.db.PooledConnection;
import com.schematomcp.db.SimpleConnectionPool;
import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ParamDef;
import com.schematomcp.model.QueryCheck;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.model.ValidationReport;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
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
 * Validates enabled tool queries with {@code EXPLAIN (FORMAT JSON)} on a pool named
 * {@code validate-N}.
 *
 * <p>Each task binds typed dummy parameters (first enum label for enum columns, the declared
 * default for {@code limit}/{@code offset}) and always rolls back. A failing query becomes an
 * unsuccessful {@link QueryCheck}; cancellation cancels running statements.</p>
 */
public final class QueryValidator {
    private static final String EXPLAIN_PREFIX = "EXPLAIN (FORMAT JSON) ";
    private final SimpleConnectionPool pool;
    private final int threads;
    private final Set<String> workerThreads = ConcurrentHashMap.newKeySet();
    /**
     * Creates a validator.
     *
     * @param pool    connection pool used by the validation tasks
     * @param threads number of validation threads, must be positive
     */
    public QueryValidator(SimpleConnectionPool pool, int threads) {
        this.pool = Objects.requireNonNull(pool, "pool");
        if (threads <= 0) {
            throw new IllegalArgumentException("threads must be positive, was " + threads);
        }
        this.threads = threads;
    }
    /**
     * Validates all enabled tools in a plan.
     *
     * @param plan     tool plan to validate
     * @param model    schema model used to resolve enum parameters
     * @param listener progress listener
     * @param token    cooperative cancellation token
     * @return a report with one check per enabled tool
     */
    public ValidationReport validate(ToolPlan plan, SchemaModel model, ProgressListener listener,
                                     CancellationToken token) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(listener, "listener");
        Objects.requireNonNull(token, "token");
        token.throwIfCancelled();
        List<ToolDef> tools = plan.tools().stream().filter(ToolDef::enabled).toList();
        listener.stageStarted(Stage.VALIDATE, tools.size());
        long wallStart = System.nanoTime();
        ExecutorService executor = Executors.newFixedThreadPool(threads, threadFactory());
        CompletionService<QueryCheck> completion = new ExecutorCompletionService<>(executor);
        Map<Future<QueryCheck>, ToolDef> futures = new LinkedHashMap<>();
        Set<Statement> runningStatements = ConcurrentHashMap.newKeySet();
        List<QueryCheck> checks = new ArrayList<>(tools.size());
        try {
            for (ToolDef tool : tools) {
                token.throwIfCancelled();
                futures.put(completion.submit(
                        () -> runOne(tool, model, runningStatements, token)), tool);
            }
            int completed = 0;
            while (completed < tools.size()) {
                token.throwIfCancelled();
                Future<QueryCheck> future;
                try {
                    future = completion.poll(100L, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    cancelRunning(runningStatements, futures);
                    throw new CancellationException("Interrupted while validating queries");
                }
                if (future == null) {
                    continue;
                }
                completed++;
                ToolDef tool = futures.get(future);
                QueryCheck check;
                try {
                    check = future.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    cancelRunning(runningStatements, futures);
                    throw new CancellationException("Interrupted while validating queries");
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof CancellationException || token.isCancelled()) {
                        cancelRunning(runningStatements, futures);
                        throw new CancellationException("Validation cancelled");
                    }
                    check = new QueryCheck(tool.name(), false, message(cause), Duration.ZERO);
                }
                checks.add(check);
                listener.unitCompleted(Stage.VALIDATE, tool.name());
            }
            ValidationReport report = new ValidationReport(checks);
            Duration wall = Duration.ofNanos(System.nanoTime() - wallStart);
            listener.log(LogLevel.INFO, "Validated " + checks.size() + " queries in "
                    + wall.toMillis() + " ms; sum of per-query times "
                    + report.sequentialEstimate().toMillis() + " ms");
            listener.stageFinished(Stage.VALIDATE,
                    report.failures().isEmpty() ? StageResult.SUCCESS : StageResult.FAILED);
            return report;
        } catch (CancellationException e) {
            cancelRunning(runningStatements, futures);
            listener.stageFinished(Stage.VALIDATE, StageResult.CANCELLED);
            throw e;
        } finally {
            cancelRunning(runningStatements, futures);
            executor.shutdownNow();
        }
    }
    /**
     * Returns the names of the worker threads that validated at least one query.
     *
     * @return an immutable snapshot such as {@code validate-1}
     */
    public Set<String> workerThreadNames() {
        return Set.copyOf(workerThreads);
    }
    private QueryCheck runOne(ToolDef tool, SchemaModel model, Set<Statement> runningStatements,
                              CancellationToken token) {
        token.throwIfCancelled();
        workerThreads.add(Thread.currentThread().getName());
        long start = System.nanoTime();
        Connection connection = null;
        PreparedStatement statement = null;
        try (PooledConnection pooled = pool.borrow(Duration.ofSeconds(30))) {
            connection = pooled.connection();
            try {
                statement = connection.prepareStatement(EXPLAIN_PREFIX + tool.sql());
                bindParameters(statement, tool, model);
                runningStatements.add(statement);
                try {
                    token.throwIfCancelled();
                    try (ResultSet resultSet = statement.executeQuery()) {
                        while (resultSet.next()) {
                            // Only successful execution matters; the plan is not inspected.
                        }
                    }
                    return new QueryCheck(tool.name(), true, null,
                            Duration.ofNanos(System.nanoTime() - start));
                } finally {
                    runningStatements.remove(statement);
                }
            } finally {
                if (statement != null) {
                    runningStatements.remove(statement);
                    try {
                        statement.close();
                    } catch (SQLException | RuntimeException ignored) {
                        // A statement that cannot be closed is already unusable.
                    }
                }
                try {
                    connection.rollback();
                } catch (SQLException | RuntimeException ignored) {
                    // Closing the pooled connection performs its own rollback.
                }
            }
        } catch (CancellationException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (token.isCancelled()) {
                throw new CancellationException("Validation cancelled");
            }
            return new QueryCheck(tool.name(), false,
                    "Interrupted while waiting for a pooled connection",
                    Duration.ofNanos(System.nanoTime() - start));
        } catch (Exception e) {
            if (token.isCancelled()) {
                throw new CancellationException("Validation cancelled");
            }
            return new QueryCheck(tool.name(), false, message(e),
                    Duration.ofNanos(System.nanoTime() - start));
        }
    }
    private static void bindParameters(PreparedStatement statement, ToolDef tool,
                                       SchemaModel model) throws SQLException {
        List<ParamDef> params = tool.params();
        for (int i = 0; i < params.size(); i++) {
            ParamDef param = params.get(i);
            int index = i + 1;
            if (param.column() == null) {
                statement.setInt(index, param.defaultValue() == null ? 0 : param.defaultValue());
                continue;
            }
            ColumnInfo column = findColumn(model, tool.table(), param.column());
            if (column != null && !column.enumValues().isEmpty()) {
                statement.setObject(index, column.enumValues().get(0), Types.OTHER);
            } else {
                statement.setObject(index, dummyValue(param.type().javaType()));
            }
        }
    }
    private static ColumnInfo findColumn(SchemaModel model, String tableName, String columnName) {
        for (TableInfo table : model.tables()) {
            if (!table.name().equals(tableName)) {
                continue;
            }
            for (ColumnInfo column : table.columns()) {
                if (column.name().equals(columnName)) {
                    return column;
                }
            }
        }
        return null;
    }
    private static Object dummyValue(String javaType) {
        if (javaType == null) {
            return "";
        }
        return switch (javaType) {
            case "Integer" -> 0;
            case "Long" -> 0L;
            case "java.math.BigDecimal" -> BigDecimal.ZERO;
            case "Double" -> 0d;
            case "Boolean" -> false;
            case "java.util.UUID" -> new UUID(0, 0);
            case "java.time.LocalDate" -> LocalDate.EPOCH;
            case "java.time.LocalDateTime" -> LocalDateTime.of(1970, 1, 1, 0, 0);
            case "java.time.OffsetDateTime" ->
                    OffsetDateTime.of(1970, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
            default -> "";
        };
    }
    private static void cancelRunning(Set<Statement> runningStatements,
                                      Map<Future<QueryCheck>, ToolDef> futures) {
        for (Statement statement : runningStatements) {
            try {
                statement.cancel();
            } catch (SQLException | RuntimeException ignored) {
                // The statement is already finished or the connection is gone.
            }
        }
        for (Future<QueryCheck> future : futures.keySet()) {
            future.cancel(true);
        }
    }
    private static String message(Throwable throwable) {
        if (throwable == null) {
            return "unknown error";
        }
        String message = throwable.getMessage();
        return message == null || message.isBlank()
                ? throwable.getClass().getSimpleName() : message;
    }
    private static ThreadFactory threadFactory() {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, "validate-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
