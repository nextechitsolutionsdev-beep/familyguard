# End-to-end check: the Android app's real networking code talks to the running local server.
# Creates a throwaway parent + child, sets a rule, runs ServerContractTest, then verifies what the parent sees.
# Requires the server to be running (START-FamilyGuard.bat).
param([string]$Base = 'http://localhost:8080')
. (Join-Path $PSScriptRoot 'common.ps1')
$ErrorActionPreference = 'Stop'
$base = $Base

function Invoke-Api($method, $path, $body = $null, $token = $null) {
  $headers = @{}
  if ($token) { $headers['Authorization'] = "Bearer $token" }
  $args = @{ Method = $method; Uri = "$base$path"; Headers = $headers; ContentType = 'application/json' }
  if ($null -ne $body) { $args['Body'] = ($body | ConvertTo-Json -Depth 6) }
  return Invoke-RestMethod @args
}

Write-Step 'Creating a throwaway parent, child and pairing code'
$email = "contract-$([guid]::NewGuid().ToString('N').Substring(0,8))@familyguard.test"
$tokens = Invoke-Api POST '/v1/auth/register' @{ email = $email; password = 'ContractTest123'; displayName = 'Contract Test'; locale = 'en' }
$t = $tokens.accessToken
$me = Invoke-Api GET '/v1/me' $null $t
$child = Invoke-Api POST "/v1/families/$($me.families[0].id)/children" @{ name = 'Contract Kid'; timezone = 'Africa/Cairo'; consent = @{ accepted = $true; version = '2026-11-v1' } } $t
Invoke-Api PUT "/v1/children/$($child.id)/apps/com.zhiliaoapp.musically/rule" @{ action = 'block' } $t | Out-Null
Invoke-Api PUT "/v1/children/$($child.id)/web/settings" @{ adultFilter = $true; safeSearch = $true } $t | Out-Null
Invoke-Api POST "/v1/children/$($child.id)/web/rules" @{ domain = 'https://www.bad-site.com/page'; action = 'block' } $t | Out-Null
$code = (Invoke-Api POST "/v1/children/$($child.id)/pairing-codes" $null $t).code
Write-Ok "Pairing code $code"

Write-Step 'Running the Android ServerContractTest against the live server'
$env:JAVA_HOME = Join-Path $ToolsDir 'jdk'
$env:ANDROID_HOME = Join-Path $ToolsDir 'android-sdk'
$env:GRADLE_USER_HOME = Join-Path $ToolsDir 'gradle-home'
$env:FG_SERVER = $base
$env:FG_PAIRING_CODE = $code
$env:FG_EXPECT_BLOCKED = 'com.zhiliaoapp.musically'
$env:FG_EXPECT_WEB = '1'
Push-Location (Join-Path $ProjectRoot 'apps\child-android')
try {
  $ErrorActionPreference = 'Continue'
  & (Join-Path $ToolsDir 'gradle\bin\gradle.bat') --no-daemon --console=plain ':app:testDebugUnitTest' '--tests' 'com.familyguard.child.ServerContractTest' '--rerun-tasks' -q
  if ($LASTEXITCODE -ne 0) { Fail 'ServerContractTest failed' }
} finally { Pop-Location; Remove-Item Env:FG_SERVER, Env:FG_PAIRING_CODE, Env:FG_EXPECT_BLOCKED, Env:FG_EXPECT_WEB -ErrorAction SilentlyContinue }
$ErrorActionPreference = 'Stop'

$xml = [xml](Get-Content (Join-Path $ProjectRoot 'apps\child-android\app\build\test-results\testDebugUnitTest\TEST-com.familyguard.child.ServerContractTest.xml'))
$suite = $xml.testsuite
if ([int]$suite.skipped -gt 0) { Fail 'ServerContractTest was skipped (environment variables not passed)' }
Write-Ok "Android contract test: $($suite.tests) run, $($suite.failures) failures"

Write-Step 'Checking what the parent dashboard API now shows'
$devices = Invoke-Api GET "/v1/children/$($child.id)/devices" $null $t
$usage = Invoke-Api GET "/v1/children/$($child.id)/usage" $null $t
$notes = Invoke-Api GET '/v1/notifications' $null $t
if ($devices.Count -ne 1 -or -not $devices[0].online) { Fail 'device not shown as online' }
if ($usage.totals.screenSeconds -ne 1200) { Fail "unexpected screen time $($usage.totals.screenSeconds)" }
foreach ($type in @('quota_reached', 'device_rebooted', 'uninstall_protection_off')) {
  if (-not ($notes.items.type -contains $type)) { Fail "alert $type missing" }
}
if ($devices[0].battery.level -ne 57 -or -not $devices[0].uninstallProtection) { Fail 'battery / uninstall protection not recorded' }
$web = Invoke-Api GET "/v1/children/$($child.id)/web" $null $t
if (-not ($web.blockedToday | Where-Object { $_.domain -eq 'bad-site.com' -and $_.count -eq 3 })) { Fail 'blocked website attempts not recorded' }
Write-Ok "Website filter: rules delivered, blocked attempts recorded ($($web.blockedToday[0].domain) x$($web.blockedToday[0].count))"
Write-Ok "Battery $($devices[0].battery.level)%, uninstall protection $($devices[0].uninstallProtection)"
Write-Ok "Device online: $($devices[0].model); screen time today: $($usage.totals.screenSeconds)s; alerts: $($notes.items.type -join ', ')"
Write-Ok 'End-to-end device contract verified'
