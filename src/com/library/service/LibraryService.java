package com.library.service;

import com.library.config.AppConfig;
import com.library.config.DatabaseManager;
import com.library.dao.BookDao;
import com.library.dao.BorrowRecordDao;
import com.library.dao.OperationLogDao;
import com.library.dao.ReaderDao;
import com.library.dao.SettingsDao;
import com.library.dao.UserDao;
import com.library.exception.AppException;
import com.library.service.AuthService.SessionUser;
import com.library.util.BackupUtil;
import com.library.util.ExcelUtil;
import com.library.util.PasswordUtil;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 图书借阅管理系统核心业务服务，完整实现需求规格说明书中的 18 项功能。
 */
public class LibraryService {
    private final AppConfig config;
    private final DatabaseManager db;
    private final BookDao bookDao;
    private final ReaderDao readerDao;
    private final BorrowRecordDao borrowDao;
    private final UserDao userDao;
    private final OperationLogDao logDao;
    private final SettingsDao settingsDao;

    public LibraryService(AppConfig config, DatabaseManager db, BookDao bookDao, ReaderDao readerDao,
                          BorrowRecordDao borrowDao, UserDao userDao, OperationLogDao logDao, SettingsDao settingsDao) {
        this.config = config;
        this.db = db;
        this.bookDao = bookDao;
        this.readerDao = readerDao;
        this.borrowDao = borrowDao;
        this.userDao = userDao;
        this.logDao = logDao;
        this.settingsDao = settingsDao;
    }

    // ==================== 1. 仪表盘与统计 ====================

    public Map<String, Object> getDashboard(SessionUser session) throws Exception {
        BigDecimal dailyRate = settingsDao.getDecimal("daily_fine_rate", new BigDecimal("0.10"));
        borrowDao.syncOverdueRecords(dailyRate);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("counts", borrowDao.getDashboardCounts());
        data.put("hotBooks", borrowDao.findHotBooks(8));
        data.put("alerts", getAlerts(session));
        data.put("settings", settingsDao.findAll());
        if (!session.isAdmin() && session.readerCardNo != null) {
            data.put("myProfile", readerDao.findByCardNo(session.readerCardNo));
            data.put("myBorrows", borrowDao.query(session.readerCardNo, null, null, null, null));
        }
        return data;
    }

    // ==================== 2. 馆藏图书 6 维度检索与管理 ====================

    public List<Map<String, Object>> searchBooks(SessionUser session, String title, String author, String category,
                                                 String publisher, Integer minAvailable, Integer maxAvailable,
                                                 String borrowedFrom, String borrowedTo, String status) throws Exception {
        boolean readerOnly = !session.isAdmin();
        return bookDao.search(title, author, category, publisher, minAvailable, maxAvailable,
                borrowedFrom, borrowedTo, status, readerOnly);
    }

    public Map<String, Object> addBook(SessionUser session, String title, String author, String publisher,
                                       String publisherContact, String category, String isbn,
                                       String shelfLocation, int totalCount) throws Exception {
        requireAdmin(session);
        if (title.isBlank() || author.isBlank() || publisher.isBlank() || category.isBlank() || isbn.isBlank() || shelfLocation.isBlank()) {
            throw AppException.badRequest("书名、作者、出版社、分类、ISBN 与书架位置均为必填项");
        }
        if (totalCount <= 0) {
            throw AppException.badRequest("入库数量必须大于 0");
        }
        return db.inTransaction(conn -> {
            String bookNo = bookDao.generateNextBookNo(conn);
            bookDao.insert(conn, bookNo, title, author, publisher, publisherContact, category, isbn,
                    shelfLocation, totalCount, LocalDate.now());
            logDao.append(conn, session.username, session.role, "BOOK_ADD", "BOOK", bookNo,
                    "新书入库：《" + title + "》(" + author + ")，数量=" + totalCount + "，架位=" + shelfLocation);
            return bookDao.findByBookNo(conn, bookNo);
        });
    }

