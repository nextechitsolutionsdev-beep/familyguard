# One-time setup of the developer toolchain on a NEW Windows PC (called by SETUP-New-PC.bat).
# Downloads ONLY from official sources, verifies checksums where the vendor publishes them,
# and installs everything into C:\FamilyGuardTools (no spaces in the path: Android/PostgreSQL tools need that).
# Running this accepts the Android SDK license (https://developer.android.com/studio/terms) on your behalf.
# Safe to re-run: anything already installed is skipped.
. (Join-Path $PSScriptRoot 'common.ps1')
$ProgressPreference = 'SilentlyContinue'

$JdkUrl      = 'https://aka.ms/download-jdk/microsoft-jdk-21-windows-x64.zip'
$AndroidUrl  = 'https://dl.google.com/android/repository/commandlinetools-win-16111833_latest.zip'
$AndroidSha1 = '57d04f2d75eb8e8fffc5000a987e5de4b5a63e9d'
$GradleUrl   = 'https://services.gradle.org/distributions/gradle-8.11.1-bin.zip'
$PgUrl       = 'https://get.enterprisedb.com/postgresql/postgresql-17.7-1-windows-x64-binaries.zip'

Write-Host ''
Write-Host '  FamilyGuard - preparing this PC (first time only)' -ForegroundColor Cyan

# ---- prerequisites
if (-not (Get-Command node -ErrorAction SilentlyContinue)) {
  Fail 'Node.js is missing. Install the LTS version from https://nodejs.org (or run: winget install OpenJS.NodeJS.LTS), then run this again.'
}
Write-Ok "Node.js $(node --version)"
if (-not (Get-Command curl.exe -ErrorAction SilentlyContinue)) { Fail 'curl.exe not found (Windows 10 1803+ includes it).' }

$freeGb = [math]::Round((Get-PSDrive C).Free / 1GB, 1)
if ($freeGb -lt 6) { Fail "Only $freeGb GB free on C:. About 6 GB is needed. Free some space and run again." }
Write-Ok "$freeGb GB free on C:"

New-Item -ItemType Directory -Force $ToolsDir | Out-Null
$dl = Join-Path $ToolsDir 'downloads'
New-Item -ItemType Directory -Force $dl | Out-Null

function Get-File($url, $out) {
  Write-Host "    downloading $url"
  & curl.exe -fL --retry 3 -s -o $out $url
  if ($LASTEXITCODE -ne 0 -or -not (Test-Path $out)) { Fail "Download failed: $url" }
}
function Assert-Hash($file, $algo, $expected) {
  $actual = (Get-FileHash $file -Algorithm $algo).Hash.ToLower()
  if ($actual -ne $expected.ToLower()) { Fail "Checksum mismatch for $file (expected $expected, got $actual)" }
  Write-Ok "$algo checksum verified"
}

# ---- Java (Microsoft Build of OpenJDK 21)
if (-not (Test-Path "$ToolsDir\jdk\bin\java.exe")) {
  Write-Step 'Java 21'
  $zip = "$dl\jdk21.zip"
  Get-File $JdkUrl $zip
  $sha = (& curl.exe -fsL "$JdkUrl.sha256sum.txt").Split(' ')[0]
  Assert-Hash $zip 'SHA256' $sha
  Expand-Archive $zip -DestinationPath $ToolsDir -Force
  Get-ChildItem $ToolsDir -Directory -Filter 'jdk-21*' | Select-Object -First 1 | Rename-Item -NewName 'jdk'
}
Write-Ok 'Java ready'

# ---- Android SDK (command-line tools only, no Android Studio needed)
$sdk = "$ToolsDir\android-sdk"
if (-not (Test-Path "$sdk\cmdline-tools\latest\bin\sdkmanager.bat")) {
  Write-Step 'Android command-line tools'
  $zip = "$dl\cmdline-tools.zip"
  Get-File $AndroidUrl $zip
  Assert-Hash $zip 'SHA1' $AndroidSha1
  New-Item -ItemType Directory -Force "$sdk\cmdline-tools" | Out-Null
  Expand-Archive $zip -DestinationPath "$sdk\cmdline-tools" -Force
  Rename-Item "$sdk\cmdline-tools\cmdline-tools" 'latest'
}
if (-not (Test-Path "$sdk\platforms\android-35") -or -not (Test-Path "$sdk\build-tools\35.0.0")) {
  Write-Step 'Android platform 35 + build tools (accepting the Android SDK license)'
  $env:JAVA_HOME = "$ToolsDir\jdk"
  $sm = "$sdk\cmdline-tools\latest\bin\sdkmanager.bat"
  (1..30 | ForEach-Object { 'y' }) | & $sm "--sdk_root=$sdk" --licenses *> $null
  # A package file avoids cmd.exe splitting "platforms;android-35" at the semicolon.
  $pkgFile = "$ToolsDir\sdk-packages.txt"
  Set-Content $pkgFile "platform-tools`nplatforms;android-35`nbuild-tools;35.0.0" -Encoding ascii
  & $sm "--sdk_root=$sdk" "--package_file=$pkgFile" *> "$ToolsDir\sdk-install.log"
  if (-not (Test-Path "$sdk\platforms\android-35")) { Fail "Android SDK install failed (see $ToolsDir\sdk-install.log)" }
}
Write-Ok 'Android SDK ready'

# ---- Gradle
if (-not (Test-Path "$ToolsDir\gradle\bin\gradle.bat")) {
  Write-Step 'Gradle 8.11.1'
  $zip = "$dl\gradle.zip"
  Get-File $GradleUrl $zip
  Assert-Hash $zip 'SHA256' ((& curl.exe -fsL "$GradleUrl.sha256").Trim())
  Expand-Archive $zip -DestinationPath $ToolsDir -Force
  Rename-Item "$ToolsDir\gradle-8.11.1" 'gradle'
}
Write-Ok 'Gradle ready'

# ---- PostgreSQL (portable binaries, no Windows service, nothing installed system-wide)
if (-not (Test-Path "$PgBin\pg_ctl.exe")) {
  Write-Step 'PostgreSQL 17 (portable)'
  $zip = "$dl\postgres.zip"
  Get-File $PgUrl $zip
  Add-Type -AssemblyName System.IO.Compression.FileSystem
  $archive = [System.IO.Compression.ZipFile]::OpenRead($zip)
  try {
    foreach ($e in $archive.Entries) {
      # Skip pgAdmin / docs / StackBuilder: not needed, ~750 MB.
      if ($e.FullName -match '^pgsql/(pgAdmin 4|doc|StackBuilder|symbols|include)/' -or $e.Name -eq '') { continue }
      $target = Join-Path $ToolsDir ($e.FullName -replace '/', '\')
      New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
      [System.IO.Compression.ZipFileExtensions]::ExtractToFile($e, $target, $true)
    }
  } finally { $archive.Dispose() }
  if (-not (Test-Path "$PgBin\pg_ctl.exe")) { Fail 'PostgreSQL extraction failed' }
}
Write-Ok 'PostgreSQL ready'

Remove-Item $dl -Recurse -Force -ErrorAction SilentlyContinue

# ---- project dependencies
Write-Step 'Installing project libraries (npm)'
Invoke-Npm $BackendDir @('ci', '--no-fund', '--no-audit')
Invoke-Npm $DashboardDir @('ci', '--no-fund', '--no-audit')
Write-Ok 'Libraries installed'

Write-Host ''
Write-Host '  Setup finished. Next: double-click START-FamilyGuard.bat' -ForegroundColor Green
Write-Host ''
