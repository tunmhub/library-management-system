# 一键运行图书借阅管理系统（兼容纯 Windows MySQL 与 WSL 2 MySQL）
param(
    [int]$Port = 8088,
    [string]$MinHeap = "128m",
    [string]$MaxHeap = "512m",
    [switch]$UseWsl
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot

# 1. 确保已编译
if (-not (Test-Path (Join-Path $root "out\main\com\library\LibraryApplication.class"))) {
    & (Join-Path $PSScriptRoot "build.ps1")
}

# 2. 解析数据库连接：优先环境变量 / 本机 127.0.0.1:3306，其次回退 WSL 2 Ubuntu MySQL
$dbUrlArg = ""
$localOpen = $false
if (-not $UseWsl -and -not $env:LIBRARY_DB_URL) {
    try {
        $tcp = New-Object System.Net.Sockets.TcpClient
        $ar = $tcp.BeginConnect("127.0.0.1", 3306, $null, $null)
        if ($ar.AsyncWaitHandle.WaitOne(400, $false) -and $tcp.Connected) {
            $localOpen = $true
        }
        $tcp.Close()
    } catch {}
}

if ($env:LIBRARY_DB_URL) {
    Write-Host "[INFO] 使用环境变量 LIBRARY_DB_URL" -ForegroundColor Cyan
} elseif ($localOpen -and -not $UseWsl) {
    Write-Host "[INFO] 检测到本机 127.0.0.1:3306 已监听，使用 config.properties 配置" -ForegroundColor Cyan
} elseif (Get-Command wsl -ErrorAction SilentlyContinue) {
    try {
        wsl -d Ubuntu -u root -- service mysql start | Out-Null
        $wslIp = (wsl -d Ubuntu -- bash -lc "hostname -I | awk '{print `$1}'").Trim().Split("`n")[-1].Trim()
        if ($wslIp -match '^\d+\.\d+\.\d+\.\d+$') {
            $dbUrl = "jdbc:mysql://${wslIp}:3306/library_db?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true"
            $dbUrlArg = "-Ddb.url=$dbUrl"
            Write-Host "[INFO] 已自动连接 WSL MySQL: ${wslIp}:3306/library_db" -ForegroundColor Cyan
        }
    } catch {
        Write-Host "[WARN] WSL MySQL 启动失败，回退使用 config.properties 默认配置" -ForegroundColor Yellow
    }
} else {
    Write-Host "[INFO] 使用 config.properties 默认数据库连接" -ForegroundColor Cyan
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