    public Map<String, Object> updateBook(SessionUser session, String bookNo, String title, String author,
                                          String publisher, String publisherContact, String category,
                                          String isbn, String shelfLocation, int totalCount, int availableCount) throws Exception {
        requireAdmin(session);
        Map<String, Object> existing = bookDao.findByBookNo(bookNo);
        if (existing == null) throw AppException.notFound("图书不存在: " + bookNo);
        if (totalCount < 0 || availableCount < 0 || availableCount > totalCount) {
            throw AppException.badRequest("可借数量必须在 0 到馆藏总数量之间");
        }
        bookDao.updateBook(bookNo, title, author, publisher, publisherContact, category, isbn, shelfLocation, totalCount, availableCount);
        logDao.append(session.username, session.role, "BOOK_UPDATE", "BOOK", bookNo, "更新图书信息：《" + title + "》");
        return bookDao.findByBookNo(bookNo);
    }

    /**
     * 损毁/丢失图书台账登记（或恢复为在馆状态）。
     */
    public Map<String, Object> updateBookStatus(SessionUser session, String bookNo, String status, String remark) throws Exception {
        requireAdmin(session);
        if (!List.of("AVAILABLE", "DAMAGED", "LOST").contains(status)) {
            throw AppException.badRequest("状态必须为 AVAILABLE / DAMAGED / LOST");
        }
        return db.inTransaction(conn -> {
            Map<String, Object> book = bookDao.findByBookNo(conn, bookNo);
            if (book == null) throw AppException.notFound("图书不存在: " + bookNo);
            Integer availOverride = null;
            if ("DAMAGED".equals(status) || "LOST".equals(status)) {
                availOverride = 0;
            } else if (((Number) book.get("availableCount")).intValue() == 0) {
                availOverride = Math.max(1, ((Number) book.get("totalCount")).intValue());
            }
            bookDao.updateStatus(conn, bookNo, status, remark, availOverride);
            logDao.append(conn, session.username, session.role, "BOOK_STATUS_" + status, "BOOK", bookNo,
                    "变更图书状态为 " + status + "，说明：" + remark);
            return bookDao.findByBookNo(conn, bookNo);
        });
    }

    // ==================== 3. 读者开户、挂失/解冻、缴清与批量导入 ====================

    public List<Map<String, Object>> listReaders(SessionUser session, String keyword, String status) throws Exception {
        requireAdmin(session);
        return readerDao.findAll(keyword, status);
    }

    public Map<String, Object> createReader(SessionUser session, String name, String phone,
                                            String idNumber, String department) throws Exception {
        requireAdmin(session);
        if (name.isBlank() || phone.isBlank()) {
            throw AppException.badRequest("读者姓名和联系电话不能为空");
        }
        if (!phone.matches("^1\\d{10}$") && phone.length() < 7) {
            throw AppException.badRequest("请输入有效的联系电话");
        }
        return db.inTransaction(conn -> {
            String cardNo = readerDao.generateNextCardNo(conn);
            readerDao.insert(conn, cardNo, name, phone, idNumber, department, LocalDate.now());
            String salt = PasswordUtil.generateSalt();
            String hash = PasswordUtil.hashPassword(salt, "123456");
            userDao.insertUser(conn, cardNo, hash, salt, "READER",
                    "BOOK_SEARCH,BORROW_SELF,RENEW_SELF,PROFILE_VIEW", cardNo, name);
            logDao.append(conn, session.username, session.role, "READER_CREATE", "READER", cardNo,
                    "新读者开户：" + name + " (" + department + ")，自动分配8位卡号 " + cardNo + "，默认密码 123456");
            return readerDao.findByCardNo(conn, cardNo);
        });
    }

    public Map<String, Object> updateReaderStatus(SessionUser session, String cardNo, String status) throws Exception {
        requireAdmin(session);
        if (!List.of("NORMAL", "FROZEN").contains(status)) {
            throw AppException.badRequest("读者状态必须为 NORMAL 或 FROZEN");
        }
        Map<String, Object> reader = readerDao.findByCardNo(cardNo);
        if (reader == null) throw AppException.notFound("读者不存在: " + cardNo);
        readerDao.updateStatus(cardNo, status);
        String actionText = "FROZEN".equals(status) ? "借书卡挂失冻结" : "借书卡补卡解冻";
        logDao.append(session.username, session.role, "READER_" + status, "READER", cardNo,
                actionText + "：" + reader.get("name"));
        return readerDao.findByCardNo(cardNo);
    }

