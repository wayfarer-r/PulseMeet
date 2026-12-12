# PulseMeet AI 后端一键启动脚本
# 1. 局部切换至 JDK 17（不影响系统全局 JAVA_HOME）
# 2. 采用 package + java -jar 相对路径启动，彻底规避 Windows 中文路径下 spring-boot:run 编码找不到主类问题
$ErrorActionPreference = "Stop"

$env:JAVA_HOME = "D:\JDK\jdk-17.0.12"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

Write-Host "使用 JDK 17 启动 PulseMeet AI 后端..." -ForegroundColor Cyan
java -version

Set-Location $PSScriptRoot
Write-Host "正在编译并打包可执行 JAR..." -ForegroundColor Cyan
mvn -q -DskipTests package

if ($LASTEXITCODE -ne 0) {
    Write-Host "Maven 打包失败，请检查上方编译日志。" -ForegroundColor Red
    exit $LASTEXITCODE
}

Write-Host "正在启动 Spring Boot 服务 (http://localhost:8080)..." -ForegroundColor Green
& "$env:JAVA_HOME\bin\java.exe" "-Dfile.encoding=UTF-8" "-jar" "target\pulsemeet-backend-1.0.0.jar"
