$ErrorActionPreference = 'Stop'

$repoRoot = $PSScriptRoot
$backendScript = Join-Path $repoRoot 'backend\start-backend.ps1'
$frontendDir = Join-Path $repoRoot 'frontend'
$viteCommand = Join-Path $frontendDir 'node_modules\.bin\vite.cmd'
$frontendUrl = 'http://localhost:3000'

foreach ($requiredPath in @($backendScript, (Join-Path $frontendDir 'package.json'))) {
    if (-not (Test-Path $requiredPath)) {
        throw "Required project file not found: $requiredPath"
    }
}

foreach ($commandName in @('java', 'mvn', 'node', 'pnpm')) {
    if (-not (Get-Command $commandName -ErrorAction SilentlyContinue)) {
        throw "Required command '$commandName' was not found. Install it and add it to PATH."
    }
}

$nodeVersion = (& node --version).Trim()
if ($LASTEXITCODE -ne 0 -or $nodeVersion -notmatch '^v(\d+)\.') {
    throw "Unable to determine Node.js version."
}
if ([int]$Matches[1] -lt 18) {
    throw "PulseMeet requires Node.js 18 or newer. Found $nodeVersion."
}

if (-not (Test-Path $viteCommand)) {
    Write-Host 'Installing frontend dependencies from pnpm-lock.yaml...' -ForegroundColor Cyan
    Push-Location $frontendDir
    try {
        & pnpm install --frozen-lockfile
        if ($LASTEXITCODE -ne 0) {
            throw 'Frontend dependency installation failed.'
        }
    } finally {
        Pop-Location
    }
}

$powershellExe = Join-Path $PSHOME 'powershell.exe'
$livekitScript = Join-Path $repoRoot 'tools\start-livekit.ps1'
$livekitExe = Join-Path $repoRoot 'tools\livekit\livekit-server.exe'

$generatedYaml = Join-Path $repoRoot 'tools\livekit\livekit.generated.yaml'
$currentLanIp = (
    Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
        Where-Object {
            $_.IPAddress -notmatch '^127\.' -and
            $_.IPAddress -notmatch '^169\.254\.' -and
            $_.InterfaceAlias -notmatch 'Loopback|vEthernet|VMware|VirtualBox|WSL|Hyper-V|Bluetooth'
        } |
        Sort-Object {
            if ($_.InterfaceAlias -match 'WLAN|Wi-Fi') { 0 }
            elseif ($_.InterfaceAlias -match '以太网|Ethernet|RNDIS|Remote NDIS') { 1 }
            else { 2 }
        } |
        Select-Object -First 1
).IPAddress
if (-not $currentLanIp) { $currentLanIp = '127.0.0.1' }

if ((Test-Path $livekitScript) -and (Test-Path $livekitExe)) {
    $livekitBusy = $false
    try {
        $probeClient = New-Object System.Net.Sockets.TcpClient
        $async = $probeClient.BeginConnect('127.0.0.1', 7880, $null, $null)
        if ($async.AsyncWaitHandle.WaitOne(400, $false)) {
            $probeClient.EndConnect($async)
            $livekitBusy = $true
        }
        $probeClient.Close()
    } catch {
        $livekitBusy = $false
    }

    if ($livekitBusy) {
        $yamlMatched = $false
        if (Test-Path $generatedYaml) {
            $yamlRaw = Get-Content $generatedYaml -Raw -ErrorAction SilentlyContinue
            if ($yamlRaw -match ("node_ip:\s*" + [regex]::Escape($currentLanIp) + "\b") -and $yamlRaw -match 'use_mdns:\s*true' -and $yamlRaw -match 'ips:') {
                $yamlMatched = $true
            }
        }
        if (-not $yamlMatched) {
            Write-Host "Detected stale LiveKit IP config (current LAN IP: $currentLanIp); restarting LiveKit..." -ForegroundColor Yellow
            Get-Process -Name 'livekit-server' -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
            Start-Sleep -Milliseconds 500
            $livekitBusy = $false
        }
    }

    if (-not $livekitBusy) {
        $livekitArguments = '-NoLogo -NoProfile -NoExit -ExecutionPolicy Bypass -File "' + $livekitScript + '"'
        Start-Process -FilePath $powershellExe -WorkingDirectory $repoRoot -ArgumentList $livekitArguments
    } else {
        Write-Host "LiveKit Server (7880) is already running with matching LAN IP ($currentLanIp)." -ForegroundColor Green
    }
} else {
    Write-Warning 'tools\livekit\livekit-server.exe not found; live multi-party meetings will run in local-record fallback mode.'
}

$privateProfiles = Get-NetConnectionProfile -ErrorAction SilentlyContinue | Where-Object { $_.NetworkCategory -eq 'Private' }
if ($privateProfiles) {
    $hasPrivateLiveKit = Get-NetFirewallRule -Enabled True -ErrorAction SilentlyContinue |
        Where-Object { ($_.DisplayName -match 'livekit|PulseMeet-LiveKit') -and ($_.Profile -match 'Private|Any') -and ($_.Action -eq 'Allow') }
    if (-not $hasPrivateLiveKit) {
        Write-Warning 'Active network is Private and Windows Firewall has no Private/Any rule for LiveKit. Run as Admin: powershell -ExecutionPolicy Bypass -File tools\fix-firewall.ps1'
    }
}

$backendArguments = '-NoLogo -NoProfile -NoExit -ExecutionPolicy Bypass -File "' + $backendScript + '"'
$frontendArguments = '-NoLogo -NoProfile -NoExit -ExecutionPolicy Bypass -Command "pnpm dev"'

Start-Process -FilePath $powershellExe -WorkingDirectory $repoRoot -ArgumentList $backendArguments
Start-Process -FilePath $powershellExe -WorkingDirectory $frontendDir -ArgumentList $frontendArguments

Write-Host 'Starting PulseMeet backend and frontend...' -ForegroundColor Cyan
Write-Host 'The backend requires MySQL 8 with the pulse_meet schema initialized.' -ForegroundColor Yellow
Write-Host 'Configure database credentials in backend\src\main\resources\application-local.yml or environment variables.' -ForegroundColor Yellow

$frontendReady = $false
for ($attempt = 0; $attempt -lt 30; $attempt++) {
    try {
        $response = Invoke-WebRequest -UseBasicParsing -Uri $frontendUrl -TimeoutSec 2
        if ($response.StatusCode -eq 200 -and $response.Content -match '<title>PulseMeet AI') {
            $frontendReady = $true
            break
        }
    } catch {
        Start-Sleep -Seconds 2
    }
}

if ($frontendReady) {
    Start-Process $frontendUrl
    Write-Host "PulseMeet is available at $frontendUrl" -ForegroundColor Green
} else {
    Write-Warning "Frontend did not respond at $frontendUrl yet. Check the PulseMeet Frontend window."
}
