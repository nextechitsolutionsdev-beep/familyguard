# Creates share\FamilyGuard-<date>.zip: the complete project for a teammate.
# Excludes things that are rebuilt automatically (node_modules, dist, build caches) and PRIVATE things
# (apps\backend\.env with your database password and secrets, logs, local SDK paths).
. (Join-Path $PSScriptRoot 'common.ps1')
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$excludeDirs = @('node_modules', 'dist', 'build', '.gradle', '.git', 'share', '.idea', '.kotlin', '.vscode')
$excludeFiles = @('.env', 'local.properties')
$excludeExt = @('.log')

$outDir = Join-Path $ProjectRoot 'share'
New-Item -ItemType Directory -Force $outDir | Out-Null
$zipPath = Join-Path $outDir ("FamilyGuard-{0}.zip" -f (Get-Date -Format 'yyyy-MM-dd'))
if (Test-Path $zipPath) { Remove-Item $zipPath -Force }

Write-Step 'Collecting files'
$files = Get-ChildItem $ProjectRoot -Recurse -File -Force | Where-Object {
  $rel = $_.FullName.Substring($ProjectRoot.Length + 1)
  $parts = $rel -split '\\'
  -not ($parts[0..($parts.Length - 2)] | Where-Object { $excludeDirs -contains $_ }) -and
  -not ($excludeFiles -contains $_.Name) -and
  -not ($excludeExt -contains $_.Extension)
}

# Safety net: never ship a real secrets file.
$leak = $files | Where-Object { $_.Name -eq '.env' }
if ($leak) { Fail "Refusing to package secrets: $($leak.FullName)" }

$zip = [System.IO.Compression.ZipFile]::Open($zipPath, 'Create')
try {
  foreach ($f in $files) {
    $rel = 'FamilyGuard/' + ($f.FullName.Substring($ProjectRoot.Length + 1) -replace '\\', '/')
    [void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $f.FullName, $rel, 'Optimal')
  }
} finally { $zip.Dispose() }

$mb = [math]::Round((Get-Item $zipPath).Length / 1MB, 1)
Write-Ok "$($files.Count) files -> $zipPath ($mb MB)"
Write-Host '    Send this ZIP to your teammate. They unzip it and double-click SETUP-New-PC.bat, then START-FamilyGuard.bat.' -ForegroundColor Green
