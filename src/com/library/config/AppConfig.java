package com.library.config;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 系统配置加载器：优先级为 JVM -D 系统属性 > 环境变量 > config.properties > 默认值。
 */
public final class AppConfig {
    private final Properties props = new Properties();
    private final Path baseDir;

    public AppConfig(Path baseDir) {
        this.baseDir = baseDir.toAbsolutePath().normalize();
        Path configFile = this.baseDir.resolve("config.properties");
        if (Files.exists(configFile)) {
            try (InputStreamReader reader = new InputStreamReader(
                    Files.newInputStream(configFile), StandardCharsets.UTF_8)) {
                props.load(reader);
            } catch (IOException e) {
                throw new IllegalStateException("无法读取配置文件: " + configFile, e);
            }
        }
    }

    public String get(String key, String defaultValue) {
        String sysVal = System.getProperty(key);
        if (sysVal != null && !sysVal.isBlank()) {
            return sysVal.trim();
        }
        String envKey = "LIBRARY_" + key.toUpperCase().replace('.', '_');
        String envVal = System.getenv(envKey);
        if (envVal != null && !envVal.isBlank()) {
            return envVal.trim();
        }
        String fileVal = props.getProperty(key);
        if (fileVal != null && !fileVal.isBlank()) {
            return fileVal.trim();
        }
        return defaultValue;
    }

    public int getInt(String key, int defaultValue) {
        String val = get(key, String.valueOf(defaultValue));
        try {
            return Integer.parseInt(val);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public Path getBaseDir() {
        return baseDir;
    }

    public String getServerHost() {
        return get("server.host", "127.0.0.1");
    }

    public int getServerPort() {
        return getInt("server.port", 8088);
    }

    public int getServerThreads() {
        return getInt("server.threads", 16);
    }

    public String getDbUrl() {
        return get("db.url",
                "jdbc:mysql://127.0.0.1:3306/library_db?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true");
    }

    public String getDbUser() {
        return get("db.user", "library");
    }

    public String getDbPassword() {
        String pwd = get("db.password", "");
        if (pwd.isBlank()) {
            throw new IllegalStateException("未配置数据库密码：请复制 config.properties.example 为 config.properties 并填写 db.password，或设置环境变量 LIBRARY_DB_PASSWORD");
        }
        return pwd;
    }

    public Path getWebRoot() {
        return baseDir.resolve(get("web.root", "web")).normalize();
    }

    public Path getBackupDir() {
        return baseDir.resolve(get("backup.dir", "backups")).normalize();
    }

    public int getAlertIntervalSeconds() {
        return getInt("scheduler.alert.interval.seconds", 300);
    }
}
