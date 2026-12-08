package com.schematomcp.db;

import java.sql.Connection;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A borrowed connection that is returned to its {@link SimpleConnectionPool} when closed.
 *
 * <p>Closing a pooled connection rolls back any open transaction in the pool and is
 * idempotent: only the first call returns the connection. {@link #close()} never throws a
 * checked exception.</p>
 */
public final class PooledConnection implements AutoCloseable {

    private final SimpleConnectionPool pool;
    private final Connection connection;
    private final AtomicBoolean closed = new AtomicBoolean();

    PooledConnection(SimpleConnectionPool pool, Connection connection) {
        this.pool = pool;
        this.connection = connection;
    }

    /**
     * Returns the underlying JDBC connection.
     *
     * @return the borrowed connection, never {@code null}
     */
    public Connection connection() {
        return connection;
    }

    /**
     * Returns the connection to the pool and rolls back any open transaction. Repeated calls
     * have no effect. This method never throws a checked exception.
     */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            pool.returnConnection(connection);
        }
    }
}
