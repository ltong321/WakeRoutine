#requires -Version 5.1
<#
Checks the three delivered debug APKs against dist/SHA256SUMS.txt with the
Android build-tools. This is a packaging check, not a runtime test.

Example (PowerShell 7 or Windows PowerShell 5.1, with JDK 17 on PATH):
    .\tools\verify-artifacts.ps1
    .\tools\verify-artifacts.ps1 -AndroidSdk "$env:ANDROID_HOME"
#>
[CmdletBinding()]
param(
    [string]$Dist = "",
    [string]$AndroidSdk = $env:ANDROID_HOME,
    [string]$BuildToolsVersion = "35.0.0"
)

$ErrorActionPreference = "Stop"
if (-not $Dist) {
    $projectRoot = Split-Path -Parent (Split-Path -Parent $PSCommandPath)
    $Dist = Join-Path $projectRoot "dist"
}
if (-not $AndroidSdk) {
    throw "AndroidSdk was not given. Pass -AndroidSdk or set ANDROID_HOME."
}
$distPath = (Resolve-Path -LiteralPath $Dist).Path
$buildTools = Join-Path $AndroidSdk "build-tools\$BuildToolsVersion"
foreach ($tool in @("aapt.exe", "apksigner.bat", "zipalign.exe")) {
    $path = Join-Path $buildTools $tool
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        throw "Missing build-tools file: $path"
    }
}

$sumsPath = Join-Path $distPath "SHA256SUMS.txt"
if (-not (Test-Path -LiteralPath $sumsPath -PathType Leaf)) {
    throw "Missing checksum manifest: $sumsPath"
}
$expectedHashes = @{}
foreach ($line in Get-Content -LiteralPath $sumsPath) {
    if ($line -match '^([0-9a-fA-F]{64})\s+\*?(.+\.apk)$') {
        $expectedHashes[$Matches[2]] = $Matches[1].ToLowerInvariant()
    }
}
if ($expectedHashes.Count -ne 3) {
    throw "Expected exactly three APK entries in $sumsPath, found $($expectedHashes.Count)."
}

foreach ($name in @($expectedHashes.Keys | Sort-Object)) {
    $apk = Join-Path $distPath $name
    if (-not (Test-Path -LiteralPath $apk -PathType Leaf)) {
        throw "Missing APK: $apk"
    }
    Write-Output "== $name =="
    $actualHash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actualHash -ne $expectedHashes[$name]) {
        throw "SHA-256 mismatch for $name (got $actualHash)"
    }
    Write-Output "sha256: $actualHash (matches SHA256SUMS.txt)"

    $badging = & (Join-Path $buildTools "aapt.exe") dump badging $apk
    if ($LASTEXITCODE -ne 0) { throw "aapt dump badging failed for $name" }
    $badging | Where-Object {
        $_ -match '^(package:|sdkVersion:|targetSdkVersion:|native-code:|application-label:|launchable-activity:)'
    } | ForEach-Object { Write-Output $_ }

    $permissions = & (Join-Path $buildTools "aapt.exe") dump permissions $apk
    if ($LASTEXITCODE -ne 0) { throw "aapt dump permissions failed for $name" }
    if ($permissions -match 'android\.permission\.INTERNET') {
        throw "Unexpected INTERNET permission in $name"
    }
    $permissions | Where-Object { $_ -match '^uses-permission:' } | ForEach-Object { Write-Output $_ }

    & (Join-Path $buildTools "zipalign.exe") -c -P 16 4 $apk
    if ($LASTEXITCODE -ne 0) { throw "zipalign check failed for $name" }
    Write-Output "zipalign: OK (4-byte alignment, 16 KiB .so alignment)"

    $signature = & (Join-Path $buildTools "apksigner.bat") verify --verbose --print-certs $apk 2>&1
    if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed for $name`n$signature" }
    $signature | Where-Object {
        $_ -match '^(Verifies$|Verified using v[23] scheme|Signer #1 certificate (DN|SHA-256 digest):)'
    } | ForEach-Object { Write-Output $_ }
    Write-Output ""
}

Write-Output "All three APK checks passed."
