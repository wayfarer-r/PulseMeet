# PulseMeet AI 后端快捷启动脚本（局部切换至 JDK 17，不影响系统全局 JAVA_HOME）
$env:JAVA_HOME = "D:\JDK\jdk-17.0.12"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"

Write-Host "使用 JDK:" -ForegroundColor Cyan
java -version

Set-Location $PSScriptRoot
mvn spring-boot:run
