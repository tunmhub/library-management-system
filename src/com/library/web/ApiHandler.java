package com.library.web;

import com.library.config.AppConfig;
import com.library.config.DatabaseManager;
import com.library.exception.AppException;
import com.library.service.AlertScheduler;
import com.library.service.AuthService;
import com.library.service.AuthService.SessionUser;
import com.library.service.LibraryService;
import com.library.util.JsonUtil;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RESTful API 统一路由与权限拦截处理器。
 * - 仅允许 Authorization: Bearer Token 鉴权（彻底禁用 URL ?token=，避免泄露到浏览器历史）；
 * - CORS 仅放行本机 Origin（127.0.0.1 / localhost）；
 * - 请求体限制大小（JSON 1MB、导入文件 5MB），超限返回 413；
 * - 500 内部错误脱敏返回，服务端打印堆栈；
 * - /api/admin/runtime 强制要求 ALL 超级管理员权限并对敏感 JVM 参数脱敏。
 */
public class ApiHandler implements HttpHandler {
    private static final int MAX_JSON_BYTES = 1 * 1024 * 1024;
    private static final int MAX_UPLOAD_BYTES = 5 * 1024 * 1024;

    private final AppConfig config;
    private final DatabaseManager db;
    private final AuthService authService;
    private final LibraryService libraryService;
    private final AlertScheduler scheduler;

    public ApiHandler(AppConfig config, DatabaseManager db, AuthService authService,
                      LibraryService libraryService, AlertScheduler scheduler) {
        this.config = config;
        this.db = db;
        this.authService = authService;
        this.libraryService = libraryService;
        this.scheduler = scheduler;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        addCorsHeaders(exchange);
        String method = exchange.getRequestMethod().toUpperCase();
        if ("OPTIONS".equals(method)) {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return;
        }

        String path = exchange.getRequestURI().getPath();
        try {
            Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
            route(exchange, method, path, query);
        } catch (AppException ex) {
            sendJson(exchange, ex.getStatusCode(), Map.of("ok", false, "message", ex.getMessage()));
        } catch (IllegalArgumentException ex) {
            sendJson(exchange, 400, Map.of("ok", false, "message", "请求参数格式错误：" + ex.getMessage()));
        } catch (Exception ex) {
            ex.printStackTrace(System.err);
            sendJson(exchange, 500, Map.of("ok", false, "message", "系统内部错误，请稍后重试或联系管理员"));
        }
    }

