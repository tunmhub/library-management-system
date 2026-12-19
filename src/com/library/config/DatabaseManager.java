package com.library.config;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 原生 JDBC 数据库连接池与事务管理器（纯 JDK Semaphore + ArrayBlockingQueue + 动态代理）。
 * - 硬上限 16 条物理连接（匹配默认工作线程数），防止高并发无上限建连；
 * - 借出空闲连接前超过校验间隔时自动执行 isValid(1) 探活，失效自动重建；
 * - 通过 AtomicBoolean 防止重复 close() 导致双重释放许可；
 * - 提供 shutdown() 供停机钩子安全关闭全部物理连接。
 */
public class DatabaseManager {
    public static final int DEFAULT_MAX_POOL_SIZE = 16;
    private static final long ACQUIRE_TIMEOUT_MS = 5000L;
    private static final long VALIDATE_IDLE_MS = 10_000L;

    private static final class PooledEntry {
        final Connection physical;
        volatile long lastReturnedAt;

        PooledEntry(Connection physical) {
            this.physical = physical;
            this.lastReturnedAt = System.currentTimeMillis();
        }
    }

    private final String url;
    private final String user;
    private final String password;
    private final int maxPoolSize;
    private final Semaphore permits;
    private final BlockingQueue<PooledEntry> pool;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    @FunctionalInterface
    public interface SqlWork<T> {
        T apply(Connection conn) throws Exception;
    }

    public DatabaseManager(AppConfig config) {
        this(config.getDbUrl(), config.getDbUser(), config.getDbPassword(),
                Math.max(DEFAULT_MAX_POOL_SIZE, config.getServerThreads()));
    }

    public DatabaseManager(String url, String user, String password) {
        this(url, user, password, DEFAULT_MAX_POOL_SIZE);
    }

    public DatabaseManager(String url, String user, String password, int maxPoolSize) {
        this.url = url;
        this.user = user;
        this.password = password;
        this.maxPoolSize = Math.max(4, maxPoolSize);
        this.permits = new Semaphore(this.maxPoolSize, true);
        this.pool = new ArrayBlockingQueue<>(this.maxPoolSize);
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("未找到 MySQL JDBC 驱动，请检查 lib/mysql-connector-j-*.jar", e);
        }
    }

    public int getMaxPoolSize() {
        return maxPoolSize;
    }

    public int getIdleCount() {
        return pool.size();
    }

    public Connection getConnection() throws SQLException {
        if (closed.get()) {
            throw new SQLException("数据库连接池已关闭");
        }
        boolean acquired;
        try {
            acquired = permits.tryAcquire(ACQUIRE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("等待数据库连接时被中断", e);
        }
        if (!acquired) {
            throw new SQLException("数据库连接池繁忙，等待获取连接超时（上限 " + maxPoolSize + "）");
        }

        try {
            long now = System.currentTimeMillis();
            PooledEntry entry;
            while ((entry = pool.poll()) != null) {
                if (isConnectionHealthy(entry, now)) {
                    return wrapPooled(entry.physical);
                }
                closeQuietly(entry.physical);
            }
            Connection physical = DriverManager.getConnection(url, user, password);
            return wrapPooled(physical);
        } catch (Throwable t) {
            permits.release();
            if (t instanceof SQLException se) throw se;
            throw new SQLException("建立数据库连接失败: " + t.getMessage(), t);
        }
    }

    private boolean isConnectionHealthy(PooledEntry entry, long now) {
        try {
            if (entry.physical.isClosed()) return false;
            if (now - entry.lastReturnedAt >= VALIDATE_IDLE_MS) {
                return entry.physical.isValid(1);
            }
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    private Connection wrapPooled(Connection physical) {
        AtomicBoolean released = new AtomicBoolean(false);
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("close".equals(name)) {
                        if (released.compareAndSet(false, true)) {
                            try {
                                if (!closed.get() && !physical.isClosed()) {
                                    if (!physical.getAutoCommit()) {
                                        try {
                                            physical.rollback();
                                        } catch (SQLException ignored) {
                                        }
                                        physical.setAutoCommit(true);
                                    }
                                    if (!pool.offer(new PooledEntry(physical))) {
                                        closeQuietly(physical);
                                    }
                                } else {
                                    closeQuietly(physical);
                                }
                            } catch (SQLException e) {
                                closeQuietly(physical);
                            } finally {
                                permits.release();
                            }
                        }
                        return null;
                    }
                    if ("isClosed".equals(name)) {
                        return released.get() || physical.isClosed();
                    }
                    if (released.get()) {
                        throw new SQLException("连接已归还/关闭，不能继续使用");
                    }
                    try {
                        return method.invoke(physical, args);
                    } catch (InvocationTargetException ite) {
                        throw ite.getTargetException();
                    }
                }
        );
    }

    public <T> T inTransaction(SqlWork<T> work) throws Exception {
        try (Connection conn = getConnection()) {
            boolean originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                T result = work.apply(conn);
                conn.commit();
                return result;
            } catch (Exception ex) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackEx) {
                    ex.addSuppressed(rollbackEx);
                }
                throw ex;
            } finally {
                try {
                    conn.setAutoCommit(originalAutoCommit);
                } catch (SQLException ignored) {
                }
            }
        }
    }

    public String checkHealth() throws SQLException {
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT VERSION()");
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getString(1) : "unknown";
        }
    }

    public void shutdown() {
        if (closed.compareAndSet(false, true)) {
            PooledEntry entry;
            while ((entry = pool.poll()) != null) {
                closeQuietly(entry.physical);
            }
        }
    }

    private static void closeQuietly(Connection conn) {
        try {
            if (conn != null && !conn.isClosed()) {
                conn.close();
            }
        } catch (SQLException ignored) {
        }
    }
}
