package com.library.dao;

import com.library.config.DatabaseManager;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 报警点与业务规则配置表 DAO（system_settings）。
 */
public class SettingsDao {
    private final DatabaseManager db;

    public SettingsDao(DatabaseManager db) {
        this.db = db;
    }

    public Map<String, String> findAll() throws SQLException {
        String sql = "SELECT setting_key, setting_value FROM system_settings ORDER BY setting_key";
        Map<String, String> map = new LinkedHashMap<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                map.put(rs.getString(1), rs.getString(2));
            }
        }
        return map;
    }

    public void upsert(String key, String value, String description) throws SQLException {
        String sql = "INSERT INTO system_settings (setting_key, setting_value, description) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE setting_value = VALUES(setting_value)";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, key);
            ps.setString(2, value);
            ps.setString(3, description);
            ps.executeUpdate();
        }
    }

    public int getInt(String key, int defaultValue) throws SQLException {
        Map<String, String> all = findAll();
        String v = all.get(key);
        if (v == null || v.isBlank()) return defaultValue;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public BigDecimal getDecimal(String key, BigDecimal defaultValue) throws SQLException {
        Map<String, String> all = findAll();
        String v = all.get(key);
        if (v == null || v.isBlank()) return defaultValue;
        try {
            return new BigDecimal(v.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}
