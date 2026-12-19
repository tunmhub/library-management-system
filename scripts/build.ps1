# 编译项目主源码与测试源码（OpenJDK 25 + UTF-8）
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$outMain = Join-Path $root "out\main"
$outTest = Join-Path $root "out\test"
New-Item -ItemType Directory -Force -Path $outMain, $outTest | Out-Null

$mainFiles = Get-ChildItem -Path (Join-Path $root "src") -Filter "*.java" -Recurse | ForEach-Object { $_.FullName }
& javac -encoding UTF-8 -cp (Join-Path $root "lib\*") -d $outMain $mainFiles
if ($LASTEXITCODE -ne 0) { throw "主源码编译失败" }

$testFiles = Get-ChildItem -Path (Join-Path $root "test") -Filter "*.java" -Recurse | ForEach-Object { $_.FullName }
& javac -encoding UTF-8 -cp "$outMain;$root\lib\*" -d $outTest $testFiles
if ($LASTEXITCODE -ne 0) { throw "测试源码编译失败" }

Write-Host "[OK] 编译成功：主源码 $($mainFiles.Count) 个，测试源码 $($testFiles.Count) 个。" -ForegroundColor Green
