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
import com.library.service.AlertScheduler;
import com.library.service.AuthService;
import com.library.service.AuthService.SessionUser;
import com.library.service.LibraryService;
import com.library.util.BackupUtil;
import com.library.util.ExcelUtil;
import com.library.util.JsonUtil;
import com.library.util.PasswordUtil;
import com.library.web.ApiHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.*;

/**
 * 图书借阅管理系统 JUnit 4 深度单元测试与集成测试套件（16 项）。
 * 在 @BeforeClass 自动拍摄临时数据库快照，@AfterClass 自动恢复并删除全部临时备份文件，
 * 保证测试幂等、可重复且不污染演示库。
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class LibrarySystemTest {
    private static AppConfig config;
    private static DatabaseManager db;
    private static AuthService authService;
    private static LibraryService libraryService;
    private static UserDao userDao;
    private static OperationLogDao logDao;
    private static HttpServer testServer;
    private static String baseUrl;
    private static Path tempBackupDir;
    private static String initialSnapshot;
    private static final List<String> createdBackups = new ArrayList<>();

    @BeforeClass
    public static void setup() throws Exception {
        config = new AppConfig(Path.of("").toAbsolutePath());
        db = new DatabaseManager(config);
        tempBackupDir = Files.createTempDirectory("library-junit-snap-");
        initialSnapshot = String.valueOf(BackupUtil.createBackup(db, tempBackupDir, "init").get("fileName"));

        userDao = new UserDao(db);
        ReaderDao readerDao = new ReaderDao(db);
        BookDao bookDao = new BookDao(db);
        BorrowRecordDao borrowDao = new BorrowRecordDao(db);
        logDao = new OperationLogDao(db);
        SettingsDao settingsDao = new SettingsDao(db);
        authService = new AuthService(userDao, logDao);
        libraryService = new LibraryService(config, db, bookDao, readerDao, borrowDao, userDao, logDao, settingsDao, authService);
        AlertScheduler scheduler = new AlertScheduler(borrowDao, settingsDao, authService);

        testServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 16);
        testServer.setExecutor(Executors.newFixedThreadPool(8));
        testServer.createContext("/api/", new ApiHandler(config, db, authService, libraryService, scheduler));
        testServer.start();
        baseUrl = "http://127.0.0.1:" + testServer.getAddress().getPort();
    }

    @AfterClass
    public static void teardown() throws Exception {
        if (testServer != null) {
            testServer.stop(0);
        }
        for (String name : createdBackups) {
            Files.deleteIfExists(config.getBackupDir().resolve(name));
        }
        if (initialSnapshot != null && tempBackupDir != null) {
            BackupUtil.restoreBackup(db, tempBackupDir, initialSnapshot);
            Files.deleteIfExists(tempBackupDir.resolve(initialSnapshot));
            Files.deleteIfExists(tempBackupDir);
        }
        if (db != null) {
            db.shutdown();
        }
    }

    private SessionUser loginAs(String user, String pass) throws Exception {
        return authService.authenticate(String.valueOf(authService.login(user, pass).get("token")));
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
    public void test02_JsonRoundTripAndMalformedUnicode() {
        Map<String, Object> src = Map.of("title", "深入理解Java虚拟机", "count", 5, "active", true);
        Map<String, Object> parsed = JsonUtil.parseObject(JsonUtil.toJson(src));
        assertEquals("深入理解Java虚拟机", parsed.get("title"));
        assertEquals(5L, parsed.get("count"));
        assertEquals(Boolean.TRUE, parsed.get("active"));

        try {
            JsonUtil.parseObject("{\"bad\":\"\\u12\"}");
            fail("残缺 \\uXXXX 应抛出 IllegalArgumentException");
        } catch (IllegalArgumentException ignored) {
        }
    }

    @Test
    public void test03_ExcelNumericCellsAndRoundTrip() throws Exception {
        List<String> headers = List.of("排行", "姓名", "滞纳金", "手机号");
        List<List<String>> rows = List.of(List.of("1", "吴潇远", "1.50", "13800138001"));
        byte[] xlsx = ExcelUtil.toXlsxBytes("测试", headers, rows);

        // 校验短数值写入 t="n"，11 位手机号保留为 inlineStr 避免科学计数法
        String sheetXml = "";
        try (ZipInputStream zis = new ZipInputStream(new java.io.ByteArrayInputStream(xlsx))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if ("xl/worksheets/sheet1.xml".equals(e.getName())) {
                    sheetXml = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertTrue(sheetXml.contains("t=\"n\"><v>1.50</v>"));
        assertTrue(sheetXml.contains("t=\"inlineStr\"><is><t>13800138001</t>"));

        List<List<String>> parsed = ExcelUtil.parseTable(xlsx);
        assertEquals(2, parsed.size());
        assertEquals("13800138001", parsed.get(1).get(3));
    }

    @Test
    public void test04_FineCalculation() {
        assertEquals(new BigDecimal("0.00"), LibraryService.calculateFine(0, new BigDecimal("0.10")));
        assertEquals(new BigDecimal("1.50"), LibraryService.calculateFine(15, new BigDecimal("0.10")));
    }

    @Test
    public void test05_FineGrainedPermissionsEnforced() throws Exception {
        SessionUser librarian = loginAs("librarian", "lib123456");
        assertTrue(librarian.isAdmin());
        assertFalse(librarian.isSuperAdmin());

        // librarian 具备图书/读者权限
        assertFalse(libraryService.listReaders(librarian, null, null).isEmpty());

        // librarian 无 ALL 权限，不得查看用户权限、日志、备份或修改系统设置
        for (Runnable call : List.<Runnable>of(
                () -> wrap(() -> libraryService.listUsers(librarian)),
                () -> wrap(() -> libraryService.listLogs(librarian, 10)),
                () -> wrap(() -> libraryService.createBackup(librarian, "illegal")),
                () -> wrap(() -> libraryService.updateSettings(librarian, Map.of("due_soon_days", "5")))
        )) {
            try {
                call.run();
                fail("受限馆员应被 403 拦截");
            } catch (AppException ex) {
                assertEquals(403, ex.getStatusCode());
            }
        }

        // 无 RENEW_SELF 权限的读者 R2026005 调用续借接口应被 403 拦截
        SessionUser r005 = loginAs("R2026005", "123456");
        try {
            libraryService.renewBorrow(r005, 1L);
            fail("无 RENEW_SELF 权限的读者应被拒绝续借");
        } catch (AppException ex) {
            assertEquals(403, ex.getStatusCode());
        }
    }

    @Test
    public void test06_TokenRevokedImmediatelyOnPermAndPasswordChange() throws Exception {
        SessionUser admin = loginAs("admin", "admin123");
        SessionUser r004 = loginAs("R2026004", "123456");
        String oldToken = r004.token;

        libraryService.updateUserPermission(admin, "R2026004", "READER", "BOOK_SEARCH", "ACTIVE");
        try {
            authService.authenticate(oldToken);
            fail("修改权限后旧 Token 必须立即失效");
        } catch (AppException ex) {
            assertEquals(401, ex.getStatusCode());
        }

        // 改密后旧 Token 立即失效
        SessionUser r004New = loginAs("R2026004", "123456");
        authService.changePassword(r004New, "123456", "newpass666", "newpass666");
        try {
            authService.authenticate(r004New.token);
            fail("修改密码后旧 Token 必须立即失效");
        } catch (AppException ex) {
            assertEquals(401, ex.getStatusCode());
        }
        // 用新密码可正常登录
        assertNotNull(authService.login("R2026004", "newpass666").get("token"));
    }

    @Test
    public void test07_ReaderCannotBypassDamagedLostFilter() throws Exception {
        SessionUser reader = loginAs("R2026001", "123456");
        assertTrue(libraryService.searchBooks(reader, null, null, null, null, null, null, null, null, "DAMAGED").isEmpty());
        assertTrue(libraryService.searchBooks(reader, null, null, null, null, null, null, null, null, "LOST").isEmpty());
    }

    @Test
    public void test08_HttpRuntimeAuthAndNoQueryTokenAndMalformedJson() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        String readerToken = String.valueOf(authService.login("R2026001", "123456").get("token"));
        String libToken = String.valueOf(authService.login("librarian", "lib123456").get("token"));
        String adminToken = String.valueOf(authService.login("admin", "admin123").get("token"));

        // 普通读者和受限馆员均不得访问 /api/admin/runtime
        assertEquals(403, client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/admin/runtime"))
                .header("Authorization", "Bearer " + readerToken).GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(403, client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/admin/runtime"))
                .header("Authorization", "Bearer " + libToken).GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode());
        HttpResponse<String> okRuntime = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/admin/runtime"))
                .header("Authorization", "Bearer " + adminToken).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, okRuntime.statusCode());
        assertTrue(okRuntime.body().contains("poolMaxSize"));

        // URL query ?token= 必须被拒绝（401）
        assertEquals(401, client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/reports/stats?format=csv&token=" + adminToken))
                .GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode());

        // 残缺 JSON 应返回 400 而非 500
        assertEquals(400, client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"\\u12\"}")).build(),
                HttpResponse.BodyHandlers.ofString()).statusCode());
    }

    @Test
    public void test09_OverdueUnreturnedBlocksBorrow() throws Exception {
        SessionUser admin = loginAs("admin", "admin123");
        // R2026002 在 seed 中 unpaid_fine = 0.00，但有逾期未还图书 BK20260011，必须被拦截！
        try {
            libraryService.borrowBook(admin, "R2026002", "BK20260014", 30);
            fail("存在逾期未还图书的读者应被禁止借书");
        } catch (AppException ex) {
            assertEquals(409, ex.getStatusCode());
            assertTrue(ex.getMessage().contains("逾期未还"));
        }
    }

    @Test
    public void test10_RestoreBookStatusDeductsActiveBorrows() throws Exception {
        SessionUser admin = loginAs("admin", "admin123");
        // BK20260001 总量 5，seed 中有 2 笔在借（R2026001、R2026002）
        libraryService.updateBookStatus(admin, "BK20260001", "DAMAGED", "测试报损");
        Map<String, Object> restored = libraryService.updateBookStatus(admin, "BK20260001", "AVAILABLE", "测试恢复");
        assertEquals(3, ((Number) restored.get("availableCount")).intValue());
    }

    @Test
    public void test11_ConcurrentReturnPreventsDoubleCharge() throws Exception {
        SessionUser admin = loginAs("admin", "admin123");
        libraryService.borrowBook(admin, "R2026001", "BK20260014", 30);

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger(0);
        AtomicInteger rejected = new AtomicInteger(0);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    libraryService.returnBook(admin, "BK20260014", "R2026001", true);
                    success.incrementAndGet();
                } catch (AppException ex) {
                    rejected.incrementAndGet();
                } catch (Exception ignored) {
                }
            }));
        }
        ready.await();
        start.countDown();
        for (Future<?> f : futures) f.get();
        pool.shutdownNow();

        assertEquals("并发还书只能成功 1 次", 1, success.get());
        assertEquals("其余并发还书应被拒绝", threads - 1, rejected.get());
    }

    @Test
    public void test12_ReturnMultipleActiveRequiresCardNo() throws Exception {
        SessionUser admin = loginAs("admin", "admin123");
        // BK20260001 当前有 2 笔在借记录，不传读者卡号应提示 400
        try {
            libraryService.returnBook(admin, "BK20260001", "", true);
            fail("多人同借同一书且未填卡号应拒绝核销");
        } catch (AppException ex) {
            assertEquals(400, ex.getStatusCode());
            assertTrue(ex.getMessage().contains("读者卡号"));
        }
    }

    @Test
    public void test13_ImportReadersRowLevelIsolation() throws Exception {
        SessionUser admin = loginAs("admin", "admin123");
        String csv = "姓名,联系电话,证件号码,所属单位/班级\n"
                + "导入甲,13900139011,210101200601011111,计算机2403\n"
                + "导入坏行,abc,,计算机2403\n"
                + "导入乙,13900139012,210101200602022222,软件2401\n";
        Map<String, Object> res = libraryService.importReaders(admin, csv.getBytes(StandardCharsets.UTF_8));
        assertEquals(2, res.get("importedCount"));
        assertEquals(1, res.get("skippedCount"));
    }

    @Test
    public void test14_SettingsValidationAndAdminProtection() throws Exception {
        SessionUser admin = loginAs("admin", "admin123");
        try {
            libraryService.updateSettings(admin, Map.of("due_soon_days", "-5"));
            fail("负数配置应被拒绝");
        } catch (AppException ex) {
            assertEquals(400, ex.getStatusCode());
        }
        try {
            libraryService.updateSettings(admin, Map.of("daily_fine_rate", "abc"));
            fail("非数字费率应被拒绝");
        } catch (AppException ex) {
            assertEquals(400, ex.getStatusCode());
        }
        try {
            libraryService.updateUserPermission(admin, "admin", "ADMIN", "ALL", "DISABLED");
            fail("不能禁用内置 admin");
        } catch (AppException ex) {
            assertEquals(400, ex.getStatusCode());
        }
    }

    @Test
    public void test15_LoginLockoutThreeFailures() throws Exception {
        userDao.resetLoginFailure("R2026006");
        for (int i = 0; i < 2; i++) {
            try {
                authService.login("R2026006", "wrong");
                fail();
            } catch (AppException ex) {
                assertEquals(401, ex.getStatusCode());
            }
        }
        try {
            authService.login("R2026006", "wrong");
            fail();
        } catch (AppException ex) {
            assertEquals(403, ex.getStatusCode());
            assertTrue(ex.getMessage().contains("锁定"));
        }
        userDao.resetLoginFailure("R2026006");
    }

    @Test
    public void test16_AuditHashChainVerifyAndBackupRestoreConsistency() throws Exception {
        SessionUser admin = loginAs("admin", "admin123");
        Map<String, Object> validBefore = libraryService.verifyAuditLogs(admin);
        assertEquals("正常情况下整条哈希链（含seed创世记录）必须完整", Boolean.TRUE, validBefore.get("valid"));

        // 备份当前状态
        Map<String, Object> backup = libraryService.createBackup(admin, "verify");
        String fileName = String.valueOf(backup.get("fileName"));
        createdBackups.add(fileName);

        // 模拟篡改最后一条日志
        long lastId = ((Number) libraryService.listLogs(admin, 10).get(0).get("id")).longValue();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement("UPDATE operation_logs SET detail = '被篡改' WHERE id = ?")) {
            ps.setLong(1, lastId);
            ps.executeUpdate();
        }
        Map<String, Object> tampered = libraryService.verifyAuditLogs(admin);
        assertEquals(Boolean.FALSE, tampered.get("valid"));
        assertEquals(lastId, tampered.get("brokenId"));

        // 从备份恢复后，篡改被清除且哈希链恢复完整
        libraryService.restoreBackup(admin, fileName);
        Map<String, Object> restoredVerify = libraryService.verifyAuditLogs(admin);
        assertEquals(Boolean.TRUE, restoredVerify.get("valid"));
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private void wrap(ThrowingRunnable r) {
        try {
            r.run();
        } catch (RuntimeException re) {
            throw re;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
