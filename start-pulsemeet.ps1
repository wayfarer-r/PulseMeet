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
