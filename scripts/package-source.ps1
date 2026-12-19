# 一键打包学习通「大作业源码」提交包：学号+姓名+源码.zip（已自动排除含真实密码的 config.properties、out、backups）
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$parentDir = Split-Path -Parent $root
$zipPath = Join-Path $parentDir "240405312+吴潇远+源码.zip"
$stage = Join-Path $env:TEMP "library-system-stage"

if (Test-Path $stage) { Remove-Item $stage -Recurse -Force }
New-Item -ItemType Directory -Force -Path $stage | Out-Null

foreach ($item in @("src", "test", "web", "sql", "lib", "scripts", "docs", "config.properties.example", ".gitignore", "README.md")) {
    $srcPath = Join-Path $root $item
    if (Test-Path $srcPath) {
        Copy-Item -Path $srcPath -Destination (Join-Path $stage $item) -Recurse -Force
    }
}

if (Test-Path $zipPath) { Remove-Item $zipPath -Force }
Compress-Archive -Path (Join-Path $stage "*") -DestinationPath $zipPath -CompressionLevel Optimal
Remove-Item $stage -Recurse -Force

Write-Host "[OK] 脱敏源码提交包已生成：$zipPath" -ForegroundColor Green
Get-Item $zipPath | Select-Object FullName, Length
