package com.library.dao;

import com.library.config.DatabaseManager;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 借阅记录表 DAO（borrow_records）。
 */
public class BorrowRecordDao {
    private final DatabaseManager db;

    public BorrowRecordDao(DatabaseManager db) {
        this.db = db;
    }

    public long insertBorrow(Connection conn, String readerCardNo, String bookNo, LocalDate borrowDate,
                             LocalDate dueDate, BigDecimal fineRate, String operator, String remark) throws SQLException {
        String sql = "INSERT INTO borrow_records (reader_card_no, book_no, borrow_date, due_date, renew_count, "
                + "overdue_days, fine_rate, fine_amount, fine_paid, status, operator, remark) "
                + "VALUES (?, ?, ?, ?, 0, 0, ?, 0.00, 1, 'BORROWED', ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, readerCardNo);
            ps.setString(2, bookNo);
            ps.setDate(3, Date.valueOf(borrowDate));
            ps.setDate(4, Date.valueOf(dueDate));
            ps.setBigDecimal(5, fineRate);
            ps.setString(6, operator);
            ps.setString(7, remark == null ? "" : remark);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                return keys.next() ? keys.getLong(1) : 0L;
            }
        }
    }

    public Map<String, Object> findActiveByBookAndReaderForUpdate(Connection conn, String bookNo, String readerCardNo) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT br.*, r.name AS reader_name, b.title AS book_title, b.author AS book_author "
                + "FROM borrow_records br "
                + "JOIN readers r ON br.reader_card_no = r.card_no "
                + "JOIN books b ON br.book_no = b.book_no "
                + "WHERE br.book_no = ? AND br.status IN ('BORROWED', 'OVERDUE')");
        if (readerCardNo != null && !readerCardNo.isBlank()) {
            sql.append(" AND br.reader_card_no = ?");
        }
        sql.append(" ORDER BY br.borrow_date ASC, br.id ASC LIMIT 1 FOR UPDATE");

        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            ps.setString(1, bookNo);
            if (readerCardNo != null && !readerCardNo.isBlank()) {
                ps.setString(2, readerCardNo);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs) : null;
            }
        }
    }

    public int countActiveByBook(Connection conn, String bookNo) throws SQLException {
        String sql = "SELECT COUNT(*) FROM borrow_records WHERE book_no = ? AND status IN ('BORROWED', 'OVERDUE')";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, bookNo);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public int countOverdueByReader(Connection conn, String readerCardNo) throws SQLException {
        String sql = "SELECT COUNT(*) FROM borrow_records WHERE reader_card_no = ? "
                + "AND status IN ('BORROWED', 'OVERDUE') AND due_date < CURDATE()";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, readerCardNo);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public BigDecimal sumUnpaidOverdueByReader(Connection conn, String readerCardNo, BigDecimal fallbackRate) throws SQLException {
        String sql = "SELECT COALESCE(SUM(ROUND(DATEDIFF(CURDATE(), due_date) * COALESCE(fine_rate, ?), 2)), 0.00) "
                + "FROM borrow_records WHERE reader_card_no = ? AND status IN ('BORROWED', 'OVERDUE') AND due_date < CURDATE()";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setBigDecimal(1, fallbackRate);
            ps.setString(2, readerCardNo);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO;
            }
        }
    }

    public Map<String, Object> findById(Connection conn, long id) throws SQLException {
        return findByIdInternal(conn, id, false);
    }

    public Map<String, Object> findByIdForUpdate(Connection conn, long id) throws SQLException {
        return findByIdInternal(conn, id, true);
    }

    private Map<String, Object> findByIdInternal(Connection conn, long id, boolean forUpdate) throws SQLException {
        String sql = "SELECT br.*, r.name AS reader_name, b.title AS book_title, b.author AS book_author "
                + "FROM borrow_records br "
                + "JOIN readers r ON br.reader_card_no = r.card_no "
                + "JOIN books b ON br.book_no = b.book_no WHERE br.id = ?"
                + (forUpdate ? " FOR UPDATE" : "");
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs) : null;
            }
        }
    }

    public int updateReturn(Connection conn, long recordId, LocalDate returnDate,
                            int overdueDays, BigDecimal fineAmount, boolean finePaid, String remark) throws SQLException {
        String sql = "UPDATE borrow_records SET return_date = ?, overdue_days = ?, fine_amount = ?, "
                + "fine_paid = ?, status = 'RETURNED', remark = ? WHERE id = ? AND status IN ('BORROWED', 'OVERDUE')";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(returnDate));
            ps.setInt(2, overdueDays);
            ps.setBigDecimal(3, fineAmount);
            ps.setInt(4, finePaid ? 1 : 0);
            ps.setString(5, remark == null ? "" : remark);
            ps.setLong(6, recordId);
            return ps.executeUpdate();
        }
    }

    public int updateRenew(Connection conn, long recordId, LocalDate newDueDate, int newRenewCount, int extendDays) throws SQLException {
        String sql = "UPDATE borrow_records SET due_date = ?, renew_count = ?, remark = ? "
                + "WHERE id = ? AND status = 'BORROWED'";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(newDueDate));
            ps.setInt(2, newRenewCount);
            ps.setString(3, "已办理续借(+" + extendDays + "天)");
            ps.setLong(4, recordId);
            return ps.executeUpdate();
        }
    }

    public void markReaderFinesPaid(Connection conn, String readerCardNo) throws SQLException {
        // 仅结清已归还记录的历史滞纳金，避免把尚未归还的逾期记录误标为已付
        String sql = "UPDATE borrow_records SET fine_paid = 1 WHERE reader_card_no = ? AND status = 'RETURNED' AND fine_paid = 0";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, readerCardNo);
            ps.executeUpdate();
        }
    }

    public int syncOverdueRecords(BigDecimal fallbackFineRate) throws SQLException {
        // 使用每条借阅记录自身记录的历史 fine_rate，与还书核算费率保持一致
        String sql = "UPDATE borrow_records "
                + "SET status = 'OVERDUE', "
                + "overdue_days = DATEDIFF(CURDATE(), due_date), "
                + "fine_amount = ROUND(DATEDIFF(CURDATE(), due_date) * COALESCE(fine_rate, ?), 2), "
                + "fine_paid = 0 "
                + "WHERE status IN ('BORROWED', 'OVERDUE') AND due_date < CURDATE()";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setBigDecimal(1, fallbackFineRate);
            return ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> query(String readerCardNo, String bookNo, String status,
                                           String dateFrom, String dateTo) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT br.*, r.name AS reader_name, b.title AS book_title, b.author AS book_author "
                + "FROM borrow_records br "
                + "JOIN readers r ON br.reader_card_no = r.card_no "
                + "JOIN books b ON br.book_no = b.book_no WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (readerCardNo != null && !readerCardNo.isBlank()) {
            sql.append(" AND br.reader_card_no = ?");
            params.add(readerCardNo.trim());
        }
        if (bookNo != null && !bookNo.isBlank()) {
            sql.append(" AND br.book_no = ?");
            params.add(bookNo.trim());
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND br.status = ?");
            params.add(status.trim());
        }
        if (dateFrom != null && !dateFrom.isBlank()) {
            sql.append(" AND br.borrow_date >= ?");
            params.add(dateFrom.trim());
        }
        if (dateTo != null && !dateTo.isBlank()) {
            sql.append(" AND br.borrow_date <= ?");
            params.add(dateTo.trim());
        }
        sql.append(" ORDER BY br.id DESC");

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

    public List<Map<String, Object>> findDueSoon(int dueSoonDays, String readerCardNo) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT br.*, r.name AS reader_name, b.title AS book_title, b.author AS book_author, "
                + "DATEDIFF(br.due_date, CURDATE()) AS days_left "
                + "FROM borrow_records br "
                + "JOIN readers r ON br.reader_card_no = r.card_no "
                + "JOIN books b ON br.book_no = b.book_no "
                + "WHERE br.status = 'BORROWED' AND br.due_date >= CURDATE() "
                + "AND DATEDIFF(br.due_date, CURDATE()) <= ?");
        if (readerCardNo != null && !readerCardNo.isBlank()) {
            sql.append(" AND br.reader_card_no = ?");
        }
        sql.append(" ORDER BY br.due_date ASC");

        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            ps.setInt(1, dueSoonDays);
            if (readerCardNo != null && !readerCardNo.isBlank()) {
                ps.setString(2, readerCardNo);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = mapRow(rs);
                    m.put("daysLeft", rs.getInt("days_left"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    public List<Map<String, Object>> findOverdueAlerts(int minOverdueDays, String readerCardNo) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT br.*, r.name AS reader_name, r.phone AS reader_phone, b.title AS book_title, b.author AS book_author, "
                + "DATEDIFF(CURDATE(), br.due_date) AS actual_overdue_days "
                + "FROM borrow_records br "
                + "JOIN readers r ON br.reader_card_no = r.card_no "
                + "JOIN books b ON br.book_no = b.book_no "
                + "WHERE br.status IN ('BORROWED', 'OVERDUE') AND DATEDIFF(CURDATE(), br.due_date) >= ?");
        if (readerCardNo != null && !readerCardNo.isBlank()) {
            sql.append(" AND br.reader_card_no = ?");
        }
        sql.append(" ORDER BY actual_overdue_days DESC");

        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            ps.setInt(1, minOverdueDays);
            if (readerCardNo != null && !readerCardNo.isBlank()) {
                ps.setString(2, readerCardNo);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = mapRow(rs);
                    m.put("readerPhone", rs.getString("reader_phone"));
                    m.put("actualOverdueDays", rs.getInt("actual_overdue_days"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    public List<Map<String, Object>> findHotBooks(int limit) throws SQLException {
        String sql = "SELECT b.book_no, b.title, b.author, b.category, COUNT(br.id) AS borrow_times "
                + "FROM books b LEFT JOIN borrow_records br ON b.book_no = br.book_no "
                + "GROUP BY b.book_no, b.title, b.author, b.category "
                + "ORDER BY borrow_times DESC, b.book_no ASC LIMIT ?";
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("bookNo", rs.getString("book_no"));
                    m.put("title", rs.getString("title"));
                    m.put("author", rs.getString("author"));
                    m.put("category", rs.getString("category"));
                    m.put("borrowTimes", rs.getInt("borrow_times"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    public Map<String, Object> getDashboardCounts() throws SQLException {
        Map<String, Object> stats = new LinkedHashMap<>();
        try (Connection conn = db.getConnection(); Statement stmt = conn.createStatement()) {
            stats.put("totalBooks", queryInt(stmt, "SELECT COALESCE(SUM(total_count), 0) FROM books"));
            stats.put("bookTitles", queryInt(stmt, "SELECT COUNT(*) FROM books"));
            stats.put("availableBooks", queryInt(stmt, "SELECT COALESCE(SUM(available_count), 0) FROM books WHERE status NOT IN ('DAMAGED','LOST')"));
            stats.put("totalReaders", queryInt(stmt, "SELECT COUNT(*) FROM readers"));
            stats.put("activeBorrows", queryInt(stmt, "SELECT COUNT(*) FROM borrow_records WHERE status IN ('BORROWED','OVERDUE')"));
            stats.put("overdueBorrows", queryInt(stmt, "SELECT COUNT(*) FROM borrow_records WHERE status IN ('BORROWED','OVERDUE') AND due_date < CURDATE()"));
            stats.put("damagedOrLost", queryInt(stmt, "SELECT COUNT(*) FROM books WHERE status IN ('DAMAGED','LOST')"));
            stats.put("totalBorrowRecords", queryInt(stmt, "SELECT COUNT(*) FROM borrow_records"));
        }
        return stats;
    }

    private int queryInt(Statement stmt, String sql) throws SQLException {
        try (ResultSet rs = stmt.executeQuery(sql)) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private Map<String, Object> mapRow(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getLong("id"));
        m.put("readerCardNo", rs.getString("reader_card_no"));
        m.put("readerName", rs.getString("reader_name"));
        m.put("bookNo", rs.getString("book_no"));
        m.put("bookTitle", rs.getString("book_title"));
        m.put("bookAuthor", rs.getString("book_author"));
        Date bDate = rs.getDate("borrow_date");
        Date dDate = rs.getDate("due_date");
        Date rDate = rs.getDate("return_date");
        m.put("borrowDate", bDate == null ? null : bDate.toLocalDate());
        m.put("dueDate", dDate == null ? null : dDate.toLocalDate());
        m.put("returnDate", rDate == null ? null : rDate.toLocalDate());
        m.put("renewCount", rs.getInt("renew_count"));
        m.put("overdueDays", rs.getInt("overdue_days"));
        m.put("fineRate", rs.getBigDecimal("fine_rate"));
        m.put("fineAmount", rs.getBigDecimal("fine_amount"));
        m.put("finePaid", rs.getInt("fine_paid") == 1);
        m.put("status", rs.getString("status"));
        m.put("operator", rs.getString("operator"));
        m.put("remark", rs.getString("remark"));
        return m;
    }
}
