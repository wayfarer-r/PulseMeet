# PulseMeet AI 后端一键启动脚本
# 使用当前终端配置的 JDK 17+，不修改系统级环境变量。
# 采用 package + java -jar 启动，规避 Windows 中文路径下的 classpath 编码问题。
$ErrorActionPreference = "Stop"

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$javaExe = if ($env:JAVA_HOME) {
    Join-Path $env:JAVA_HOME "bin\java.exe"
} else {
    (Get-Command java -ErrorAction Stop).Source
}

if (-not (Test-Path $javaExe)) {
    throw "找不到 Java：$javaExe。请安装 JDK 17+ 并配置 JAVA_HOME 或 PATH。"
}

$previousErrorActionPreference = $ErrorActionPreference
try {
    $ErrorActionPreference = "Continue"
    $javaVersionOutput = & $javaExe -version 2>&1
} finally {
    $ErrorActionPreference = $previousErrorActionPreference
}
$versionLine = $javaVersionOutput | Where-Object { $_ -match 'version "([^"]+)"' } | Select-Object -First 1
if (-not $versionLine -or $versionLine -notmatch 'version "([^"]+)"') {
    throw "无法读取 Java 版本，请确认已安装 JDK 17+。"
}

$version = $Matches[1]
if ($version -match '^1\.(\d+)') {
    $javaMajorVersion = [int]$Matches[1]
} elseif ($version -match '^(\d+)') {
    $javaMajorVersion = [int]$Matches[1]
} else {
    throw "无法识别 Java 版本：$version"
}

if ($javaMajorVersion -lt 17) {
    throw "PulseMeet 需要 JDK 17 或更高版本，当前版本为 $version。"
}

Write-Host "使用 Java $version 启动 PulseMeet AI 后端..." -ForegroundColor Cyan
Write-Host ($javaVersionOutput -join [Environment]::NewLine)

if (-not (Get-Command mvn -ErrorAction SilentlyContinue)) {
    throw "找不到 Maven。请安装 Maven 3.8+ 并将 mvn 加入 PATH。"
}

Push-Location $PSScriptRoot
try {
Write-Host "正在编译并打包可执行 JAR..." -ForegroundColor Cyan
mvn -q -DskipTests package

if ($LASTEXITCODE -ne 0) {
    throw "Maven 打包失败，请检查上方编译日志。"
}

Write-Host "正在启动 Spring Boot 服务 (http://localhost:8080)..." -ForegroundColor Green
& $javaExe "-Dfile.encoding=UTF-8" "-Djava.net.preferIPv4Stack=true" "-Djava.net.useSystemProxies=true" "-jar" "target\pulsemeet-backend-1.0.0.jar"
} finally {
    Pop-Location
}
