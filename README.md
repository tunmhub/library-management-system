# 图书借阅管理系统（Java Web · 原生 JDBC · MySQL 8.0）

> 《Java 程序设计》综合设计 3：大作业完整源码与可运行工程（零 Spring/POI/Jackson 框架依赖，支持 Windows 本机 MySQL 与 WSL 2 MySQL）。

## 环境要求
- **JDK**：17 及以上（推荐 OpenJDK / Oracle JDK 21 或 25）
- **数据库**：MySQL 8.0（字符集 `utf8mb4`）
- **浏览器**：Chrome / Edge 现代浏览器
- **第三方依赖**：已内置于 `lib/`（`mysql-connector-j-8.4.0.jar`、`junit-4.13.2.jar`、`hamcrest-core-1.3.jar`），无需安装 Maven/Gradle

## 首次初始化步骤
1. **创建数据库与专用账号**（在 MySQL 客户端中执行）：
   ```sql
   CREATE DATABASE IF NOT EXISTS library_db CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
   CREATE USER IF NOT EXISTS 'library'@'localhost' IDENTIFIED BY '请替换为你自己的密码';
   GRANT ALL PRIVILEGES ON library_db.* TO 'library'@'localhost';
   FLUSH PRIVILEGES;
   ```
2. **导入建表脚本与预置演示数据**：
   ```bash
   mysql -u library -p --default-character-set=utf8mb4 < sql/schema.sql
   mysql -u library -p --default-character-set=utf8mb4 < sql/seed.sql
   ```
3. **配置数据库连接**（二选一）：
   - **方式 A（推荐）**：复制 `config.properties.example` 为 `config.properties`，填写 `db.user` 和 `db.password`（该文件已被 `.gitignore` 忽略，不会被提交）；
   - **方式 B**：设置环境变量 `LIBRARY_DB_URL`、`LIBRARY_DB_USER`、`LIBRARY_DB_PASSWORD`。

## 编译、测试与运行
```powershell
# 1. 编译主源码（19 个类）与测试源码
pwsh -File .\scripts\build.ps1

# 2. 运行 JUnit 4 单元测试与集成测试（16/16 全绿，自动还原演示库）
pwsh -File .\scripts\test.ps1

# 3. 启动 Web 服务（默认 http://127.0.0.1:8088）
pwsh -File .\scripts\run.ps1
```
> **说明**：`run.ps1` 与 `test.ps1` 会优先连接本机 `127.0.0.1:3306`（纯 Windows MySQL）；若本机未监听且检测到 WSL 2 Ubuntu，会自动启动 WSL 中的 MySQL 并连接（也可用 `-UseWsl` 显式指定）。

## 默认演示账号
| 角色 | 账号 | 密码 | 权限说明 |
| --- | --- | --- | --- |
| 系统管理员 | `admin` | `admin123` | `ALL`（含权限配置、日志校验、备份恢复、JVM 监控） |
| 馆藏管理员 | `librarian` | `lib123456` | 受限 5 项业务权限（无权限修改/备份恢复/JVM 监控） |
| 普通读者 | `R2026001` ~ `R2026006` | `123456` | 馆藏检索（自动过滤损毁/丢失）、个人借阅与自助续借（`R2026005` 已冻结且无 `RENEW_SELF`） |

详细架构、数据库设计、JVM 参数、安全与并发加固记录、测试结果与 4 分钟录屏分镜见 [docs/handoff.md](docs/handoff.md)。
