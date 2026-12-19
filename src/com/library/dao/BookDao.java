package com.library.dao;

import com.library.config.DatabaseManager;
import com.library.exception.AppException;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 馆藏图书表 DAO（books），完整支持 6 维度检索（书名、作者、数量、出版社、最后借阅时间、分类）
 * 以及损毁/丢失图书台账管理。
 */
public class BookDao {
    private final DatabaseManager db;

    public BookDao(DatabaseManager db) {
        this.db = db;
    }

    public List<Map<String, Object>> search(String title, String author, String category, String publisher,
                                            Integer minAvailable, Integer maxAvailable,
                                            String borrowedFrom, String borrowedTo,
                                            String status, boolean readerOnlyAvailable) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT book_no, title, author, publisher, publisher_contact, category, isbn, "
                + "shelf_location, total_count, available_count, status, status_remark, "
                + "last_borrowed_at, stock_in_date FROM books WHERE 1=1");
        List<Object> params = new ArrayList<>();

        if (title != null && !title.isBlank()) {
            sql.append(" AND (title LIKE ? OR book_no LIKE ? OR isbn LIKE ?)");
            String like = "%" + title.trim() + "%";
            params.add(like);
            params.add(like);
            params.add(like);
        }
        if (author != null && !author.isBlank()) {
            sql.append(" AND author LIKE ?");
            params.add("%" + author.trim() + "%");
        }
        if (category != null && !category.isBlank()) {
            sql.append(" AND category = ?");
            params.add(category.trim());
        }
        if (publisher != null && !publisher.isBlank()) {
            sql.append(" AND publisher LIKE ?");
            params.add("%" + publisher.trim() + "%");
        }
        if (minAvailable != null) {
            sql.append(" AND available_count >= ?");
            params.add(minAvailable);
        }
        if (maxAvailable != null) {
            sql.append(" AND available_count <= ?");
            params.add(maxAvailable);
        }
        if (borrowedFrom != null && !borrowedFrom.isBlank()) {
            sql.append(" AND last_borrowed_at >= ?");
            params.add(borrowedFrom.trim() + " 00:00:00");
        }
        if (borrowedTo != null && !borrowedTo.isBlank()) {
            sql.append(" AND last_borrowed_at <= ?");
            params.add(borrowedTo.trim() + " 23:59:59");
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND status = ?");
            params.add(status.trim());
        }
        if (readerOnlyAvailable) {
            // 无论是否显式传 status 参数，普通读者一律过滤损毁/丢失图书，防止 URL 参数绕过
            sql.append(" AND status NOT IN ('DAMAGED', 'LOST')");
        }
        sql.append(" ORDER BY book_no ASC");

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

    public Map<String, Object> findByBookNo(Connection conn, String bookNo) throws SQLException {
        String sql = "SELECT book_no, title, author, publisher, publisher_contact, category, isbn, "
                + "shelf_location, total_count, available_count, status, status_remark, "
                + "last_borrowed_at, stock_in_date FROM books WHERE book_no = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, bookNo);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs) : null;
            }
        }
    }

    public Map<String, Object> findByBookNo(String bookNo) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByBookNo(conn, bookNo);
        }
    }

    public String generateNextBookNo(Connection conn) throws SQLException {
        String prefix = "BK" + LocalDate.now().getYear();
        String sql = "SELECT MAX(book_no) FROM books WHERE book_no LIKE ? FOR UPDATE";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, prefix + "%");
            try (ResultSet rs = ps.executeQuery()) {
                int nextSeq = 1;
                if (rs.next() && rs.getString(1) != null) {
                    String maxNo = rs.getString(1);
                    nextSeq = Integer.parseInt(maxNo.substring(prefix.length())) + 1;
                }
                return String.format("%s%04d", prefix, nextSeq);
            }
        }
    }

    public void insert(Connection conn, String bookNo, String title, String author, String publisher,
                       String publisherContact, String category, String isbn, String shelfLocation,
                       int totalCount, LocalDate stockInDate) throws SQLException {
        String sql = "INSERT INTO books (book_no, title, author, publisher, publisher_contact, category, isbn, "
                + "shelf_location, total_count, available_count, status, status_remark, stock_in_date) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'AVAILABLE', '', ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, bookNo);
            ps.setString(2, title);
            ps.setString(3, author);
            ps.setString(4, publisher);
            ps.setString(5, publisherContact == null ? "" : publisherContact);
            ps.setString(6, category);
            ps.setString(7, isbn);
            ps.setString(8, shelfLocation);
            ps.setInt(9, totalCount);
            ps.setInt(10, totalCount);
            ps.setDate(11, Date.valueOf(stockInDate));
            ps.executeUpdate();
        }
    }

    public void updateBook(Connection conn, String bookNo, String title, String author, String publisher, String publisherContact,
                           String category, String isbn, String shelfLocation, int totalCount, int availableCount) throws SQLException {
        String sql = "UPDATE books SET title=?, author=?, publisher=?, publisher_contact=?, category=?, "
                + "isbn=?, shelf_location=?, total_count=?, available_count=?, "
                + "status = CASE WHEN status IN ('DAMAGED','LOST') THEN status WHEN ? <= 0 THEN 'BORROWED' ELSE 'AVAILABLE' END "
                + "WHERE book_no=?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, title);
            ps.setString(2, author);
            ps.setString(3, publisher);
            ps.setString(4, publisherContact == null ? "" : publisherContact);
            ps.setString(5, category);
            ps.setString(6, isbn);
            ps.setString(7, shelfLocation);
            ps.setInt(8, totalCount);
            ps.setInt(9, availableCount);
            ps.setInt(10, availableCount);
            ps.setString(11, bookNo);
            ps.executeUpdate();
        }
    }

    public void updateStatus(Connection conn, String bookNo, String status, String remark, Integer availableOverride) throws SQLException {
        String sql = availableOverride != null
                ? "UPDATE books SET status = ?, status_remark = ?, available_count = ? WHERE book_no = ?"
                : "UPDATE books SET status = ?, status_remark = ? WHERE book_no = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status);
            ps.setString(2, remark == null ? "" : remark);
            if (availableOverride != null) {
                ps.setInt(3, availableOverride);
                ps.setString(4, bookNo);
            } else {
                ps.setString(3, bookNo);
            }
            ps.executeUpdate();
        }
    }

    public void decrementOnBorrow(Connection conn, String bookNo) throws SQLException {
        String sql = "UPDATE books SET available_count = available_count - 1, "
                + "status = CASE WHEN available_count - 1 <= 0 THEN 'BORROWED' ELSE 'AVAILABLE' END, "
                + "last_borrowed_at = NOW() WHERE book_no = ? AND available_count > 0";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, bookNo);
            int affected = ps.executeUpdate();
            if (affected == 0) {
                throw AppException.conflict("该图书当前可借库存为 0，暂不可借");
            }
        }
    }

    public void incrementOnReturn(Connection conn, String bookNo) throws SQLException {
        String sql = "UPDATE books SET available_count = LEAST(total_count, available_count + 1), "
                + "status = CASE WHEN status IN ('DAMAGED', 'LOST') THEN status ELSE 'AVAILABLE' END "
                + "WHERE book_no = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, bookNo);
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> findLowStock(int threshold) throws SQLException {
        String sql = "SELECT book_no, title, author, category, shelf_location, total_count, available_count, status "
                + "FROM books WHERE status NOT IN ('DAMAGED', 'LOST') AND available_count < ? ORDER BY available_count ASC, book_no ASC";
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, threshold);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("bookNo", rs.getString("book_no"));
                    m.put("title", rs.getString("title"));
                    m.put("author", rs.getString("author"));
                    m.put("category", rs.getString("category"));
                    m.put("shelfLocation", rs.getString("shelf_location"));
                    m.put("totalCount", rs.getInt("total_count"));
                    m.put("availableCount", rs.getInt("available_count"));
                    m.put("status", rs.getString("status"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    private Map<String, Object> mapRow(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bookNo", rs.getString("book_no"));
        m.put("title", rs.getString("title"));
        m.put("author", rs.getString("author"));
        m.put("publisher", rs.getString("publisher"));
        m.put("publisherContact", rs.getString("publisher_contact"));
        m.put("category", rs.getString("category"));
        m.put("isbn", rs.getString("isbn"));
        m.put("shelfLocation", rs.getString("shelf_location"));
        m.put("totalCount", rs.getInt("total_count"));
        m.put("availableCount", rs.getInt("available_count"));
        m.put("status", rs.getString("status"));
        m.put("statusRemark", rs.getString("status_remark"));
        Timestamp lastBorrow = rs.getTimestamp("last_borrowed_at");
        m.put("lastBorrowedAt", lastBorrow == null ? null : lastBorrow.toLocalDateTime());
        Date stockDate = rs.getDate("stock_in_date");
        m.put("stockInDate", stockDate == null ? null : stockDate.toLocalDate());
        return m;
    }
}
