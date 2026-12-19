package com.library;

import com.library.config.AppConfig;
import com.library.config.DatabaseManager;
import com.library.dao.BookDao;
import com.library.dao.BorrowRecordDao;
import com.library.dao.OperationLogDao;
import com.library.dao.ReaderDao;
import com.library.dao.SettingsDao;
import com.library.dao.UserDao;
import com.library.exception.AppException;
import com.library.service.AuthService;
import com.library.service.AuthService.SessionUser;
import com.library.service.LibraryService;
import com.library.util.ExcelUtil;
import com.library.util.JsonUtil;
import com.library.util.PasswordUtil;
import org.junit.BeforeClass;
import org.junit.Test;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * 图书借阅管理系统 JUnit 4 单元测试与 MySQL 集成测试套件。
 */
public class LibrarySystemTest {
    private static AppConfig config;
    private static DatabaseManager db;
    private static AuthService authService;
    private static LibraryService libraryService;
    private static UserDao userDao;

    @BeforeClass
    public static void setup() {
        config = new AppConfig(Path.of("").toAbsolutePath());
        db = new DatabaseManager(config);
        userDao = new UserDao(db);
        ReaderDao readerDao = new ReaderDao(db);
        BookDao bookDao = new BookDao(db);
        BorrowRecordDao borrowDao = new BorrowRecordDao(db);
        OperationLogDao logDao = new OperationLogDao(db);
        SettingsDao settingsDao = new SettingsDao(db);
        authService = new AuthService(userDao, logDao);
        libraryService = new LibraryService(config, db, bookDao, readerDao, borrowDao, userDao, logDao, settingsDao);
    }

    @Test
    public void test01_PasswordHashAndVerify() {
        String salt = PasswordUtil.generateSalt();
        String hash = PasswordUtil.hashPassword(salt, "MySecret123");
        assertEquals(64, hash.length());
        assertTrue(PasswordUtil.verifyPassword(salt, "MySecret123", hash));
        assertFalse(PasswordUtil.verifyPassword(salt, "WrongPass", hash));
    }

    @Test
    public void test02_JsonRoundTripWithChinese() {
        Map<String, Object> src = Map.of(
                "title", "深入理解Java虚拟机",
                "count", 5,
                "active", true,
                "tags", List.of("计算机", "JVM")
        );
        String json = JsonUtil.toJson(src);
        Map<String, Object> parsed = JsonUtil.parseObject(json);
        assertEquals("深入理解Java虚拟机", parsed.get("title"));
        assertEquals(5L, parsed.get("count"));
        assertEquals(Boolean.TRUE, parsed.get("active"));
    }

    @Test
    public void test03_ExcelXlsxAndCsvRoundTrip() throws Exception {
        List<String> headers = List.of("姓名", "联系电话", "证件号码", "所属单位/班级");
        List<List<String>> rows = List.of(
                List.of("测试读者甲", "13900139001", "210101200601011111", "计算机2403班"),
                List.of("测试读者乙", "13900139002", "210101200602022222", "软件2401班")
        );
        byte[] xlsx = ExcelUtil.toXlsxBytes("读者导入", headers, rows);
        List<List<String>> parsedXlsx = ExcelUtil.parseTable(xlsx);
        assertEquals(3, parsedXlsx.size());
        assertEquals("测试读者甲", parsedXlsx.get(1).get(0));

        byte[] csv = ExcelUtil.toCsvBytes(headers, rows);
        List<List<String>> parsedCsv = ExcelUtil.parseTable(csv);
        assertEquals(3, parsedCsv.size());
        assertEquals("13900139002", parsedCsv.get(2).get(1));
    }

    @Test
    public void test04_FineCalculation() {
        assertEquals(new BigDecimal("0.00"), LibraryService.calculateFine(0, new BigDecimal("0.10")));
        assertEquals(new BigDecimal("1.50"), LibraryService.calculateFine(15, new BigDecimal("0.10")));
        assertEquals(new BigDecimal("2.50"), LibraryService.calculateFine(10, new BigDecimal("0.25")));
    }

    @Test
    public void test05_LoginAndRoleIsolation() throws Exception {
        Map<String, Object> adminLogin = authService.login("admin", "admin123");
        assertNotNull(adminLogin.get("token"));
        SessionUser admin = authService.authenticate(String.valueOf(adminLogin.get("token")));
        assertTrue(admin.isAdmin());

        Map<String, Object> readerLogin = authService.login("R2026001", "123456");
        SessionUser reader = authService.authenticate(String.valueOf(readerLogin.get("token")));
        assertFalse(reader.isAdmin());

        try {
            libraryService.listReaders(reader, null, null);
            fail("普通读者不应有权限查看全部读者档案");
        } catch (AppException ex) {
            assertEquals(403, ex.getStatusCode());
        }
    }

