# 项目交接与报告写作素材总览（`docs/handoff.md`）

> 本文档为《图书借阅管理系统》的单一事实源，供后续新对话直接起草《大作业方案报告》与《综合设计3：大作业》PDF 报告，以及指导 4 分钟演示视频录制。

---

## 1. 开发与运行环境（可直接写入报告第 2 节 / 第 5 节）
- **开发工具（IDE）**：Visual Studio Code + Extension Pack for Java + PowerShell 7
- **JDK 版本**：OpenJDK 25.0.4.1 LTS（Microsoft Build，64-Bit Server VM）
- **操作系统**：Windows 11（宿主机，运行 Java Web 服务与 Chrome 浏览器）+ WSL 2 Ubuntu 24.04（运行 MySQL 8.0.46）
- **数据库**：MySQL 8.0.46（`library_db`，字符集 `utf8mb4_unicode_ci`）
- **第三方依赖**：仅运行期 `mysql-connector-j-8.4.0.jar` + 测试期 `junit-4.13.2.jar` / `hamcrest-core-1.3.jar`，**零 Spring/POI/Jackson 等重型框架**
- **推荐 JVM 启动参数**：
  ```text
  -Dfile.encoding=UTF-8 -Xms128m -Xmx512m -XX:+UseG1GC
  ```
  - `-Dfile.encoding=UTF-8`：统一中文控制台、HTTP 响应体与 CSV/XLSX 导出编码；
  - `-Xms128m -Xmx512m`：设置初始堆 128 MB、最大堆 512 MB，适配普通 8 GB 办公 PC 单机部署；
  - `-XX:+UseG1GC`：启用低停顿 G1 垃圾收集器，保障 Web 请求响应时间稳定在毫秒级。

---

## 2. 系统三层架构与源码清单（共 19 个核心 Java 类 + 1 个 JUnit 测试类）
- **Web 表现层**（`com.library.web` + `web/`）：
  - `LibraryApplication`：主启动类，初始化 `HttpServer`、固定线程池 `Executors.newFixedThreadPool(16)`、`AlertScheduler` 后台预警线程与优雅停机钩子；
  - `ApiHandler`：RESTful API 统一路由、Bearer Token 鉴权、角色权限拦截、文件流上传/下载与全局异常转中文 JSON；
  - `StaticFileHandler`：单页前端静态资源服务（防目录穿越）；
  - `web/index.html`、`web/styles.css`、`web/app.js`：现代单页 Web 前端（基于 Google Stitch 方案 B `DESIGN.md` 极简现代 SaaS 设计规范，零外部 CDN 离线原生 CSS + 内联 SVG 实现，管理员端 & 普通读者端严格权限分离）。
- **业务逻辑层**（`com.library.service`）：
  - `AuthService`：登录校验、连续输错 3 次锁定 10 分钟、Token 会话、修改密码（>= 6 位）；
  - `LibraryService`：完整实现需求规格说明书 18 项功能，借书/还书/续借全部采用 JDBC 事务保障原子性；
  - `AlertScheduler`：`ScheduledExecutorService` 守护线程定期扫描逾期记录并同步滞纳金。
- **数据访问层**（`com.library.dao`）：
  - `UserDao`、`ReaderDao`、`BookDao`、`BorrowRecordDao`、`OperationLogDao`、`SettingsDao`，全部采用 `PreparedStatement` 防 SQL 注入。
- **核心工具与配置层**（`com.library.config` / `com.library.util` / `com.library.exception`）：
  - `AppConfig`（支持 `-D` > 环境变量 `LIBRARY_*` > `config.properties`）、`DatabaseManager`（**纯 JDK `Semaphore(16)` + `ArrayBlockingQueue` + 动态代理 `Connection` 轻量连接池**，硬上限 16 连接、空闲探活 `isValid(1)`、停机钩子释放；曾将跨 WSL 延迟从 258.1 s 降至 5.36 s）、`AppException`；
  - `PasswordUtil`（SHA-256 + 随机盐）、`JsonUtil`（零依赖 JSON 解析与序列化，含 `\uXXXX` 边界检查）、`ExcelUtil`（纯 JDK ZIP/XML 支持原生 `.xlsx` 数值单元格与 UTF-8 BOM `.csv` 导入导出，含 ZIP 解压 10 MB 防炸弹限制）、`BackupUtil`（纯 JDBC 全表 SQL 备份与事务恢复）。

---

