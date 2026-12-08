package com.schematomcp.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.time.Duration;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Hand-written, fixed-size, lazily populated JDBC connection pool.
 *
 * <p>Idle connections are kept in an {@link ArrayBlockingQueue} while a {@link Semaphore}
 * bounds the number of connections that may be borrowed at the same time. Connections are
 * created on demand and never exceed the configured {@code maxSize}. Every connection is
 * configured on creation with {@code readOnly=true}, {@code autoCommit=false} and a
 * per-statement timeout of five seconds. Returned connections are rolled back before they
 * become available again, and connections that fail an {@code isValid(1)} check are
 * discarded and replaced.</p>
 *
 * <p>This class is thread-safe. A single JDBC connection is never handed to two callers at
 * the same time.</p>
 */
public final class SimpleConnectionPool {

    private static final String STATEMENT_TIMEOUT_SQL = "SET statement_timeout = '5s'";

    /** Source of new JDBC connections used when the pool needs to grow. */
    @FunctionalInterface
    public interface ConnectionFactory {

        /**
         * Creates a brand-new JDBC connection.
         *
         * @return a non-null connection
         * @throws SQLException if the connection cannot be established
         */
        Connection create() throws SQLException;
    }

    private final ConnectionFactory factory;
    private final int maxSize;
    private final ArrayBlockingQueue<Connection> idle;
    private final Semaphore permits;
    private final Set<Connection> allConnections = new HashSet<>();
    private final ReentrantLock lock = new ReentrantLock();

    private volatile boolean shutdown;

    /**
     * Creates a pool using the default size of {@code min(8, availableProcessors * 2)}.
     *
     * @param factory source of new connections
     */
    public SimpleConnectionPool(ConnectionFactory factory) {
        this(factory, Math.min(8, Runtime.getRuntime().availableProcessors() * 2));
    }

    /**
     * Creates a pool with a fixed maximum size.
     *
     * @param factory source of new connections
     * @param maxSize maximum number of simultaneously borrowed connections, must be positive
     * @throws IllegalArgumentException if {@code maxSize} is not positive
     * @throws NullPointerException     if {@code factory} is {@code null}
     */
    public SimpleConnectionPool(ConnectionFactory factory, int maxSize) {
        this.factory = Objects.requireNonNull(factory, "factory");
        if (maxSize <= 0) {
            throw new IllegalArgumentException("maxSize must be positive, was " + maxSize);
        }
        this.maxSize = maxSize;
        this.idle = new ArrayBlockingQueue<>(maxSize);
        this.permits = new Semaphore(maxSize);
    }

    /**
     * Borrows a connection from the pool, waiting up to the given timeout for a permit.
     *
     * <p>The returned {@link PooledConnection} must be closed to give the connection back to
     * the pool. Every connection is validated with {@code isValid(1)} before it is handed out,
     * and broken connections are discarded and replaced.</p>
     *
     * @param timeout maximum time to wait for an available connection
     * @return a borrowed, configured connection
     * @throws SQLTimeoutException  if no connection became available within the timeout
     * @throws SQLException         if a new connection could not be created or configured
     * @throws InterruptedException if the calling thread is interrupted while waiting
     * @throws IllegalStateException if the pool has been shut down
     */
    public PooledConnection borrow(Duration timeout) throws SQLException, InterruptedException {
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must not be negative");
        }
        ensureOpen();

        if (!permits.tryAcquire(timeout.toNanos(), TimeUnit.NANOSECONDS)) {
            throw new SQLTimeoutException(
                    "Timed out after " + timeout + " waiting for a pooled connection");
        }

        boolean handedOut = false;
        try {
            PooledConnection pooled = handOut(obtainConnection());
            handedOut = true;
            return pooled;
        } finally {
            if (!handedOut) {
                permits.release();
            }
        }
    }

    /**
     * Closes every idle and borrowed connection and marks the pool unusable.
     *
     * <p>After this method returns, {@link #borrow(Duration)} throws
     * {@link IllegalStateException}. Calling this method more than once has no additional
     * effect.</p>
     */
    public void shutdown() {
        lock.lock();
        try {
            if (shutdown) {
                return;
            }
            shutdown = true;
            Connection connection;
            while ((connection = idle.poll()) != null) {
                closeQuietly(connection);
            }
            for (Connection live : allConnections) {
                closeQuietly(live);
            }
            allConnections.clear();
            idle.clear();
        } finally {
            lock.unlock();
        }
        permits.release(maxSize);
    }

    /**
     * Returns the configured maximum number of connections.
     *
     * @return the pool's fixed maximum size
     */
    public int maxSize() {
        return maxSize;
    }

    private void ensureOpen() {
        lock.lock();
        try {
            if (shutdown) {
                throw new IllegalStateException("Connection pool is shut down");
            }
        } finally {
            lock.unlock();
        }
    }

    private Connection obtainConnection() throws SQLException {
        int attempts = 0;
        while (true) {
            attempts++;
            if (attempts > maxSize + 1) {
                throw new SQLException("Unable to obtain a healthy connection from the pool");
            }
            Connection connection = pollIdleOrCreate();
            if (isHealthy(connection)) {
                return connection;
            }
            discard(connection);
        }
    }

    private Connection pollIdleOrCreate() throws SQLException {
        Connection idleConnection;
        lock.lock();
        try {
            if (shutdown) {
                throw new IllegalStateException("Connection pool is shut down");
            }
            idleConnection = idle.poll();
        } finally {
            lock.unlock();
        }
        if (idleConnection != null) {
            return idleConnection;
        }
        return createFreshConnection();
    }

    private PooledConnection handOut(Connection connection) {
        lock.lock();
        try {
            if (shutdown) {
                allConnections.remove(connection);
                closeQuietly(connection);
                throw new IllegalStateException("Connection pool is shut down");
            }
            return new PooledConnection(this, connection);
        } finally {
            lock.unlock();
        }
    }

    private Connection createFreshConnection() throws SQLException {
        Connection connection = factory.create();
        if (connection == null) {
            throw new SQLException("ConnectionFactory returned null");
        }
        lock.lock();
        try {
            if (shutdown) {
                closeQuietly(connection);
                throw new IllegalStateException("Connection pool is shut down");
            }
            allConnections.add(connection);
        } finally {
            lock.unlock();
        }
        try {
            initialize(connection);
            return connection;
        } catch (SQLException | RuntimeException e) {
            discard(connection);
            throw e;
        }
    }

    private void initialize(Connection connection) throws SQLException {
        connection.setReadOnly(true);
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.execute(STATEMENT_TIMEOUT_SQL);
        }
        connection.commit();
    }

    private boolean isHealthy(Connection connection) {
        try {
            return connection.isValid(1);
        } catch (SQLException | RuntimeException e) {
            return false;
        }
    }

    private void discard(Connection connection) {
        lock.lock();
        try {
            allConnections.remove(connection);
        } finally {
            lock.unlock();
        }
        closeQuietly(connection);
    }

    void returnConnection(Connection connection) {
        lock.lock();
        try {
            if (shutdown) {
                allConnections.remove(connection);
                closeQuietly(connection);
                return;
            }
            try {
                connection.rollback();
            } catch (SQLException | RuntimeException e) {
                allConnections.remove(connection);
                closeQuietly(connection);
                return;
            }
            if (!idle.offer(connection)) {
                allConnections.remove(connection);
                closeQuietly(connection);
            }
        } finally {
            lock.unlock();
            permits.release();
        }
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (Exception ignored) {
            // A connection that cannot be closed is already unusable.
        }
    }
}