    @Test
    public void test06_LoginThreeFailuresLockout() throws Exception {
        String target = "R2026006";
        userDao.resetLoginFailure(target);
        for (int i = 1; i <= 2; i++) {
            try {
                authService.login(target, "wrong_pwd");
                fail("应拒绝错误密码");
            } catch (AppException ex) {
                assertEquals(401, ex.getStatusCode());
            }
        }
        try {
            authService.login(target, "wrong_pwd");
            fail("第3次错误应触发临时锁定");
        } catch (AppException ex) {
            assertEquals(403, ex.getStatusCode());
            assertTrue(ex.getMessage().contains("锁定"));
        }
        // 清理测试锁定状态，避免影响后续演示
        userDao.resetLoginFailure(target);
    }

    @Test
    public void test07_SixDimensionSearchAndReaderFilter() throws Exception {
        SessionUser admin = authService.authenticate(String.valueOf(authService.login("admin", "admin123").get("token")));
        SessionUser reader = authService.authenticate(String.valueOf(authService.login("R2026001", "123456").get("token")));

        List<Map<String, Object>> adminBooks = libraryService.searchBooks(admin, null, null, null, null, null, null, null, null, null);
        List<Map<String, Object>> readerBooks = libraryService.searchBooks(reader, null, null, null, null, null, null, null, null, null);
        assertTrue("读者检索应自动过滤损毁/丢失图书", readerBooks.size() < adminBooks.size());

        List<Map<String, Object>> javaBooks = libraryService.searchBooks(admin, "Java", null, "计算机", "机械工业", 1, 5, null, null, null);
        assertFalse(javaBooks.isEmpty());
    }

    @Test
    public void test08_BorrowRenewReturnAndBusinessGuards() throws Exception {
        SessionUser admin = authService.authenticate(String.valueOf(authService.login("admin", "admin123").get("token")));

        // 1) 有未缴滞纳金的读者 R2026003 禁止借书
        try {
            libraryService.borrowBook(admin, "R2026003", "BK20260014", 30);
            fail("未缴滞纳金读者应禁止借书");
        } catch (AppException ex) {
            assertEquals(409, ex.getStatusCode());
            assertTrue(ex.getMessage().contains("滞纳金"));
        }

        // 2) 已冻结读者 R2026005 禁止借书
        try {
            libraryService.borrowBook(admin, "R2026005", "BK20260014", 30);
            fail("冻结读者应禁止借书");
        } catch (AppException ex) {
            assertEquals(409, ex.getStatusCode());
            assertTrue(ex.getMessage().contains("冻结"));
        }

        // 3) 损毁图书 BK20260012 禁止办理还书核销
        try {
            libraryService.returnBook(admin, "BK20260012", null, true);
            fail("损毁图书应禁止还书核销");
        } catch (AppException ex) {
            assertEquals(409, ex.getStatusCode());
            assertTrue(ex.getMessage().contains("损毁"));
        }

        // 4) 正常借书 -> 续借1次成功 -> 第2次续借被拒 -> 正常归还
        Map<String, Object> borrowed = libraryService.borrowBook(admin, "R2026001", "BK20260014", 30);
        long recordId = ((Number) borrowed.get("id")).longValue();
        Map<String, Object> renewed = libraryService.renewBorrow(admin, recordId);
        assertEquals(1, ((Number) renewed.get("renewCount")).intValue());

        try {
            libraryService.renewBorrow(admin, recordId);
            fail("同一本书不允许续借第2次");
        } catch (AppException ex) {
            assertEquals(409, ex.getStatusCode());
        }

        Map<String, Object> returned = libraryService.returnBook(admin, "BK20260014", "R2026001", true);
        assertEquals("RETURNED", returned.get("status"));
    }

    @Test
    public void test09_BackupAndAuditLogs() throws Exception {
        SessionUser admin = authService.authenticate(String.valueOf(authService.login("admin", "admin123").get("token")));
        Map<String, Object> backup = libraryService.createBackup(admin, "junit");
        assertNotNull(backup.get("fileName"));
        assertTrue(((Number) backup.get("rowCount")).intValue() > 0);

        List<Map<String, Object>> logs = libraryService.listLogs(admin, 10);
        assertFalse(logs.isEmpty());
        assertEquals(64, String.valueOf(logs.get(0).get("integrityHash")).length());
    }
}
