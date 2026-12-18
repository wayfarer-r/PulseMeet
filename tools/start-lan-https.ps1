$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$toolsDir = $PSScriptRoot
$caddyDir = Join-Path $toolsDir 'caddy'
$caddyExe = Join-Path $caddyDir 'caddy.exe'
$generatedCaddyfile = Join-Path $caddyDir 'Caddyfile.generated'

if (-not (Test-Path $caddyExe)) {
    throw "未找到 caddy.exe: $caddyExe"
}

$candidates = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
    Where-Object {
        $_.IPAddress -notmatch '^127\.' -and
        $_.IPAddress -notmatch '^169\.254\.' -and
        $_.InterfaceAlias -notmatch 'Loopback|vEthernet|VMware|VirtualBox|WSL|Hyper-V|Bluetooth'
    } |
    Sort-Object {
        if ($_.InterfaceAlias -match 'WLAN|Wi-Fi') { 0 }
        elseif ($_.InterfaceAlias -match '以太网|Ethernet') { 1 }
        else { 2 }
    }

$lanIp = if ($candidates) { ($candidates | Select-Object -First 1).IPAddress } else { '127.0.0.1' }

$caddyConfig = @"
https://${lanIp}:8443 {
    tls internal
    handle /api/* {
        reverse_proxy 127.0.0.1:8080
    }
    handle /rtc* {
        reverse_proxy 127.0.0.1:7880
    }
    handle {
        reverse_proxy 127.0.0.1:3000
    }
}
"@

[System.IO.File]::WriteAllText($generatedCaddyfile, $caddyConfig, [System.Text.UTF8Encoding]::new($false))

Write-Host "=====================================================" -ForegroundColor Cyan
Write-Host " PulseMeet 局域网 HTTPS 统一反代 (Caddy)" -ForegroundColor Cyan
Write-Host " 参会安全访问入口 : https://${lanIp}:8443" -ForegroundColor Green
Write-Host " 首次打开浏览器提示自签证书时，点「高级 -> 继续前往」即可" -ForegroundColor Yellow
Write-Host "=====================================================" -ForegroundColor Cyan

Push-Location $caddyDir
try {
    & $caddyExe run --config $generatedCaddyfile --adapter caddyfile
} finally {
    Pop-Location
}