    private void route(HttpExchange exchange, String method, String path, Map<String, String> query) throws Exception {
        // ---------- 公开接口 ----------
        if ("GET".equals(method) && "/api/health".equals(path)) {
            db.checkHealth();
            sendOk(exchange, Map.of("status", "UP"));
            return;
        }
        if ("POST".equals(method) && "/api/auth/login".equals(path)) {
            Map<String, Object> body = readJsonBody(exchange);
            sendOk(exchange, authService.login(JsonUtil.str(body, "username"), JsonUtil.str(body, "password")));
            return;
        }

        // ---------- 需登录鉴权接口（仅支持 Authorization: Bearer Header） ----------
        String token = extractBearerToken(exchange);
        SessionUser session = authService.authenticate(token);

        if ("POST".equals(method) && "/api/auth/logout".equals(path)) {
            authService.logout(token);
            sendOk(exchange, Map.of("message", "已安全退出"));
            return;
        }
        if ("GET".equals(method) && "/api/auth/me".equals(path)) {
            sendOk(exchange, session.toMap());
            return;
        }
        if ("POST".equals(method) && "/api/auth/password".equals(path)) {
            Map<String, Object> body = readJsonBody(exchange);
            authService.changePassword(session,
                    JsonUtil.str(body, "oldPassword"),
                    JsonUtil.str(body, "newPassword"),
                    JsonUtil.str(body, "confirmPassword"));
            sendOk(exchange, Map.of("message", "密码修改成功，请使用新密码重新登录"));
            return;
        }

        // ---------- 仪表盘 ----------
        if ("GET".equals(method) && "/api/dashboard".equals(path)) {
            sendOk(exchange, libraryService.getDashboard(session));
            return;
        }

        // ---------- 图书 6 维度检索与管理 ----------
        if ("GET".equals(method) && "/api/books".equals(path)) {
            sendOk(exchange, libraryService.searchBooks(
                    session,
                    query.get("title"),
                    query.get("author"),
                    query.get("category"),
                    query.get("publisher"),
                    parseNullableInt(query.get("minAvailable")),
                    parseNullableInt(query.get("maxAvailable")),
                    query.get("borrowedFrom"),
                    query.get("borrowedTo"),
                    query.get("status")
            ));
            return;
        }
        if ("POST".equals(method) && "/api/books".equals(path)) {
            Map<String, Object> body = readJsonBody(exchange);
            sendOk(exchange, libraryService.addBook(
                    session,
                    JsonUtil.str(body, "title"),
                    JsonUtil.str(body, "author"),
                    JsonUtil.str(body, "publisher"),
                    JsonUtil.str(body, "publisherContact"),
                    JsonUtil.str(body, "category"),
                    JsonUtil.str(body, "isbn"),
                    JsonUtil.str(body, "shelfLocation"),
                    JsonUtil.intVal(body, "totalCount", 1)
            ));
            return;
        }
        if ("PUT".equals(method) && path.startsWith("/api/books/") && !path.endsWith("/status")) {
            String bookNo = decodeSegment(path.substring("/api/books/".length()));
            Map<String, Object> body = readJsonBody(exchange);
            sendOk(exchange, libraryService.updateBook(
                    session, bookNo,
                    JsonUtil.str(body, "title"),
                    JsonUtil.str(body, "author"),
                    JsonUtil.str(body, "publisher"),
                    JsonUtil.str(body, "publisherContact"),
                    JsonUtil.str(body, "category"),
                    JsonUtil.str(body, "isbn"),
                    JsonUtil.str(body, "shelfLocation"),
                    JsonUtil.intVal(body, "totalCount", 1),
                    JsonUtil.intVal(body, "availableCount", 1)
            ));
            return;
        }
        if ("POST".equals(method) && path.startsWith("/api/books/") && path.endsWith("/status")) {
            String bookNo = decodeSegment(path.substring("/api/books/".length(), path.length() - "/status".length()));
            Map<String, Object> body = readJsonBody(exchange);
            sendOk(exchange, libraryService.updateBookStatus(
                    session, bookNo, JsonUtil.str(body, "status"), JsonUtil.str(body, "remark")));
            return;
        }

        // ---------- 读者管理与 Excel/CSV 批量导入 ----------
        if ("GET".equals(method) && "/api/readers".equals(path)) {
            sendOk(exchange, libraryService.listReaders(session, query.get("keyword"), query.get("status")));
            return;
        }
        if ("POST".equals(method) && "/api/readers".equals(path)) {
            Map<String, Object> body = readJsonBody(exchange);
            sendOk(exchange, libraryService.createReader(
                    session,
                    JsonUtil.str(body, "name"),
                    JsonUtil.str(body, "phone"),
                    JsonUtil.str(body, "idNumber"),
                    JsonUtil.str(body, "department")
            ));
            return;
        }
        if ("PUT".equals(method) && path.startsWith("/api/readers/")
                && !path.endsWith("/status") && !path.endsWith("/pay-fine")) {
            String cardNo = decodeSegment(path.substring("/api/readers/".length()));
            Map<String, Object> body = readJsonBody(exchange);
            sendOk(exchange, libraryService.updateReader(
                    session, cardNo,
                    JsonUtil.str(body, "name"),
                    JsonUtil.str(body, "phone"),
                    JsonUtil.str(body, "idNumber"),
                    JsonUtil.str(body, "department")
            ));
            return;
        }
        if ("POST".equals(method) && "/api/readers/import".equals(path)) {
            byte[] fileBytes = readBodyLimited(exchange.getRequestBody(), MAX_UPLOAD_BYTES);
            sendOk(exchange, libraryService.importReaders(session, fileBytes));
            return;
        }
        if ("POST".equals(method) && path.startsWith("/api/readers/") && path.endsWith("/status")) {
            String cardNo = decodeSegment(path.substring("/api/readers/".length(), path.length() - "/status".length()));
            Map<String, Object> body = readJsonBody(exchange);
            sendOk(exchange, libraryService.updateReaderStatus(session, cardNo, JsonUtil.str(body, "status")));
            return;
        }
        if ("POST".equals(method) && path.startsWith("/api/readers/") && path.endsWith("/pay-fine")) {
            String cardNo = decodeSegment(path.substring("/api/readers/".length(), path.length() - "/pay-fine".length()));
            sendOk(exchange, libraryService.payReaderFine(session, cardNo));
            return;
        }

        // ---------- 借书、还书、续借、滞纳金试算 ----------
        if ("GET".equals(method) && "/api/borrows".equals(path)) {
            sendOk(exchange, libraryService.queryBorrows(
                    session, query.get("readerCardNo"), query.get("bookNo"),
                    query.get("status"), query.get("dateFrom"), query.get("dateTo")));
            return;
        }
        if ("POST".equals(method) && "/api/borrows/borrow".equals(path)) {
            Map<String, Object> body = readJsonBody(exchange);
            sendOk(exchange, libraryService.borrowBook(
                    session,
                    JsonUtil.str(body, "readerCardNo"),
                    JsonUtil.str(body, "bookNo"),
                    JsonUtil.intVal(body, "borrowDays", null)
            ));
            return;
        }
        if ("POST".equals(method) && "/api/borrows/return".equals(path)) {
            Map<String, Object> body = readJsonBody(exchange);
            boolean payNow = Boolean.TRUE.equals(body.get("payImmediately"));
            sendOk(exchange, libraryService.returnBook(
                    session,
                    JsonUtil.str(body, "bookNo"),
                    JsonUtil.str(body, "readerCardNo"),
                    payNow
            ));
            return;
        }
        if ("POST".equals(method) && path.startsWith("/api/borrows/") && path.endsWith("/renew")) {
            String idStr = path.substring("/api/borrows/".length(), path.length() - "/renew".length());
            sendOk(exchange, libraryService.renewBorrow(session, Long.parseLong(idStr)));
            return;
        }
        if ("POST".equals(method) && "/api/borrows/calc-fine".equals(path)) {
            Map<String, Object> body = readJsonBody(exchange);
            int days = JsonUtil.intVal(body, "overdueDays", 0);
            BigDecimal rate = JsonUtil.decimalVal(body, "dailyRate", new BigDecimal("0.10"));
            BigDecimal fine = LibraryService.calculateFine(days, rate);
            sendOk(exchange, Map.of("overdueDays", days, "dailyRate", rate, "fineAmount", fine));
            return;
        }

        // ---------- 预警、配置与报表导出 ----------
        if ("GET".equals(method) && "/api/alerts".equals(path)) {
            Map<String, Object> alerts = new LinkedHashMap<>(libraryService.getAlerts(session));
            alerts.put("lastScanTime", scheduler.getLastScanTime());
            sendOk(exchange, alerts);
            return;
        }
        if ("PUT".equals(method) && "/api/settings".equals(path)) {
            Map<String, Object> body = readJsonBody(exchange);
            sendOk(exchange, libraryService.updateSettings(session, body));
            return;
        }
        if ("GET".equals(method) && "/api/reports/borrows".equals(path)) {
            String format = query.getOrDefault("format", "xlsx");
            byte[] bytes = libraryService.exportBorrows(session, format, query.get("dateFrom"), query.get("dateTo"));
            String ext = "csv".equalsIgnoreCase(format) ? "csv" : "xlsx";
            String mime = "csv".equals(ext)
                    ? "text/csv; charset=UTF-8"
                    : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            sendDownload(exchange, "借阅记录清单." + ext, mime, bytes);
            return;
        }
        if ("GET".equals(method) && "/api/reports/stats".equals(path)) {
            String format = query.getOrDefault("format", "xlsx");
            byte[] bytes = libraryService.exportStatsReport(session, format);
            String ext = "csv".equalsIgnoreCase(format) ? "csv" : "xlsx";
            String mime = "csv".equals(ext)
                    ? "text/csv; charset=UTF-8"
                    : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            sendDownload(exchange, "热门图书统计报表." + ext, mime, bytes);
            return;
        }

        // ---------- 系统管理：权限、日志、哈希链校验、备份恢复、JVM 监控（仅 ALL 超级管理员） ----------
        if ("GET".equals(method) && "/api/admin/users".equals(path)) {
            sendOk(exchange, libraryService.listUsers(session));
            return;
        }
        if ("PUT".equals(method) && path.startsWith("/api/admin/users/")) {
            String username = decodeSegment(path.substring("/api/admin/users/".length()));
            Map<String, Object> body = readJsonBody(exchange);
            libraryService.updateUserPermission(
                    session, username,
                    JsonUtil.str(body, "role"),
                    JsonUtil.str(body, "permissions"),
                    JsonUtil.str(body, "status")
            );
            sendOk(exchange, Map.of("message", "账号权限已更新，该用户旧会话已立即失效"));
            return;
        }
        if ("GET".equals(method) && "/api/admin/logs".equals(path)) {
            Integer limit = parseNullableInt(query.get("limit"));
            sendOk(exchange, libraryService.listLogs(session, limit == null ? 60 : limit));
            return;
        }
        if ("GET".equals(method) && "/api/admin/logs/verify".equals(path)) {
            sendOk(exchange, libraryService.verifyAuditLogs(session));
            return;
        }
        if ("GET".equals(method) && "/api/admin/backups".equals(path)) {
            sendOk(exchange, libraryService.listBackups(session));
            return;
        }
        if ("POST".equals(method) && "/api/admin/backups".equals(path)) {
            Map<String, Object> body = readJsonBody(exchange);
            sendOk(exchange, libraryService.createBackup(session, JsonUtil.str(body, "tag")));
            return;
        }
        if ("POST".equals(method) && "/api/admin/backups/restore".equals(path)) {
            Map<String, Object> body = readJsonBody(exchange);
            sendOk(exchange, libraryService.restoreBackup(session, JsonUtil.str(body, "fileName")));
            return;
        }
        if ("GET".equals(method) && "/api/admin/runtime".equals(path)) {
            if (!session.isSuperAdmin()) {
                throw AppException.forbidden("权限不足：仅拥有 ALL 权限的系统管理员可查看运行环境");
            }
            Runtime rt = Runtime.getRuntime();
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("javaVersion", System.getProperty("java.version"));
            info.put("javaVendor", System.getProperty("java.vendor"));
            info.put("osName", System.getProperty("os.name") + " " + System.getProperty("os.version"));
            info.put("osArch", System.getProperty("os.arch"));
            info.put("jvmArgs", sanitizeJvmArgs(ManagementFactory.getRuntimeMXBean().getInputArguments()));
            info.put("heapUsedMB", (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024));
            info.put("heapTotalMB", rt.totalMemory() / (1024 * 1024));
            info.put("heapMaxMB", rt.maxMemory() / (1024 * 1024));
            info.put("serverPort", config.getServerPort());
            info.put("workerThreads", config.getServerThreads());
            info.put("poolMaxSize", db.getMaxPoolSize());
            info.put("poolIdleCount", db.getIdleCount());
            info.put("mysqlVersion", db.checkHealth());
            info.put("lastAlertScan", scheduler.getLastScanTime());
            sendOk(exchange, info);
            return;
        }

        sendJson(exchange, 404, Map.of("ok", false, "message", "未找到接口: " + method + " " + path));
    }

