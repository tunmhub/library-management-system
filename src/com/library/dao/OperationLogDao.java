package com.library.dao;

import com.library.config.DatabaseManager;
import com.library.util.PasswordUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 操作日志加密留痕表 DAO（operation_logs），采用前序 SHA-256 哈希链防止篡改。
 * 通过 JVM 串行锁 + 独立短事务 FOR UPDATE 保证并发写入严格全序、不产生分叉；
 * 并提供 verifyChain() 供管理员实时校验整条审计链是否完整。
 */
public class OperationLogDao {
    private static final Object CHAIN_LOCK = new Object();
    private static final String GENESIS_HASH = "GENESIS";

    private final DatabaseManager db;

    public OperationLogDao(DatabaseManager db) {
        this.db = db;
    }

    public static String computeHash(String prevHash, String operator, String role, String action,
                                     String targetType, String targetId, String detail) {
        String safeTarget = targetId == null ? "" : targetId;
        String safeDetail = detail == null ? "" : detail;
        String payload = prevHash + "|" + operator + "|" + role + "|" + action
                + "|" + targetType + "|" + safeTarget + "|" + safeDetail;
        return PasswordUtil.sha256(payload);
    }

    /**
     * 在独立串行短事务中追加日志并立即提交，确保并发下前序哈希严格连续不分叉。
     */
    public void append(String operator, String role, String action,
                       String targetType, String targetId, String detail) {
        synchronized (CHAIN_LOCK) {
            try {
                db.inTransaction(conn -> {
                    insertWithLock(conn, operator, role, action, targetType, targetId, detail);
                    return null;
                });
            } catch (Exception e) {
                System.err.println("[OperationLogDao] 审计日志写入失败 (" + action + " / " + operator + "): " + e.getMessage());
                throw new IllegalStateException("审计日志写入失败", e);
            }
        }
    }

    /**
     * 在独立串行短事务中写入日志，但若失败仅记录错误栈不中断外层已成功的非关键请求（如登出）。
     */
    public void appendBestEffort(String operator, String role, String action,
                                 String targetType, String targetId, String detail) {
        try {
            append(operator, role, action, targetType, targetId, detail);
        } catch (RuntimeException e) {
            e.printStackTrace(System.err);
        }
    }

    private void insertWithLock(Connection conn, String operator, String role, String action,
                                String targetType, String targetId, String detail) throws SQLException {
        String prevHash = GENESIS_HASH;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT integrity_hash FROM operation_logs ORDER BY id DESC LIMIT 1 FOR UPDATE");
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                prevHash = rs.getString(1);
            }
        }
        String hash = computeHash(prevHash, operator, role, action, targetType, targetId, detail);
        String sql = "INSERT INTO operation_logs (operator, role, action, target_type, target_id, detail, integrity_hash) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, operator);
            ps.setString(2, role);
            ps.setString(3, action);
            ps.setString(4, targetType);
            ps.setString(5, targetId == null ? "" : targetId);
            ps.setString(6, detail == null ? "" : detail);
            ps.setString(7, hash);
            ps.executeUpdate();
        }
    }

    /**
     * 按 id 升序逐条重算哈希链，校验整张审计日志表是否被篡改或断链。
     */
    public Map<String, Object> verifyChain() throws SQLException {
        synchronized (CHAIN_LOCK) {
            String sql = "SELECT id, operator, role, action, target_type, target_id, detail, integrity_hash "
                    + "FROM operation_logs ORDER BY id ASC";
            String prevHash = GENESIS_HASH;
            int total = 0;
            try (Connection conn = db.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    total++;
                    long id = rs.getLong("id");
                    String expected = computeHash(
                            prevHash,
                            rs.getString("operator"),
                            rs.getString("role"),
                            rs.getString("action"),
                            rs.getString("target_type"),
                            rs.getString("target_id"),
                            rs.getString("detail")
                    );
                    String actual = rs.getString("integrity_hash");
                    if (!expected.equalsIgnoreCase(actual)) {
                        Map<String, Object> fail = new LinkedHashMap<>();
                        fail.put("valid", false);
                        fail.put("total", total);
                        fail.put("brokenId", id);
                        fail.put("message", "检测到审计日志在记录 #" + id + " 处哈希不匹配（可能被篡改或断链）");
                        return fail;
                    }
                    prevHash = actual;
                }
            }
            Map<String, Object> ok = new LinkedHashMap<>();
            ok.put("valid", true);
            ok.put("total", total);
            ok.put("brokenId", null);
            ok.put("message", "共校验 " + total + " 条审计日志，哈希链完整无篡改");
            return ok;
        }
    }

    public List<Map<String, Object>> findRecent(int limit) throws SQLException {
        String sql = "SELECT id, operator, role, action, target_type, target_id, detail, integrity_hash, created_at "
                + "FROM operation_logs ORDER BY id DESC LIMIT ?";
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getLong("id"));
                    m.put("operator", rs.getString("operator"));
                    m.put("role", rs.getString("role"));
                    m.put("action", rs.getString("action"));
                    m.put("targetType", rs.getString("target_type"));
                    m.put("targetId", rs.getString("target_id"));
                    m.put("detail", rs.getString("detail"));
                    m.put("integrityHash", rs.getString("integrity_hash"));
                    Timestamp ts = rs.getTimestamp("created_at");
                    m.put("createdAt", ts == null ? null : ts.toLocalDateTime());
                    list.add(m);
                }
            }
        }
        return list;
    }
}
