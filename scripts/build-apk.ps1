# Builds the child Android app (runs unit tests first) and copies the APK to release\FamilyGuard-Child.apk.
. (Join-Path $PSScriptRoot 'common.ps1')

$AndroidDir = Join-Path $ProjectRoot 'apps\child-android'
$env:JAVA_HOME = Join-Path $ToolsDir 'jdk'
$env:ANDROID_HOME = Join-Path $ToolsDir 'android-sdk'
$env:GRADLE_USER_HOME = Join-Path $ToolsDir 'gradle-home'
$gradle = Join-Path $ToolsDir 'gradle\bin\gradle.bat'
if (-not (Test-Path $gradle)) { Fail "Gradle not found in $ToolsDir" }

Write-Step 'Running Android unit tests and building the APK (first time can take 10+ minutes)'
Push-Location $AndroidDir
try {
  & $gradle --no-daemon --console=plain ':app:testDebugUnitTest' ':app:assembleDebug'
  if ($LASTEXITCODE -ne 0) { Fail 'Android build failed' }
} finally { Pop-Location }

$apk = Join-Path $AndroidDir 'app\build\outputs\apk\debug\app-debug.apk'
$outDir = Join-Path $ProjectRoot 'release'
New-Item -ItemType Directory -Force $outDir | Out-Null
Copy-Item $apk (Join-Path $outDir 'FamilyGuard-Child.apk') -Force
Write-Ok "APK ready: release\FamilyGuard-Child.apk"
