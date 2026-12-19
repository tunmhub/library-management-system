# 图书借阅管理系统（Java Web · 原生 JDBC · MySQL 8.0）

> 《Java 程序设计》综合设计 3：大作业完整源码与可运行工程

## 快速运行
```powershell
# 1. 编译主源码与测试源码
pwsh -File .\scripts\build.ps1

# 2. 运行 JUnit 4 单元测试与 MySQL 集成测试（9/9 全绿）
pwsh -File .\scripts\test.ps1

# 3. 启动 Web 服务（默认 http://127.0.0.1:8088）
pwsh -File .\scripts\run.ps1
```

## 默认测试账号
| 角色 | 账号 | 密码 | 说明 |
| --- | --- | --- | --- |
| 系统管理员 | `admin` | `admin123` | 拥有全部管理、权限、备份与审计功能 |
| 馆藏管理员 | `librarian` | `lib123456` | 图书/读者/借阅/预警/报表管理 |
| 普通读者 | `R2026001` ~ `R2026006` | `123456` | 馆藏检索（自动过滤损毁/丢失）、个人借阅与自助续借 |

详细架构、数据库设计、JVM 参数、测试记录与 4 分钟录屏分镜见 [docs/handoff.md](docs/handoff.md)。