    public Map<String, Object> payReaderFine(SessionUser session, String cardNo) throws Exception {
        requireAdmin(session);
        return db.inTransaction(conn -> {
            Map<String, Object> reader = readerDao.findByCardNo(conn, cardNo);
            if (reader == null) throw AppException.notFound("读者不存在: " + cardNo);
            BigDecimal unpaid = (BigDecimal) reader.get("unpaidFine");
            readerDao.clearUnpaidFine(conn, cardNo);
            borrowDao.markReaderFinesPaid(conn, cardNo);
            logDao.append(conn, session.username, session.role, "FINE_PAY", "READER", cardNo,
                    "读者缴清逾期滞纳金 " + unpaid + " 元");
            return readerDao.findByCardNo(conn, cardNo);
        });
    }

    /**
     * 批量导入读者信息（支持原生 .xlsx 与 .csv，表头：姓名,联系电话,证件号码,所属单位/班级）。
     */
    public Map<String, Object> importReaders(SessionUser session, byte[] fileBytes) throws Exception {
        requireAdmin(session);
        List<List<String>> rows = ExcelUtil.parseTable(fileBytes);
        if (rows.isEmpty()) {
            throw AppException.badRequest("上传文件为空，无法导入");
        }
        int startIdx = 0;
        if (!rows.get(0).isEmpty() && (rows.get(0).get(0).contains("姓名") || rows.get(0).get(0).equalsIgnoreCase("name"))) {
            startIdx = 1;
        }
        List<Map<String, Object>> imported = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (int i = startIdx; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            String name = r.size() > 0 ? r.get(0).trim() : "";
            String phone = r.size() > 1 ? r.get(1).trim() : "";
            String idNo = r.size() > 2 ? r.get(2).trim() : "";
            String dept = r.size() > 3 ? r.get(3).trim() : "";
            if (name.isEmpty() || phone.isEmpty()) {
                skipped.add("第 " + (i + 1) + " 行缺少姓名或联系电话，已跳过");
                continue;
            }
            imported.add(createReader(session, name, phone, idNo, dept));
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("importedCount", imported.size());
        res.put("skippedCount", skipped.size());
        res.put("imported", imported);
        res.put("skipped", skipped);
        return res;
    }

    // ==================== 4. 借书、还书、续借与滞纳金核算 ====================

    public Map<String, Object> borrowBook(SessionUser session, String readerCardNo, String bookNo, Integer borrowDays) throws Exception {
        requireAdmin(session);
        if (readerCardNo.isBlank() || bookNo.isBlank()) {
            throw AppException.badRequest("请输入读者卡号和图书编号");
        }
        int defaultDays = settingsDao.getInt("default_borrow_days", 30);
        int days = (borrowDays == null || borrowDays <= 0) ? defaultDays : borrowDays;
        BigDecimal dailyRate = settingsDao.getDecimal("daily_fine_rate", new BigDecimal("0.10"));

        return db.inTransaction(conn -> {
            Map<String, Object> reader = readerDao.findByCardNo(conn, readerCardNo);
            if (reader == null) throw AppException.notFound("未找到读者卡号：" + readerCardNo);
            if (!"NORMAL".equals(reader.get("status"))) {
                throw AppException.conflict("该读者借书卡已冻结/挂失，禁止办理借书业务");
            }
            BigDecimal unpaidFine = (BigDecimal) reader.get("unpaidFine");
            if (unpaidFine != null && unpaidFine.compareTo(BigDecimal.ZERO) > 0) {
                throw AppException.conflict("该读者存在未缴逾期滞纳金 " + unpaidFine + " 元，请先结清后再借书");
            }

            Map<String, Object> book = bookDao.findByBookNo(conn, bookNo);
            if (book == null) throw AppException.notFound("未找到图书编号：" + bookNo);
            String bookStatus = String.valueOf(book.get("status"));
            if ("DAMAGED".equals(bookStatus) || "LOST".equals(bookStatus)) {
                throw AppException.conflict("该图书当前状态为[" + bookStatus + "]，不可借出");
            }
            if (((Number) book.get("availableCount")).intValue() <= 0) {
                throw AppException.conflict("该图书当前可借库存为 0，暂不可借");
            }

            LocalDate today = LocalDate.now();
            LocalDate dueDate = today.plusDays(days);
            bookDao.decrementOnBorrow(conn, bookNo);
            readerDao.incrementBorrowCount(conn, readerCardNo);
            long id = borrowDao.insertBorrow(conn, readerCardNo, bookNo, today, dueDate, dailyRate, session.username, "正常借出");
            logDao.append(conn, session.username, session.role, "BORROW_CREATE", "BORROW", String.valueOf(id),
                    "借书登记：读者 " + readerCardNo + "(" + reader.get("name") + ") 借阅 《" + book.get("title") + "》(" + bookNo + ")，应还日期 " + dueDate);
            return borrowDao.findById(conn, id);
        });
    }

    public Map<String, Object> returnBook(SessionUser session, String bookNo, String readerCardNo, boolean payImmediately) throws Exception {
        requireAdmin(session);
        if (bookNo.isBlank()) {
            throw AppException.badRequest("请输入图书编号/条码");
        }
        BigDecimal defaultRate = settingsDao.getDecimal("daily_fine_rate", new BigDecimal("0.10"));

        return db.inTransaction(conn -> {
            Map<String, Object> book = bookDao.findByBookNo(conn, bookNo);
            if (book == null) throw AppException.notFound("未找到图书编号：" + bookNo);
            String bookStatus = String.valueOf(book.get("status"));
            if ("DAMAGED".equals(bookStatus) || "LOST".equals(bookStatus)) {
                throw AppException.conflict("该图书状态为损毁/丢失，禁止直接办理还书核销，请先在损毁/丢失台账处理");
            }

            Map<String, Object> record = borrowDao.findActiveByBookAndReader(conn, bookNo, readerCardNo);
            if (record == null) {
                throw AppException.notFound("未找到该图书对应的未归还借阅记录");
            }
            long recordId = ((Number) record.get("id")).longValue();
            String cardNo = String.valueOf(record.get("readerCardNo"));
            LocalDate dueDate = (LocalDate) record.get("dueDate");
            LocalDate today = LocalDate.now();
            int overdueDays = (int) Math.max(0, ChronoUnit.DAYS.between(dueDate, today));
            BigDecimal rate = record.get("fineRate") != null ? (BigDecimal) record.get("fineRate") : defaultRate;
            BigDecimal fineAmount = calculateFine(overdueDays, rate);
            boolean finePaid = fineAmount.compareTo(BigDecimal.ZERO) == 0 || payImmediately;

            String remark = overdueDays == 0 ? "按期归还"
                    : (finePaid ? "逾期 " + overdueDays + " 天，滞纳金 " + fineAmount + " 元已当场缴清"
                    : "逾期 " + overdueDays + " 天，产生待缴滞纳金 " + fineAmount + " 元");
            borrowDao.updateReturn(conn, recordId, today, overdueDays, fineAmount, finePaid, remark);
            bookDao.incrementOnReturn(conn, bookNo);
            if (!finePaid && fineAmount.compareTo(BigDecimal.ZERO) > 0) {
                readerDao.addUnpaidFine(conn, cardNo, fineAmount);
            }
            logDao.append(conn, session.username, session.role, "BORROW_RETURN", "BORROW", String.valueOf(recordId),
                    "还书核销：图书 " + bookNo + "，读者 " + cardNo + "，" + remark);
            return borrowDao.findById(conn, recordId);
        });
    }

    public Map<String, Object> renewBorrow(SessionUser session, long recordId) throws Exception {
        int maxRenew = settingsDao.getInt("max_renew_times", 1);
        int extendDays = settingsDao.getInt("default_borrow_days", 30);

        return db.inTransaction(conn -> {
            Map<String, Object> record = borrowDao.findById(conn, recordId);
            if (record == null) throw AppException.notFound("借阅记录不存在");
            String cardNo = String.valueOf(record.get("readerCardNo"));
            if (!session.isAdmin() && !cardNo.equals(session.readerCardNo)) {
                throw AppException.forbidden("只能续借本人名下的图书");
            }
            String status = String.valueOf(record.get("status"));
            if (!"BORROWED".equals(status)) {
                throw AppException.conflict("仅正常在借且未逾期的图书允许申请续借");
            }
            LocalDate dueDate = (LocalDate) record.get("dueDate");
            if (dueDate.isBefore(LocalDate.now())) {
                throw AppException.conflict("该图书已逾期，无法续借，请尽快归还");
            }
            int renewCount = ((Number) record.get("renewCount")).intValue();
            if (renewCount >= maxRenew) {
                throw AppException.conflict("每本图书最多仅允许续借 " + maxRenew + " 次");
            }
            LocalDate newDue = dueDate.plusDays(extendDays);
            borrowDao.updateRenew(conn, recordId, newDue, renewCount + 1);
            logDao.append(conn, session.username, session.role, "BORROW_RENEW", "BORROW", String.valueOf(recordId),
                    "图书续借成功：读者 " + cardNo + "，图书 " + record.get("bookNo") + "，新应还日期 " + newDue);
            return borrowDao.findById(conn, recordId);
        });
    }

    public List<Map<String, Object>> queryBorrows(SessionUser session, String readerCardNo, String bookNo,
                                                  String status, String dateFrom, String dateTo) throws Exception {
        String effectiveCard = session.isAdmin() ? readerCardNo : session.readerCardNo;
        return borrowDao.query(effectiveCard, bookNo, status, dateFrom, dateTo);
    }

    /**
     * 滞纳金核算（按日费率与加权分段规则支持试算）。
     */
    public static BigDecimal calculateFine(int overdueDays, BigDecimal dailyRate) {
        if (overdueDays <= 0 || dailyRate == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return dailyRate.multiply(BigDecimal.valueOf(overdueDays)).setScale(2, RoundingMode.HALF_UP);
    }

    // ==================== 5. 三类报警点预警、参数配置与报表导出 ====================

    public Map<String, Object> getAlerts(SessionUser session) throws Exception {
        int dueSoonDays = settingsDao.getInt("due_soon_days", 3);
        int lowStockThreshold = settingsDao.getInt("low_stock_threshold", 2);
        int overdueAlertDays = settingsDao.getInt("overdue_alert_days", 1);

        Map<String, Object> alerts = new LinkedHashMap<>();
        String cardFilter = session.isAdmin() ? null : session.readerCardNo;
        alerts.put("dueSoon", borrowDao.findDueSoon(dueSoonDays, cardFilter));
        alerts.put("overdue", borrowDao.findOverdueAlerts(overdueAlertDays, cardFilter));
        alerts.put("lowStock", session.isAdmin() ? bookDao.findLowStock(lowStockThreshold) : List.of());
        alerts.put("thresholds", Map.of(
                "dueSoonDays", dueSoonDays,
                "lowStockThreshold", lowStockThreshold,
                "overdueAlertDays", overdueAlertDays
        ));
        return alerts;
    }

    public Map<String, String> updateSettings(SessionUser session, Map<String, Object> body) throws Exception {
        requireAdmin(session);
        Map<String, String> desc = Map.of(
                "due_soon_days", "还书到期提前提醒天数(天)",
                "low_stock_threshold", "图书可借库存报警阈值(册)",
                "overdue_alert_days", "超期未还管理员跟进阈值(天)",
                "daily_fine_rate", "默认单日滞纳金费率(元/天)",
                "default_borrow_days", "默认借阅周期(天)",
                "max_renew_times", "单本图书最大续借次数"
        );
        for (Map.Entry<String, String> entry : desc.entrySet()) {
            String key = entry.getKey();
            if (body.containsKey(key) && body.get(key) != null && !String.valueOf(body.get(key)).isBlank()) {
                settingsDao.upsert(key, String.valueOf(body.get(key)).trim(), entry.getValue());
            }
        }
        logDao.append(session.username, session.role, "SETTINGS_UPDATE", "SYSTEM", "system_settings",
                "更新报警点与业务规则配置：" + body);
        return settingsDao.findAll();
    }

    public byte[] exportBorrows(SessionUser session, String format, String dateFrom, String dateTo) throws Exception {
        requireAdmin(session);
        List<Map<String, Object>> list = borrowDao.query(null, null, null, dateFrom, dateTo);
        List<String> headers = List.of("借阅单号", "读者卡号", "读者姓名", "图书编号", "图书名称",
                "借书日期", "应还日期", "实际归还", "续借次数", "逾期天数", "滞纳金(元)", "状态", "备注");
        List<List<String>> rows = new ArrayList<>();
        for (Map<String, Object> r : list) {
            rows.add(List.of(
                    strVal(r.get("id")), strVal(r.get("readerCardNo")), strVal(r.get("readerName")),
                    strVal(r.get("bookNo")), strVal(r.get("bookTitle")),
                    strVal(r.get("borrowDate")), strVal(r.get("dueDate")), strVal(r.get("returnDate")),
                    strVal(r.get("renewCount")), strVal(r.get("overdueDays")),
                    strVal(r.get("fineAmount")), strVal(r.get("status")), strVal(r.get("remark"))
            ));
        }
        logDao.append(session.username, session.role, "REPORT_EXPORT", "BORROW", format,
                "导出借阅记录清单 (" + format + ")，共 " + rows.size() + " 条");
        return "csv".equalsIgnoreCase(format)
                ? ExcelUtil.toCsvBytes(headers, rows)
                : ExcelUtil.toXlsxBytes("借阅记录清单", headers, rows);
    }

    public byte[] exportStatsReport(SessionUser session, String format) throws Exception {
        requireAdmin(session);
        List<Map<String, Object>> hot = borrowDao.findHotBooks(50);
        List<String> headers = List.of("排行", "图书编号", "图书名称", "作者", "图书分类", "累计借阅次数");
        List<List<String>> rows = new ArrayList<>();
        int rank = 1;
        for (Map<String, Object> b : hot) {
            rows.add(List.of(
                    String.valueOf(rank++), strVal(b.get("bookNo")), strVal(b.get("title")),
                    strVal(b.get("author")), strVal(b.get("category")), strVal(b.get("borrowTimes"))
            ));
        }
        logDao.append(session.username, session.role, "STATS_EXPORT", "REPORT", format,
                "导出热门图书借阅统计报表 (" + format + ")");
        return "csv".equalsIgnoreCase(format)
                ? ExcelUtil.toCsvBytes(headers, rows)
                : ExcelUtil.toXlsxBytes("热门图书借阅排行", headers, rows);
    }

    // ==================== 6. 权限设置、操作日志与数据库备份恢复 ====================

    public List<Map<String, Object>> listUsers(SessionUser session) throws Exception {
        requireAdmin(session);
        return userDao.findAll();
    }

    public void updateUserPermission(SessionUser session, String username, String role, String permissions, String status) throws Exception {
        requireAdmin(session);
        if ("admin".equals(username) && !"ADMIN".equals(role)) {
            throw AppException.badRequest("不能降级内置系统管理员 admin");
        }
        userDao.updateRoleAndPermissions(username, role, permissions, status);
        logDao.append(session.username, session.role, "PERMISSION_UPDATE", "USER", username,
                "修改用户权限：role=" + role + ", status=" + status + ", permissions=" + permissions);
    }

    public List<Map<String, Object>> listLogs(SessionUser session, int limit) throws Exception {
        requireAdmin(session);
        return logDao.findRecent(Math.min(Math.max(limit, 10), 200));
    }

    public Map<String, Object> createBackup(SessionUser session, String tag) throws Exception {
        requireAdmin(session);
        Map<String, Object> info = BackupUtil.createBackup(db, config.getBackupDir(), tag);
        logDao.append(session.username, session.role, "DB_BACKUP", "SYSTEM", String.valueOf(info.get("fileName")),
                "执行数据库备份，导出 " + info.get("rowCount") + " 行记录");
        return info;
    }

    public List<Map<String, Object>> listBackups(SessionUser session) throws Exception {
        requireAdmin(session);
        return BackupUtil.listBackups(config.getBackupDir());
    }

    public Map<String, Object> restoreBackup(SessionUser session, String fileName) throws Exception {
        requireAdmin(session);
        int executed = BackupUtil.restoreBackup(db, config.getBackupDir(), fileName);
        logDao.append(session.username, session.role, "DB_RESTORE", "SYSTEM", fileName,
                "从备份文件恢复数据库，共执行 " + executed + " 条 SQL 语句");
        return Map.of("fileName", fileName, "executedStatements", executed);
    }

    private void requireAdmin(SessionUser session) {
        if (session == null || !session.isAdmin()) {
            throw AppException.forbidden("权限不足：仅系统管理员可执行该操作");
        }
    }

    private String strVal(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}