    private List<String> sanitizeJvmArgs(List<String> rawArgs) {
        List<String> safe = new ArrayList<>();
        for (String arg : rawArgs) {
            String lower = arg.toLowerCase();
            if (lower.startsWith("-ddb.password=")) {
                safe.add("-Ddb.password=***");
            } else if (lower.startsWith("-ddb.url=")) {
                int q = arg.indexOf('?');
                safe.add(q > 0 ? arg.substring(0, q) + "?..." : arg);
            } else {
                safe.add(arg);
            }
        }
        return safe;
    }

    private void addCorsHeaders(HttpExchange exchange) {
        String origin = exchange.getRequestHeaders().getFirst("Origin");
        if (origin != null && (origin.startsWith("http://127.0.0.1") || origin.startsWith("http://localhost"))) {
            exchange.getResponseHeaders().set("Access-Control-Allow-Origin", origin);
            exchange.getResponseHeaders().set("Vary", "Origin");
        }
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization");
    }

    private String extractBearerToken(HttpExchange exchange) {
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return auth.substring(7).trim();
        }
        return null;
    }

    private Map<String, Object> readJsonBody(HttpExchange exchange) throws IOException {
        byte[] bytes = readBodyLimited(exchange.getRequestBody(), MAX_JSON_BYTES);
        String raw = new String(bytes, StandardCharsets.UTF_8);
        return JsonUtil.parseObject(raw);
    }

    private byte[] readBodyLimited(InputStream is, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(1024);
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = is.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new AppException(413, "请求体过大，最大允许 " + (maxBytes / (1024 * 1024)) + " MB");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private String decodeSegment(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    private Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> map = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) return map;
        for (String pair : rawQuery.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                String k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
                map.put(k, v);
            }
        }
        return map;
    }

    private Integer parseNullableInt(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void sendOk(HttpExchange exchange, Object data) throws IOException {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", true);
        resp.put("data", data);
        sendJson(exchange, 200, resp);
    }

    private void sendJson(HttpExchange exchange, int status, Object payload) throws IOException {
        byte[] bytes = JsonUtil.toJson(payload).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void sendDownload(HttpExchange exchange, String fileName, String contentType, byte[] data) throws IOException {
        String encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename*=UTF-8''" + encoded);
        exchange.sendResponseHeaders(200, data.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(data);
        }
    }
}
