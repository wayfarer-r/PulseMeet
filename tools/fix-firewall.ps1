$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
$isAdmin = $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)

if (-not $isAdmin) {
    Write-Host '正在请求管理员权限以放行 PulseMeet 局域网/热点端口与程序防火墙规则...' -ForegroundColor Yellow
    $psExe = Join-Path $PSHOME 'powershell.exe'
    Start-Process -FilePath $psExe -Verb RunAs -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`"" -Wait
    exit 0
}

$toolsDir = $PSScriptRoot
$livekitExe = Join-Path $toolsDir 'livekit\livekit-server.exe'
$caddyExe = Join-Path $toolsDir 'caddy\caddy.exe'
$nodeExe = (Get-Command node -ErrorAction SilentlyContinue).Source
$javaExe = (Get-Command java -ErrorAction SilentlyContinue).Source

$ruleSpecs = @(
    @{ Name = 'PulseMeet-LiveKit-TCP'; Program = $livekitExe; Protocol = 'TCP' },
    @{ Name = 'PulseMeet-LiveKit-UDP'; Program = $livekitExe; Protocol = 'UDP' },
    @{ Name = 'PulseMeet-Node-TCP'; Program = $nodeExe; Protocol = 'TCP' },
    @{ Name = 'PulseMeet-Caddy-TCP'; Program = $caddyExe; Protocol = 'TCP' },
    @{ Name = 'PulseMeet-Java-TCP'; Program = $javaExe; Protocol = 'TCP' }
)

foreach ($spec in $ruleSpecs) {
    if ($spec.Program -and (Test-Path $spec.Program)) {
        Get-NetFirewallRule -DisplayName $spec.Name -ErrorAction SilentlyContinue | Remove-NetFirewallRule -ErrorAction SilentlyContinue
        New-NetFirewallRule -DisplayName $spec.Name `
            -Direction Inbound `
            -Action Allow `
            -Enabled True `
            -Profile Any `
            -Protocol $spec.Protocol `
            -Program $spec.Program `
            -EdgeTraversalPolicy Allow | Out-Null
        Write-Host "已放行程序规则 ($($spec.Protocol)/Any): $($spec.Name) -> $($spec.Program)" -ForegroundColor Green
    }
}

$portRules = @(
    @{ Name = 'PulseMeet-Ports-TCP'; Protocol = 'TCP'; Ports = @('3000', '7880', '7881', '8080', '8443') },
    @{ Name = 'PulseMeet-Media-UDP'; Protocol = 'UDP'; Ports = @('7882') }
)

foreach ($pr in $portRules) {
    Get-NetFirewallRule -DisplayName $pr.Name -ErrorAction SilentlyContinue | Remove-NetFirewallRule -ErrorAction SilentlyContinue
    New-NetFirewallRule -DisplayName $pr.Name `
        -Direction Inbound `
        -Action Allow `
        -Enabled True `
        -Profile Any `
        -Protocol $pr.Protocol `
        -LocalPort $pr.Ports `
        -EdgeTraversalPolicy Allow | Out-Null
    Write-Host "已放行端口规则 ($($pr.Protocol)/Any): $($pr.Ports -join ', ')" -ForegroundColor Green
}

Write-Host "`n全部 PulseMeet 防火墙规则已配置完成（涵盖 Public / Private / Domain）。按回车关闭窗口。" -ForegroundColor Cyan
Read-Host | Out-Null
