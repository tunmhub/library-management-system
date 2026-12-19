# 运行 JUnit 4 单元测试与集成测试套件（兼容纯 Windows MySQL 与 WSL 2 MySQL）
param([switch]$UseWsl)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot

& (Join-Path $PSScriptRoot "build.ps1")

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

if (-not $env:LIBRARY_DB_URL -and (-not $localOpen -or $UseWsl) -and (Get-Command wsl -ErrorAction SilentlyContinue)) {
    try {
        wsl -d Ubuntu -u root -- service mysql start | Out-Null
        $wslIp = (wsl -d Ubuntu -- bash -lc "hostname -I | awk '{print `$1}'").Trim().Split("`n")[-1].Trim()
        if ($wslIp -match '^\d+\.\d+\.\d+\.\d+$') {
            $dbUrl = "jdbc:mysql://${wslIp}:3306/library_db?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true"
            $dbUrlArg = "-Ddb.url=$dbUrl"
        }
    } catch {}
}

Push-Location $root
try {
    $jvmArgs = @("-Dfile.encoding=UTF-8", "-Xms128m", "-Xmx512m", "-XX:+UseG1GC")
    if ($dbUrlArg) { $jvmArgs += $dbUrlArg }
    $jvmArgs += @("-cp", "out\main;out\test;lib\*", "org.junit.runner.JUnitCore", "com.library.LibrarySystemTest")
    & java @jvmArgs
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
