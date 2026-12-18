$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$toolsDir = $PSScriptRoot
$livekitDir = Join-Path $toolsDir 'livekit'
$livekitExe = Join-Path $livekitDir 'livekit-server.exe'
$generatedConfig = Join-Path $livekitDir 'livekit.generated.yaml'

if (-not (Test-Path $livekitExe)) {
    throw "未找到 livekit-server.exe: $livekitExe"
}

function Get-ActiveLanIpv4List {
    $candidates = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
        Where-Object {
            $_.IPAddress -notmatch '^127\.' -and
            $_.IPAddress -notmatch '^169\.254\.' -and
            $_.InterfaceAlias -notmatch 'Loopback|vEthernet|VMware|VirtualBox|WSL|Hyper-V|Bluetooth'
        } |
        Sort-Object {
            if ($_.InterfaceAlias -match 'WLAN|Wi-Fi') { 0 }
            elseif ($_.InterfaceAlias -match '以太网|Ethernet|RNDIS|Remote NDIS') { 1 }
            else { 2 }
        }, IPAddress
    if ($candidates) {
        return @($candidates | ForEach-Object { $_.IPAddress } | Select-Object -Unique)
    }
    return @()
}

function Write-LiveKitConfig([string]$lanIp, [string[]]$allLanIps) {
    $apiKey = if ($env:LIVEKIT_API_KEY) { $env:LIVEKIT_API_KEY } else { 'devkey' }
    $apiSecret = if ($env:LIVEKIT_API_SECRET) { $env:LIVEKIT_API_SECRET } else { 'secret' }

    $includeCidrs = @()
    foreach ($ip in $allLanIps) {
        if ($ip -and $ip -ne '127.0.0.1') {
            $includeCidrs += "      - ${ip}/32"
        }
    }
    $includeCidrs += '      - 127.0.0.1/32'
    $includeCidrsBlock = ($includeCidrs -join "`n")

    $yamlContent = @"
port: 7880
rtc:
  tcp_port: 7881
  udp_port: 7882
  node_ip: $lanIp
  use_ice_lite: true
  use_mdns: true
  enable_loopback_candidate: true
  allow_tcp_fallback: true
  stun_servers: []
  ips:
    includes:
$includeCidrsBlock
keys:
  ${apiKey}: ${apiSecret}
logging:
  level: info
"@

    [System.IO.File]::WriteAllText($generatedConfig, $yamlContent, [System.Text.UTF8Encoding]::new($false))
}

function Start-LiveKitManagedProcess {
    $p = Start-Process -FilePath $livekitExe `
        -WorkingDirectory $livekitDir `
        -ArgumentList @('--dev', '--config', $generatedConfig, '--bind', '0.0.0.0') `
        -NoNewWindow `
        -PassThru
    return $p
}

$activeIps = @(Get-ActiveLanIpv4List)
$lanIp = if ($activeIps.Count -gt 0) { $activeIps[0] } else { '127.0.0.1' }
$activeIpKey = ($activeIps -join ',')
Write-LiveKitConfig -lanIp $lanIp -allLanIps $activeIps

Write-Host '=====================================================' -ForegroundColor Cyan
Write-Host ' PulseMeet LiveKit 媒体转发服务 (SFU · 网络切换自动热重载)' -ForegroundColor Cyan
Write-Host " 探测到本机局域网 IP : $lanIp (全部活动网卡: $(if ($activeIpKey) { $activeIpKey } else { '127.0.0.1' }))" -ForegroundColor Green
Write-Host ' 信令端口 (WS/HTTP) : 7880' -ForegroundColor Yellow
Write-Host ' 媒体端口 (TCP/UDP) : 7881/TCP, 7882/UDP' -ForegroundColor Yellow
Write-Host '=====================================================' -ForegroundColor Cyan

$childProc = $null
try {
    $childProc = Start-LiveKitManagedProcess
    while ($true) {
        Start-Sleep -Seconds 3
        $newIps = @(Get-ActiveLanIpv4List)
        $newIp = if ($newIps.Count -gt 0) { $newIps[0] } else { '127.0.0.1' }
        $newKey = ($newIps -join ',')

        if ($newKey -ne $activeIpKey) {
            Write-Host "[$(Get-Date -Format 'HH:mm:ss')] 检测到局域网/热点 IP 变化: [$activeIpKey] -> [$newKey]，正在热重载 LiveKit..." -ForegroundColor Yellow
            $activeIps = $newIps
            $lanIp = $newIp
            $activeIpKey = $newKey
            if ($childProc -and -not $childProc.HasExited) {
                Stop-Process -Id $childProc.Id -Force -ErrorAction SilentlyContinue
                Start-Sleep -Milliseconds 400
            }
            Write-LiveKitConfig -lanIp $lanIp -allLanIps $activeIps
            $childProc = Start-LiveKitManagedProcess
            Write-Host "[$(Get-Date -Format 'HH:mm:ss')] LiveKit 已重新绑定到新 IP: $lanIp" -ForegroundColor Green
            continue
        }

        if (-not $childProc -or $childProc.HasExited) {
            Write-Host "[$(Get-Date -Format 'HH:mm:ss')] LiveKit 进程已退出，正在重新拉起 (IP: $lanIp)..." -ForegroundColor Yellow
            Write-LiveKitConfig -lanIp $lanIp -allLanIps $activeIps
            $childProc = Start-LiveKitManagedProcess
        }
    }
} finally {
    if ($childProc -and -not $childProc.HasExited) {
        Stop-Process -Id $childProc.Id -Force -ErrorAction SilentlyContinue
    }
}
