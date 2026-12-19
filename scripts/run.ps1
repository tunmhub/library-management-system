# 一键启动 WSL MySQL 8.0 保活并运行图书借阅管理系统 Web 服务
param(
    [int]$Port = 8088,
    [string]$MinHeap = "128m",
    [string]$MaxHeap = "512m"
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot

# 1. 确保已编译
if (-not (Test-Path (Join-Path $root "out\main\com\library\LibraryApplication.class"))) {
    & (Join-Path $PSScriptRoot "build.ps1")
}

# 2. 启动 WSL MySQL 8.0（若使用 WSL MySQL）并自动获取 WSL IP
$dbUrlArg = ""
try {
    wsl -d Ubuntu -u root -- service mysql start | Out-Null
    $wslIp = (wsl -d Ubuntu -- bash -lc "hostname -I | awk '{print `$1}'").Trim().Split("`n")[-1].Trim()
    if ($wslIp -match '^\d+\.\d+\.\d+\.\d+$') {
        $dbUrl = "jdbc:mysql://${wslIp}:3306/library_db?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true"
        $dbUrlArg = "-Ddb.url=$dbUrl"
        Write-Host "[INFO] 已连接 WSL MySQL: ${wslIp}:3306/library_db" -ForegroundColor Cyan
    }
} catch {
    Write-Host "[INFO] 使用 config.properties 默认数据库连接" -ForegroundColor Yellow
}

# 3. 以标准 JVM 参数启动 Web 服务
Push-Location $root
try {
    $jvmArgs = @(
        "-Dfile.encoding=UTF-8",
        "-Xms$MinHeap",
        "-Xmx$MaxHeap",
        "-XX:+UseG1GC",
        "-Dserver.port=$Port"
    )
    if ($dbUrlArg) { $jvmArgs += $dbUrlArg }
    $jvmArgs += @("-cp", "out\main;lib\*", "com.library.LibraryApplication")
    & java @jvmArgs
} finally {
    Pop-Location
}
