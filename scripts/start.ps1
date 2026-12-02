# FamilyGuard one-click start (called by START-FamilyGuard.bat).
# 1) creates secrets + local database on first run, 2) builds what is missing, 3) starts the server, 4) opens the dashboard.
param([switch]$Rebuild, [switch]$NoBrowser, [switch]$CheckOnly)
. (Join-Path $PSScriptRoot 'common.ps1')

Write-Host ''
Write-Host '  FamilyGuard - starting...' -ForegroundColor Cyan

if (-not (Get-Command node -ErrorAction SilentlyContinue)) { Fail 'Node.js is not installed. See docs\guides\INSTALL-AR.md' }

Initialize-EnvFile

# Is FamilyGuard already running?
#  - same version  -> just open the dashboard
#  - OLDER version (started before the latest update was built) -> stop it and start the new one
$port = (Read-EnvFile)['PORT']; if (-not $port) { $port = 8080 }
$running = $null
try { $running = Invoke-RestMethod -Uri "http://localhost:$port/health" -TimeoutSec 3 } catch { }
if ($running -and $running.status -eq 'ok' -and $running.database) {
  $owner = (Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1).OwningProcess
  $proc = if ($owner) { Get-CimInstance Win32_Process -Filter "ProcessId=$owner" } else { $null }
  $built = (Get-Item (Join-Path $BackendDir 'dist\main.js') -ErrorAction SilentlyContinue).LastWriteTime
  $stale = $Rebuild -or ($proc -and $built -and $proc.CreationDate -lt $built)
  if ($CheckOnly) {
    Write-Host "    running pid=$owner started=$($proc.CreationDate) build=$built stale=$stale"
    exit 0
  }
  if (-not $stale) {
    Write-Host ''
    Write-Host '  FamilyGuard is ALREADY running (latest version). Opening the dashboard...' -ForegroundColor Green
    if (-not $NoBrowser) { Start-Process "http://localhost:$port" }
    exit 0
  }
  if ($proc -and $proc.CommandLine -like '*main.js*') {
    Write-Step 'An older FamilyGuard is running - restarting it with the new version'
    Stop-Process -Id $owner -Force -Confirm:$false
    Start-Sleep -Seconds 2
    Write-Ok 'Old version stopped'
  }
} elseif ($CheckOnly) {
  Write-Host '    not running'
  exit 0
}

Start-LocalPostgres

Write-Step 'Preparing the server'
if (-not (Test-Path (Join-Path $BackendDir 'node_modules'))) { Invoke-Npm $BackendDir @('install', '--no-fund', '--no-audit') }
if ($Rebuild -or -not (Test-Path (Join-Path $BackendDir 'dist\main.js'))) { Invoke-Npm $BackendDir @('run', 'build') }
Write-Ok 'Server ready'

Write-Step 'Preparing the parent dashboard'
if (-not (Test-Path (Join-Path $DashboardDir 'node_modules'))) { Invoke-Npm $DashboardDir @('install', '--no-fund', '--no-audit') }
if ($Rebuild -or -not (Test-Path (Join-Path $DashboardDir 'dist\index.html'))) { Invoke-Npm $DashboardDir @('run', 'build') }
Write-Ok 'Dashboard ready'

Write-Host ''
Write-Host '  ==========================================================' -ForegroundColor Green
Write-Host "   Dashboard on this computer:  http://localhost:$port" -ForegroundColor Green
foreach ($ip in Get-LanAddresses) {
  Write-Host "   Address for the child's phone:  http://${ip}:$port" -ForegroundColor Green
}
Write-Host '   Keep this window OPEN. Closing it stops FamilyGuard.' -ForegroundColor Yellow
Write-Host '  ==========================================================' -ForegroundColor Green
Write-Host ''

if (-not $NoBrowser) {
  # Open the browser a few seconds later, once the server is listening.
  Start-Job -ScriptBlock { param($u) Start-Sleep -Seconds 4; Start-Process $u } -ArgumentList "http://localhost:$port" | Out-Null
}

Push-Location $BackendDir
try {
  & node dist\main.js
} finally {
  Pop-Location
}
