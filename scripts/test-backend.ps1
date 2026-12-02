# Runs all backend tests (unit + end-to-end against the local test database).
. (Join-Path $PSScriptRoot 'common.ps1')

Initialize-EnvFile
Start-LocalPostgres
if (-not (Test-Path (Join-Path $BackendDir 'node_modules'))) { Invoke-Npm $BackendDir @('install', '--no-fund', '--no-audit') }
$envMap = Read-EnvFile
$env:TEST_DATABASE_URL = $envMap['TEST_DATABASE_URL']
Write-Step "Running backend tests"
Invoke-Npm $BackendDir @('test', '--', '--colors')
Write-Ok "All backend tests passed"
