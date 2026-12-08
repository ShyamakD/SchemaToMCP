package com.schematomcp.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SimpleConnectionPoolTest {

    @Test
    void initializesConnectionsOnCreation() throws Exception {
        FakeConnections factory = new FakeConnections();
        SimpleConnectionPool pool = new SimpleConnectionPool(factory::create, 2);
        try {
            assertThat(pool.maxSize()).isEqualTo(2);
            try (PooledConnection pooled = pool.borrow(Duration.ofSeconds(1))) {
                FakeConnection fake = factory.all().get(0);
                assertThat(pooled.connection()).isSameAs(fake.proxy());
                assertThat(fake.isReadOnly()).isTrue();
                assertThat(fake.isAutoCommit()).isFalse();
                assertThat(fake.executedSql()).contains("SET statement_timeout = '5s'");
            }
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void moreBorrowersThanPoolSizeAreSerialized() throws Exception {
        FakeConnections factory = new FakeConnections();
        int poolSize = 3;
        int threadCount = 16;
        int iterations = 15;
        SimpleConnectionPool pool = new SimpleConnectionPool(factory::create, poolSize);
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger currentHolders = new AtomicInteger();
        AtomicInteger maxHolders = new AtomicInteger();
        Set<Connection> inUse = ConcurrentHashMap.newKeySet();
        List<Throwable> failures = new CopyOnWriteArrayList<>();

        try {
            for (int i = 0; i < threadCount; i++) {
                executor.submit(() -> {
                    try {
                        start.await();
                        for (int j = 0; j < iterations; j++) {
                            try (PooledConnection pooled = pool.borrow(Duration.ofSeconds(10))) {
                                Connection connection = pooled.connection();
                                if (!inUse.add(connection)) {
                                    throw new AssertionError(
                                            "A connection was held by two threads at once");
                                }
                                int holders = currentHolders.incrementAndGet();
                                maxHolders.accumulateAndGet(holders, Math::max);
                                Thread.sleep(2);
                                currentHolders.decrementAndGet();
                                inUse.remove(connection);
                            }
                        }
                    } catch (Throwable t) {
                        failures.add(t);
                    }
                });
            }
            start.countDown();
            executor.shutdown();
            assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownNow();
            pool.shutdown();
        }

        assertThat(failures).isEmpty();
        assertThat(maxHolders.get()).isLessThanOrEqualTo(poolSize);
        assertThat(factory.createdCount()).isLessThanOrEqualTo(poolSize);
    }

    @Test
    void borrowTimesOutWhenPoolIsExhausted() throws Exception {
        FakeConnections factory = new FakeConnections();
        SimpleConnectionPool pool = new SimpleConnectionPool(factory::create, 1);
        try {
            PooledConnection held = pool.borrow(Duration.ofSeconds(1));
            try {
                assertThatThrownBy(() -> pool.borrow(Duration.ofMillis(150)))
                        .isInstanceOf(SQLTimeoutException.class);
            } finally {
                held.close();
            }
            try (PooledConnection reused = pool.borrow(Duration.ofSeconds(1))) {
                assertThat(reused.connection()).isSameAs(factory.all().get(0).proxy());
            }
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void shutdownClosesIdleAndBorrowedConnections() throws Exception {
        FakeConnections factory = new FakeConnections();
        SimpleConnectionPool pool = new SimpleConnectionPool(factory::create, 2);
        PooledConnection first = pool.borrow(Duration.ofSeconds(1));
        PooledConnection second = pool.borrow(Duration.ofSeconds(1));
        first.close();

        pool.shutdown();

        assertThat(factory.all()).allMatch(FakeConnection::isClosed);
        assertThatThrownBy(() -> pool.borrow(Duration.ofSeconds(1)))
                .isInstanceOf(IllegalStateException.class);

        second.close();
        assertThat(second.connection()).isNotNull();
        assertThat(factory.all()).allMatch(FakeConnection::isClosed);
    }

    @Test
    void brokenConnectionIsReplaced() throws Exception {
        FakeConnections factory = new FakeConnections();
        SimpleConnectionPool pool = new SimpleConnectionPool(factory::create, 1);
        try {
            FakeConnection broken;
            try (PooledConnection pooled = pool.borrow(Duration.ofSeconds(1))) {
                broken = factory.all().get(0);
                assertThat(pooled.connection()).isSameAs(broken.proxy());
            }
            assertThat(factory.createdCount()).isEqualTo(1);

            broken.setBroken(true);

            try (PooledConnection replacement = pool.borrow(Duration.ofSeconds(1))) {
                assertThat(factory.createdCount()).isEqualTo(2);
                assertThat(replacement.connection()).isNotSameAs(broken.proxy());
                assertThat(replacement.connection()).isSameAs(factory.all().get(1).proxy());
            }
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void closeRollsBackAndReturnsConnectionToPool() throws Exception {
        FakeConnections factory = new FakeConnections();
        SimpleConnectionPool pool = new SimpleConnectionPool(factory::create, 1);
        try {
            PooledConnection pooled = pool.borrow(Duration.ofSeconds(1));
            FakeConnection fake = factory.all().get(0);
            assertThat(fake.rollbackCount()).isZero();

            pooled.close();
            pooled.close();

            assertThat(fake.rollbackCount()).isEqualTo(1);
            assertThat(fake.isClosed()).isFalse();

            try (PooledConnection reused = pool.borrow(Duration.ofSeconds(1))) {
                assertThat(reused.connection()).isSameAs(fake.proxy());
            }
            assertThat(factory.createdCount()).isEqualTo(1);
            assertThat(fake.rollbackCount()).isEqualTo(2);
        } finally {
            pool.shutdown();
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) {
            return false;
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == float.class) {
            return 0f;
        }
        if (type == double.class) {
            return 0d;
        }
        if (type == char.class) {
            return '\0';
        }
        return null;
    }

    private static final class FakeConnections {

        private final AtomicInteger created = new AtomicInteger();
        private final List<FakeConnection> all = new CopyOnWriteArrayList<>();

        Connection create() {
            FakeConnection connection = new FakeConnection(created.incrementAndGet());
            all.add(connection);
            return connection.proxy();
        }

        int createdCount() {
            return created.get();
        }

        List<FakeConnection> all() {
            return all;
        }
    }

    private static final class FakeConnection {

        private final String id;
        private final Connection proxy;
        private final AtomicBoolean broken = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();
        private final AtomicBoolean readOnly = new AtomicBoolean();
        private final AtomicBoolean autoCommit = new AtomicBoolean(true);
        private final AtomicInteger rollbackCount = new AtomicInteger();
        private final List<String> executedSql = new CopyOnWriteArrayList<>();

        FakeConnection(int id) {
            this.id = "fake-" + id;
            InvocationHandler handler = this::handle;
            this.proxy = (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[] {Connection.class},
                    handler);
        }

        private Object handle(Object proxy, Method method, Object[] args) {
            return switch (method.getName()) {
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "toString" -> id + (broken.get() ? "(broken)" : "");
                case "isValid" -> !broken.get() && !closed.get();
                case "isClosed" -> closed.get();
                case "close" -> {
                    closed.set(true);
                    yield null;
                }
                case "setReadOnly" -> {
                    readOnly.set((Boolean) args[0]);
                    yield null;
                }
                case "isReadOnly" -> readOnly.get();
                case "setAutoCommit" -> {
                    autoCommit.set((Boolean) args[0]);
                    yield null;
                }
                case "getAutoCommit" -> autoCommit.get();
                case "rollback" -> {
                    rollbackCount.incrementAndGet();
                    yield null;
                }
                case "createStatement" -> new FakeStatement(executedSql).proxy();
                case "unwrap" -> proxy;
                case "isWrapperFor" -> args != null && args.length == 1
                        && ((Class<?>) args[0]).isInstance(proxy);
                default -> defaultValue(method.getReturnType());
            };
        }

        Connection proxy() {
            return proxy;
        }

        void setBroken(boolean value) {
            broken.set(value);
        }

        boolean isClosed() {
            return closed.get();
        }

        boolean isReadOnly() {
            return readOnly.get();
        }

        boolean isAutoCommit() {
            return autoCommit.get();
        }

        int rollbackCount() {
            return rollbackCount.get();
        }

        List<String> executedSql() {
            return executedSql;
        }
    }

    private static final class FakeStatement {

        private final Statement proxy;
        private final AtomicBoolean closed = new AtomicBoolean();

        FakeStatement(List<String> executedSql) {
            InvocationHandler handler = (statement, method, args) -> switch (method.getName()) {
                case "equals" -> statement == args[0];
                case "hashCode" -> System.identityHashCode(statement);
                case "toString" -> "FakeStatement";
                case "execute" -> {
                    if (args != null && args.length == 1 && args[0] instanceof String sql) {
                        executedSql.add(sql);
                    }
                    yield false;
                }
                case "executeQuery" -> null;
                case "executeUpdate" -> 0;
                case "executeLargeUpdate" -> 0L;
                case "close" -> {
                    closed.set(true);
                    yield null;
                }
                case "isClosed" -> closed.get();
                default -> defaultValue(method.getReturnType());
            };
            this.proxy = (Statement) Proxy.newProxyInstance(
                    Statement.class.getClassLoader(),
                    new Class<?>[] {Statement.class},
                    handler);
        }

        Statement proxy() {
            return proxy;
        }
    }
}
