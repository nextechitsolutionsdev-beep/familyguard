# Shared helpers for FamilyGuard scripts (Windows PowerShell 5.1+).
# Tools live in C:\FamilyGuardTools (no spaces in the path: Android/PostgreSQL tools break on spaces).

# Native tools write progress to stderr; we check $LASTEXITCODE instead of failing on stderr.
$ErrorActionPreference = 'Continue'
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$ToolsDir    = 'C:\FamilyGuardTools'
$PgBin       = Join-Path $ToolsDir 'pgsql\bin'
$PgData      = Join-Path $ToolsDir 'pgdata'
$PgLog       = Join-Path $ToolsDir 'postgres.log'
$PgPort      = 5433
$BackendDir  = Join-Path $ProjectRoot 'apps\backend'
$DashboardDir = Join-Path $ProjectRoot 'apps\dashboard'
$EnvFile     = Join-Path $BackendDir '.env'

function Write-Step($msg) { Write-Host "`n==> $msg" -ForegroundColor Cyan }
function Write-Ok($msg)   { Write-Host "    [OK] $msg" -ForegroundColor Green }
function Write-Warn2($msg){ Write-Host "    [!] $msg" -ForegroundColor Yellow }
function Fail($msg) {
  Write-Host "`n    [ERROR] $msg" -ForegroundColor Red
  Write-Host "    See docs\guides\TROUBLESHOOTING-AR.md" -ForegroundColor Red
  throw $msg
}

function New-RandomSecret([int]$bytes = 32) {
  $buf = New-Object byte[] $bytes
  [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($buf)
  return ([Convert]::ToBase64String($buf) -replace '[+/=]', '')
}

function Read-EnvFile {
  $map = @{}
  if (Test-Path $EnvFile) {
    foreach ($line in Get-Content $EnvFile) {
      if ($line -match '^\s*([A-Z_]+)\s*=\s*(.*)$') { $map[$Matches[1]] = $Matches[2] }
    }
  }
  return $map
}

# Creates apps\backend\.env with random secrets the first time.
function Initialize-EnvFile {
  if (Test-Path $EnvFile) { Write-Ok ".env exists"; return }
  $dbPass = New-RandomSecret 18
  $jwt = New-RandomSecret 48
  $content = @"
# Generated automatically by scripts\start.ps1 on $(Get-Date -Format s). Keep this file private.
NODE_ENV=development
HOST=0.0.0.0
PORT=8080
DATABASE_URL=postgres://familyguard:$dbPass@127.0.0.1:$PgPort/familyguard
TEST_DATABASE_URL=postgres://familyguard:$dbPass@127.0.0.1:$PgPort/familyguard_test
DB_PASSWORD=$dbPass
JWT_SECRET=$jwt
DASHBOARD_DIR=../dashboard/dist
DOWNLOADS_DIR=../../release
DEVICE_OFFLINE_MINUTES=30
"@
  Set-Content -Path $EnvFile -Value $content -Encoding ascii
  Write-Ok "Created apps\backend\.env with new random secrets"
}

function Test-PgRunning {
  & "$PgBin\pg_ctl.exe" status -D $PgData *> $null
  return ($LASTEXITCODE -eq 0)
}

# Creates the local database cluster once, then starts PostgreSQL if it is not running.
function Start-LocalPostgres {
  if (-not (Test-Path "$PgBin\pg_ctl.exe")) { Fail "PostgreSQL not found in $PgBin" }
  $envMap = Read-EnvFile
  if (-not (Test-Path (Join-Path $PgData 'PG_VERSION'))) {
    Write-Step "Creating the local database (first run only)"
    $pwFile = Join-Path $env:TEMP "fg-pw-$([guid]::NewGuid()).txt"
    Set-Content -Path $pwFile -Value $envMap['DB_PASSWORD'] -Encoding ascii -NoNewline
    try {
      & "$PgBin\initdb.exe" -D $PgData -U familyguard --auth=scram-sha-256 --pwfile=$pwFile -E UTF8 --locale=C *> (Join-Path $ToolsDir 'initdb.log')
      if ($LASTEXITCODE -ne 0) { Fail "initdb failed (see $ToolsDir\initdb.log)" }
    } finally { Remove-Item $pwFile -ErrorAction SilentlyContinue }
    # Listen only on this computer; the API (not the database) is what phones talk to.
    Add-Content (Join-Path $PgData 'postgresql.conf') "`nport = $PgPort`nlisten_addresses = '127.0.0.1'`n"
    Write-Ok "Database cluster created in $PgData"
  }
  if (Test-PgRunning) {
    Write-Ok "Database already running"
  } else {
    Write-Step "Starting the database"
    # Start-Process (not '&' with redirection): the server process would otherwise keep our
    # output pipe open and the script would hang forever.
    Start-Process -FilePath "$PgBin\pg_ctl.exe" -ArgumentList @('start', '-D', "`"$PgData`"", '-l', "`"$PgLog`"") -WindowStyle Hidden | Out-Null
    $ready = $false
    for ($i = 0; $i -lt 60; $i++) {
      Start-Sleep -Milliseconds 500
      & "$PgBin\pg_isready.exe" -h 127.0.0.1 -p $PgPort *> $null
      if ($LASTEXITCODE -eq 0) { $ready = $true; break }
    }
    if (-not $ready) { Fail "PostgreSQL did not start (see $PgLog)" }
    Write-Ok "Database running on port $PgPort"
  }
  $env:PGPASSWORD = $envMap['DB_PASSWORD']
  foreach ($db in @('familyguard', 'familyguard_test')) {
    $exists = & "$PgBin\psql.exe" -h 127.0.0.1 -p $PgPort -U familyguard -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname='$db'"
    if ($exists -ne '1') {
      & "$PgBin\createdb.exe" -h 127.0.0.1 -p $PgPort -U familyguard $db
      if ($LASTEXITCODE -ne 0) { Fail "Could not create database $db" }
      Write-Ok "Created database $db"
    }
  }
  Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue
}

function Stop-LocalPostgres {
  if (Test-PgRunning) { & "$PgBin\pg_ctl.exe" stop -D $PgData -m fast *> $null; Write-Ok "Database stopped" }
}

function Invoke-Npm([string]$dir, [string[]]$npmArgs) {
  Push-Location $dir
  try {
    & npm.cmd @npmArgs
    if ($LASTEXITCODE -ne 0) { Fail "npm $($npmArgs -join ' ') failed in $dir" }
  } finally { Pop-Location }
}

function Get-LanAddresses {
  Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
    Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' -and $_.PrefixOrigin -ne 'WellKnown' -and $_.AddressState -eq 'Preferred' -and $_.InterfaceAlias -notmatch 'vEthernet|VirtualBox|VMware|WSL|Loopback' } |
    Select-Object -ExpandProperty IPAddress
}
