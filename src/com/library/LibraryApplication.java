package com.library;

import com.library.config.AppConfig;
import com.library.config.DatabaseManager;
import com.library.dao.BookDao;
import com.library.dao.BorrowRecordDao;
import com.library.dao.OperationLogDao;
import com.library.dao.ReaderDao;
import com.library.dao.SettingsDao;
import com.library.dao.UserDao;
import com.library.service.AlertScheduler;
import com.library.service.AuthService;
import com.library.service.LibraryService;
import com.library.web.ApiHandler;
import com.library.web.StaticFileHandler;
import com.sun.net.httpserver.HttpServer;

import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 图书借阅管理系统主启动类（纯 JDK 内置 HttpServer + 固定线程池 + 原生 JDBC MySQL 8.0）。
 */
public class LibraryApplication {
    public static void main(String[] args) throws Exception {
        Path baseDir = Path.of("").toAbsolutePath();
        AppConfig config = new AppConfig(baseDir);
        DatabaseManager db = new DatabaseManager(config);

        String mysqlVersion = db.checkHealth();
        UserDao userDao = new UserDao(db);
        ReaderDao readerDao = new ReaderDao(db);
        BookDao bookDao = new BookDao(db);
        BorrowRecordDao borrowDao = new BorrowRecordDao(db);
        OperationLogDao logDao = new OperationLogDao(db);
        SettingsDao settingsDao = new SettingsDao(db);

        AuthService authService = new AuthService(userDao, logDao);
        LibraryService libraryService = new LibraryService(
                config, db, bookDao, readerDao, borrowDao, userDao, logDao, settingsDao, authService);
        AlertScheduler scheduler = new AlertScheduler(borrowDao, settingsDao, authService);
        scheduler.start(config.getAlertIntervalSeconds());

        InetSocketAddress addr = new InetSocketAddress(config.getServerHost(), config.getServerPort());
        HttpServer server = HttpServer.create(addr, 64);
        ExecutorService pool = Executors.newFixedThreadPool(config.getServerThreads());
        server.setExecutor(pool);

        server.createContext("/api/", new ApiHandler(config, db, authService, libraryService, scheduler));
        server.createContext("/", new StaticFileHandler(config.getWebRoot()));

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\n[LibrarySystem] 正在关闭服务与线程池...");
            scheduler.stop();
            server.stop(1);
            pool.shutdownNow();
            db.shutdown();
        }));

        server.start();
        System.out.println("============================================================");
        System.out.println("  图书借阅管理系统已启动 (Library Management System)");
        System.out.println("  访问地址: http://" + config.getServerHost() + ":" + config.getServerPort());
        System.out.println("  JDK版本 : " + System.getProperty("java.version"));
        System.out.println("  JVM参数 : " + ManagementFactory.getRuntimeMXBean().getInputArguments());
        System.out.println("  MySQL   : " + mysqlVersion);
        System.out.println("  默认管理员: admin / admin123   | 读者: R2026001 / 123456");
        System.out.println("============================================================");
    }
}
