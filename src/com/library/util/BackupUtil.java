package com.library.util;

import com.library.config.DatabaseManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 纯 JDBC 数据库逻辑备份与恢复工具（不依赖外部 mysqldump 可执行路径，跨 Windows/Linux 通用）。
 */
public final class BackupUtil {
    private static final List<String> TABLES_IN_ORDER = List.of(
            "system_settings", "readers", "books", "users", "borrow_records", "operation_logs"
    );
    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    private BackupUtil() {
    }

    public static Map<String, Object> createBackup(DatabaseManager db, Path backupDir, String tag) throws Exception {
        Files.createDirectories(backupDir);
        String safeTag = (tag == null || tag.isBlank()) ? "manual" : tag.replaceAll("[^a-zA-Z0-9_-]", "");
        String fileName = "library_backup_" + LocalDateTime.now().format(FILE_TS) + "_" + safeTag + ".sql";
        Path outFile = backupDir.resolve(fileName);

        StringBuilder sql = new StringBuilder(8192);
        sql.append("-- Library System SQL Backup\n");
        sql.append("-- Generated at: ").append(LocalDateTime.now()).append("\n");
        sql.append("SET FOREIGN_KEY_CHECKS = 0;\n");

        int totalRows = 0;
        try (Connection conn = db.getConnection(); Statement stmt = conn.createStatement()) {
            for (String table : TABLES_IN_ORDER) {
                sql.append("\n-- Table: ").append(table).append("\n");
                sql.append("DELETE FROM `").append(table).append("`;\n");
                try (ResultSet rs = stmt.executeQuery("SELECT * FROM `" + table + "`")) {
                    ResultSetMetaData meta = rs.getMetaData();
                    int colCount = meta.getColumnCount();
                    StringBuilder colNames = new StringBuilder();
                    for (int i = 1; i <= colCount; i++) {
                        if (i > 1) colNames.append(", ");
                        colNames.append('`').append(meta.getColumnName(i)).append('`');
                    }
                    while (rs.next()) {
                        totalRows++;
                        sql.append("INSERT INTO `").append(table).append("` (").append(colNames).append(") VALUES (");
                        for (int i = 1; i <= colCount; i++) {
                            if (i > 1) sql.append(", ");
                            Object val = rs.getObject(i);
                            sql.append(formatSqlLiteral(val));
                        }
                        sql.append(");\n");
                    }
                }
            }
        }
        sql.append("\nSET FOREIGN_KEY_CHECKS = 1;\n");
        Files.writeString(outFile, sql.toString(), StandardCharsets.UTF_8);

        Map<String, Object> info = new LinkedHashMap<>();
        info.put("fileName", fileName);
        info.put("sizeBytes", Files.size(outFile));
        info.put("rowCount", totalRows);
        info.put("createdAt", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        return info;
    }

    public static List<Map<String, Object>> listBackups(Path backupDir) throws IOException {
        if (!Files.exists(backupDir)) {
            return List.of();
        }
        List<Map<String, Object>> list = new ArrayList<>();
        try (Stream<Path> stream = Files.list(backupDir)) {
            stream.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".sql"))
                  .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
                  .forEach(p -> {
                      try {
                          Map<String, Object> item = new LinkedHashMap<>();
                          item.put("fileName", p.getFileName().toString());
                          item.put("sizeBytes", Files.size(p));
                          item.put("modifiedAt", Files.getLastModifiedTime(p).toString());
                          list.add(item);
                      } catch (IOException ignored) {
                      }
                  });
        }
        return list;
    }

    public static int restoreBackup(DatabaseManager db, Path backupDir, String fileName) throws Exception {
        if (fileName == null || fileName.contains("..") || fileName.contains("/") || fileName.contains("\\") || !fileName.endsWith(".sql")) {
            throw new IllegalArgumentException("非法的备份文件名");
        }
        Path file = backupDir.resolve(fileName).normalize();
        if (!file.startsWith(backupDir.normalize()) || !Files.exists(file)) {
            throw new IllegalArgumentException("备份文件不存在: " + fileName);
        }
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        return db.inTransaction(conn -> {
            int executed = 0;
            try (Statement stmt = conn.createStatement()) {
                for (String rawLine : lines) {
                    String line = rawLine.trim();
                    if (line.isEmpty() || line.startsWith("--")) {
                        continue;
                    }
                    if (line.endsWith(";")) {
                        line = line.substring(0, line.length() - 1);
                    }
                    stmt.execute(line);
                    executed++;
                }
            }
            return executed;
        });
    }

    private static String formatSqlLiteral(Object val) {
        if (val == null) {
            return "NULL";
        }
        if (val instanceof Number) {
            return val.toString();
        }
        if (val instanceof Boolean b) {
            return b ? "1" : "0";
        }
        String s = val.toString()
                .replace("\\", "\\\\")
                .replace("'", "''")
                .replace("\r", "\\r")
                .replace("\n", "\\n");
        return "'" + s + "'";
    }
}
