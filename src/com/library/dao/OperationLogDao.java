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
 * 操作日志加密留痕表 DAO（operation_logs），采用前序哈希链（Hash Chain）防止篡改。
 */
public class OperationLogDao {
    private final DatabaseManager db;

    public OperationLogDao(DatabaseManager db) {
        this.db = db;
    }

    public void append(Connection conn, String operator, String role, String action,
                       String targetType, String targetId, String detail) throws SQLException {
        String prevHash = "GENESIS";
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT integrity_hash FROM operation_logs ORDER BY id DESC LIMIT 1");
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                prevHash = rs.getString(1);
            }
        }
        String payload = prevHash + "|" + operator + "|" + role + "|" + action + "|" + targetType + "|" + targetId + "|" + detail;
        String hash = PasswordUtil.sha256(payload);

        String sql = "INSERT INTO operation_logs (operator, role, action, target_type, target_id, detail, integrity_hash) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, operator);
            ps.setString(2, role);
            ps.setString(3, action);
            ps.setString(4, targetType);
            ps.setString(5, targetId == null ? "" : targetId);
            ps.setString(6, detail);
            ps.setString(7, hash);
            ps.executeUpdate();
        }
    }

    public void append(String operator, String role, String action,
                       String targetType, String targetId, String detail) {
        try (Connection conn = db.getConnection()) {
            append(conn, operator, role, action, targetType, targetId, detail);
        } catch (SQLException ignored) {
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