## 3. 数据库 6 张表（修正原设计文档缺表与字段冲突）
1. `readers`：统一 **8 位唯一卡号** `CHAR(8)`（如 `R2026001`），含 `unpaid_fine` 未缴滞纳金与 `NORMAL/FROZEN` 状态；
2. `books`：统一 **10 位唯一编号** `CHAR(10)`（如 `BK20260001`），含 `publisher_contact`、`available_count`、`last_borrowed_at` 及 `AVAILABLE/BORROWED/DAMAGED/LOST` 状态；
3. `users`：账号、加盐密码哈希、角色 `ADMIN/READER`、细粒度 `permissions`、`failed_attempts`、`locked_until`；
4. `borrow_records`：补齐原设计文档缺失的核心关联表，外键关联 `readers` 与 `books`，含借期、应还日、归还日、续借次数、逾期天数、滞纳金；
5. `operation_logs`：管理员与核心操作加密留痕表，采用 **SHA-256 前序哈希链** 防篡改；
6. `system_settings`：动态报警点阈值与滞纳金/借期规则表。

---

## 4. 测试与实机验收记录
- **JUnit 4 自动化测试**（`test/com/library/LibrarySystemTest.java`）：**16/16 全绿通过（本机转发 `1.292 s`）**，`@BeforeClass` 自动快照、`@AfterClass` 自动还原数据库并清理临时备份，幂等无污染。
  - 覆盖：密码加盐校验、中文 JSON 往返与残缺 `\u` 拦截、原生 `.xlsx` 数值单元格与 `.csv` 往返、滞纳金计算、细粒度权限（`librarian` / `R2026005` 403 拦截）、改权/改密后旧 Token 立即吊销、读者 `?status=LOST/DAMAGED` 绕过拦截、HTTP `/api/admin/runtime` 鉴权与禁用 URL `?token=`、`R2026002` 未还逾期拦截、恢复图书库存扣除在借数、4 线程并发还书防重复计费、多人同借未填卡号拦截、批量导入行级异常隔离、`updateSettings` 边界校验与 `admin` 防禁用、连续 3 次输错锁定 10 分钟、哈希链完整性校验（含创世记录）+ 篡改检出 + 备份恢复一致性。
- **Chrome 实机高清截图**（均保存在 `docs/screenshots/`，1440×900 统一按方案 B 视觉体系重拍）：
  1. `01-login.png` — 浅色分栏登录页、密码显隐切换与演示账号快捷入口
  2. `02-admin-dashboard.png` — 管理员首页概览（4 项 KPI + 对称快捷借还 + 热门排行 + 三色预警摘要）
  3. `03-books-search.png` — 馆藏图书 6 维度检索与损毁/丢失台账
  4. `04-readers.png` — 读者档案、8 位卡号、编辑、挂失/解冻、滞纳金缴清与 Excel/CSV 导入
  5. `05-borrows.png` — 借阅记录台账、续借/归还、滞纳金核算器与 `.xlsx`/`.csv` 导出
  6. `06-alerts.png` — 报警点阈值动态配置与三色预警清单
  7. `07-admin-system.png` — SQL 备份/恢复、JVM 运行监控与用户访问权限设置
  8. `08-reader-portal.png` — 普通读者端（权限隔离视图 + 个人借书卡 + 自助续借）
  9. `09-audit-log-verify.png` — SHA-256 哈希链审计操作日志与一键完整性校验通过徽章

---

## 5. `< 4 分钟` 演示视频录屏分镜建议
- **0:00 - 0:45（环境与源码架构）**：VS Code 展示三层目录结构（`web` / `service` / `dao` / `util`），终端运行 `powershell -ExecutionPolicy Bypass -File .\scripts\test.ps1` 展示 16/16 JUnit 全绿，随后 `run.ps1` 展示 JVM 参数与启动日志。
- **0:45 - 1:30（登录安全与首屏快捷借还）**：Chrome 打开 `http://127.0.0.1:8088`，登录管理员 `admin`，展示首屏 KPI、快捷借书（演示欠费读者 `R2026003` 被拦截 + 正常读者 `R2026001` 成功借书）与快捷还书核销。
- **1:30 - 2:30（多维检索、读者管理与导出）**：演示 6 维度图书检索与损毁/丢失台账；读者开户自动生成 8 位卡号；借阅清单导出 `.xlsx` 与滞纳金核算器。
- **2:30 - 3:20（预警中心与系统安全）**：展示三类预警（到期/逾期/低库存）及阈值调整；展示「系统与安全管理」中的一键 SQL 备份、JVM 监控、权限配置与 SHA-256 哈希链操作日志。
- **3:20 - 3:50（普通读者端权限隔离）**：退出后登录读者 `R2026001`，展示隐藏管理菜单、自动过滤损毁/丢失图书以及自助续借 +30 天。
