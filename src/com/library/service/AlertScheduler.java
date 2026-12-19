package com.library.service;

import com.library.dao.BorrowRecordDao;
import com.library.dao.SettingsDao;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 后台定时预警扫描线程（ScheduledExecutorService）：
 * 定期同步逾期状态并核算滞纳金（按记录历史费率），同时清理过期会话 Token。
 */
public class AlertScheduler {
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final BorrowRecordDao borrowDao;
    private final SettingsDao settingsDao;
    private final AuthService authService;
    private final ScheduledExecutorService scheduler;
    private final AtomicReference<String> lastScanTime = new AtomicReference<>("尚未扫描");
    private final AtomicReference<Integer> lastUpdatedOverdue = new AtomicReference<>(0);

    public AlertScheduler(BorrowRecordDao borrowDao, SettingsDao settingsDao, AuthService authService) {
        this.borrowDao = borrowDao;
        this.settingsDao = settingsDao;
        this.authService = authService;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "library-alert-scheduler");
            t.setDaemon(true);
            return t;
        });
    }

    public void start(int intervalSeconds) {
        int safeInterval = Math.max(30, intervalSeconds);
        scheduler.scheduleAtFixedRate(this::runScan, 1, safeInterval, TimeUnit.SECONDS);
    }

    public void runScan() {
        try {
            BigDecimal rate = settingsDao.getDecimal("daily_fine_rate", new BigDecimal("0.10"));
            int updated = borrowDao.syncOverdueRecords(rate);
            if (authService != null) {
                authService.purgeExpiredSessions();
            }
            lastScanTime.set(LocalDateTime.now().format(FMT));
            lastUpdatedOverdue.set(updated);
        } catch (Exception e) {
            System.err.println("[AlertScheduler] 定时预警扫描失败: " + e.getMessage());
        }
    }

    public String getLastScanTime() {
        return lastScanTime.get();
    }

    public int getLastUpdatedOverdue() {
        return lastUpdatedOverdue.get();
    }

    public void stop() {
        scheduler.shutdownNow();
    }
}
