package com.library.dao;

import com.library.config.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 系统账号与权限表 DAO（users）。
 */
public class UserDao {
    private final DatabaseManager db;

    public UserDao(DatabaseManager db) {
        this.db = db;
    }

    public Map<String, Object> findByUsername(String username) throws SQLException {
        String sql = "SELECT id, username, password_hash, salt, role, permissions, reader_card_no, display_name, "
                + "status, failed_attempts, locked_until, created_at FROM users WHERE username = ?";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs, true) : null;
            }
        }
    }

    public List<Map<String, Object>> findAll() throws SQLException {
        String sql = "SELECT id, username, role, permissions, reader_card_no, display_name, "
                + "status, failed_attempts, locked_until, created_at FROM users ORDER BY id ASC";
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapRow(rs, false));
            }
        }
        return list;
    }

    public void updateLoginFailure(String username, int failedAttempts, LocalDateTime lockedUntil) throws SQLException {
        String sql = "UPDATE users SET failed_attempts = ?, locked_until = ?, status = ? WHERE username = ?";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, failedAttempts);
            if (lockedUntil != null) {
                ps.setTimestamp(2, Timestamp.valueOf(lockedUntil));
                ps.setString(3, "LOCKED");
            } else {
                ps.setNull(2, java.sql.Types.TIMESTAMP);
                ps.setString(3, "ACTIVE");
            }
            ps.setString(4, username);
            ps.executeUpdate();
        }
    }

    public void resetLoginFailure(String username) throws SQLException {
        String sql = "UPDATE users SET failed_attempts = 0, locked_until = NULL, status = 'ACTIVE' WHERE username = ?";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            ps.executeUpdate();
        }
    }

    public void updatePassword(String username, String salt, String passwordHash) throws SQLException {
        String sql = "UPDATE users SET salt = ?, password_hash = ?, failed_attempts = 0, locked_until = NULL WHERE username = ?";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, salt);
            ps.setString(2, passwordHash);
            ps.setString(3, username);
            ps.executeUpdate();
        }
    }

    public void updateRoleAndPermissions(String username, String role, String permissions, String status) throws SQLException {
        String sql = "UPDATE users SET role = ?, permissions = ?, status = ?, failed_attempts = 0, locked_until = NULL WHERE username = ?";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, role);
            ps.setString(2, permissions);
            ps.setString(3, status);
            ps.setString(4, username);
            ps.executeUpdate();
        }
    }

    public void insertUser(Connection conn, String username, String passwordHash, String salt,
                           String role, String permissions, String readerCardNo, String displayName) throws SQLException {
        String sql = "INSERT INTO users (username, password_hash, salt, role, permissions, reader_card_no, display_name, status) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, 'ACTIVE')";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            ps.setString(2, passwordHash);
            ps.setString(3, salt);
            ps.setString(4, role);
            ps.setString(5, permissions);
            ps.setString(6, readerCardNo);
            ps.setString(7, displayName);
            ps.executeUpdate();
        }
    }

    private Map<String, Object> mapRow(ResultSet rs, boolean includeSecret) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getLong("id"));
        m.put("username", rs.getString("username"));
        if (includeSecret) {
            m.put("passwordHash", rs.getString("password_hash"));
            m.put("salt", rs.getString("salt"));
        }
        m.put("role", rs.getString("role"));
        m.put("permissions", rs.getString("permissions"));
        m.put("readerCardNo", rs.getString("reader_card_no"));
        m.put("displayName", rs.getString("display_name"));
        m.put("status", rs.getString("status"));
        m.put("failedAttempts", rs.getInt("failed_attempts"));
        Timestamp locked = rs.getTimestamp("locked_until");
        m.put("lockedUntil", locked == null ? null : locked.toLocalDateTime());
        Timestamp created = rs.getTimestamp("created_at");
        m.put("createdAt", created == null ? null : created.toLocalDateTime());
        return m;
    }
}
