package com.library.dao;

import com.library.config.DatabaseManager;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 读者信息表 DAO（readers），统一 8 位读者卡号（例如 R2026001）。
 */
public class ReaderDao {
    private final DatabaseManager db;

    public ReaderDao(DatabaseManager db) {
        this.db = db;
    }

    public List<Map<String, Object>> findAll(String keyword, String status) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT card_no, name, phone, id_number, department, register_date, "
                + "total_borrow_count, unpaid_fine, status FROM readers WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND (card_no LIKE ? OR name LIKE ? OR phone LIKE ? OR department LIKE ?)");
            String like = "%" + keyword.trim() + "%";
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND status = ?");
            params.add(status.trim());
        }
        sql.append(" ORDER BY card_no ASC");

        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapRow(rs));
                }
            }
        }
        return list;
    }

    public Map<String, Object> findByCardNo(Connection conn, String cardNo) throws SQLException {
        String sql = "SELECT card_no, name, phone, id_number, department, register_date, "
                + "total_borrow_count, unpaid_fine, status FROM readers WHERE card_no = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, cardNo);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs) : null;
            }
        }
    }

    public Map<String, Object> findByCardNo(String cardNo) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByCardNo(conn, cardNo);
        }
    }

    /**
     * 自动生成 8 位唯一借书卡号（格式 R + 当前4位年份 + 3位序列，例如 R2026007）。
     */
    public String generateNextCardNo(Connection conn) throws SQLException {
        String prefix = "R" + LocalDate.now().getYear();
        String sql = "SELECT MAX(card_no) FROM readers WHERE card_no LIKE ? FOR UPDATE";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, prefix + "%");
            try (ResultSet rs = ps.executeQuery()) {
                int nextSeq = 1;
                if (rs.next() && rs.getString(1) != null) {
                    String maxCard = rs.getString(1);
                    String numPart = maxCard.substring(prefix.length());
                    nextSeq = Integer.parseInt(numPart) + 1;
                }
                return String.format("%s%03d", prefix, nextSeq);
            }
        }
    }

    public void insert(Connection conn, String cardNo, String name, String phone,
                       String idNumber, String department, LocalDate registerDate) throws SQLException {
        String sql = "INSERT INTO readers (card_no, name, phone, id_number, department, register_date, "
                + "total_borrow_count, unpaid_fine, status) VALUES (?, ?, ?, ?, ?, ?, 0, 0.00, 'NORMAL')";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, cardNo);
            ps.setString(2, name);
            ps.setString(3, phone);
            ps.setString(4, idNumber == null || idNumber.isBlank() ? null : idNumber);
            ps.setString(5, department == null ? "" : department);
            ps.setDate(6, Date.valueOf(registerDate));
            ps.executeUpdate();
        }
    }

    public void updateInfo(String cardNo, String name, String phone, String idNumber, String department) throws SQLException {
        String sql = "UPDATE readers SET name = ?, phone = ?, id_number = ?, department = ? WHERE card_no = ?";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, name);
            ps.setString(2, phone);
            ps.setString(3, idNumber == null || idNumber.isBlank() ? null : idNumber);
            ps.setString(4, department == null ? "" : department);
            ps.setString(5, cardNo);
            ps.executeUpdate();
        }
    }

    public void updateStatus(String cardNo, String status) throws SQLException {
        String sql = "UPDATE readers SET status = ? WHERE card_no = ?";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status);
            ps.setString(2, cardNo);
            ps.executeUpdate();
        }
    }

    public void incrementBorrowCount(Connection conn, String cardNo) throws SQLException {
        String sql = "UPDATE readers SET total_borrow_count = total_borrow_count + 1 WHERE card_no = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, cardNo);
            ps.executeUpdate();
        }
    }

    public void addUnpaidFine(Connection conn, String cardNo, BigDecimal delta) throws SQLException {
        String sql = "UPDATE readers SET unpaid_fine = GREATEST(0, unpaid_fine + ?) WHERE card_no = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setBigDecimal(1, delta);
            ps.setString(2, cardNo);
            ps.executeUpdate();
        }
    }

    public void clearUnpaidFine(Connection conn, String cardNo) throws SQLException {
        String sql = "UPDATE readers SET unpaid_fine = 0.00 WHERE card_no = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, cardNo);
            ps.executeUpdate();
        }
    }

    private Map<String, Object> mapRow(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("cardNo", rs.getString("card_no"));
        m.put("name", rs.getString("name"));
        m.put("phone", rs.getString("phone"));
        m.put("idNumber", rs.getString("id_number"));
        m.put("department", rs.getString("department"));
        Date regDate = rs.getDate("register_date");
        m.put("registerDate", regDate == null ? null : regDate.toLocalDate());
        m.put("totalBorrowCount", rs.getInt("total_borrow_count"));
        m.put("unpaidFine", rs.getBigDecimal("unpaid_fine"));
        m.put("status", rs.getString("status"));
        return m;
    }
}
