package com.library.config;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/**
 * 原生 JDBC 数据库连接池与事务管理器（纯 JDK ArrayBlockingQueue + 动态代理复用长连接）。
 * 有效避免 Windows 与 WSL 跨虚拟网卡频繁新建 TCP 握手带来的延迟。
 */
public class DatabaseManager {
    private static final int MAX_POOL_SIZE = 8;

    private final String url;
    private final String user;
    private final String password;
    private final BlockingQueue<Connection> pool = new ArrayBlockingQueue<>(MAX_POOL_SIZE);

    @FunctionalInterface
    public interface SqlWork<T> {
        T apply(Connection conn) throws Exception;
    }

    public DatabaseManager(AppConfig config) {
        this(config.getDbUrl(), config.getDbUser(), config.getDbPassword());
    }

    public DatabaseManager(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("未找到 MySQL JDBC 驱动，请检查 lib/mysql-connector-j-*.jar", e);
        }
    }

    /**
     * 从轻量连接池借出连接；调用方 try-with-resources 执行 close() 时自动归还到池中。
     */
    public Connection getConnection() throws SQLException {
        Connection physical = pool.poll();
        while (physical != null) {
            if (!physical.isClosed()) {
                return wrapPooled(physical);
            }
            physical = pool.poll();
        }
        physical = DriverManager.getConnection(url, user, password);
        return wrapPooled(physical);
    }

    private Connection wrapPooled(Connection physical) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if ("close".equals(method.getName())) {
                        if (!physical.isClosed()) {
                            if (!physical.getAutoCommit()) {
                                try {
                                    physical.rollback();
                                } catch (SQLException ignored) {
                                }
                                physical.setAutoCommit(true);
                            }
                            if (!pool.offer(physical)) {
                                physical.close();
                            }
                        }
                        return null;
                    }
                    try {
                        return method.invoke(physical, args);
                    } catch (java.lang.reflect.InvocationTargetException ite) {
                        throw ite.getTargetException();
                    }
                }
        );
    }

    /**
     * 在数据库事务中执行业务逻辑，出现任何异常自动回滚，确保借还书等核心操作原子性。
     */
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

    /**
     * 检查数据库连通性并返回 MySQL 版本号。
     */
    public String checkHealth() throws SQLException {
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT VERSION()");
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getString(1) : "unknown";
        }
    }
}
