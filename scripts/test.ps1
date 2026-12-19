# 运行 JUnit 4 单元测试与 MySQL 集成测试套件
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot

& (Join-Path $PSScriptRoot "build.ps1")

wsl -d Ubuntu -u root -- service mysql start | Out-Null
$wslIp = (wsl -d Ubuntu -- bash -lc "hostname -I | awk '{print `$1}'").Trim().Split("`n")[-1].Trim()
$dbUrl = "jdbc:mysql://${wslIp}:3306/library_db?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true"

Push-Location $root
try {
    & java "-Dfile.encoding=UTF-8" "-Ddb.url=$dbUrl" -Xms128m -Xmx512m -XX:+UseG1GC `
        -cp "out\main;out\test;lib\*" org.junit.runner.JUnitCore com.library.LibrarySystemTest
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
