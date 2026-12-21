<#
.SYNOPSIS
    Download the latest cloud-built signed OWC APKs from GitHub Actions and install via local ADB.
.EXAMPLE
    .\scripts\cloud-install.ps1                  # Wait if running, download, install phone APK
    .\scripts\cloud-install.ps1 -Target all      # Install both phone & watch APKs (select device if multiple)
    .\scripts\cloud-install.ps1 -Target watch    # Install watch APK only
    .\scripts\cloud-install.ps1 -Serial 426f537c # Target specific ADB device serial
    .\scripts\cloud-install.ps1 -Push            # git push first, wait for new cloud run, then install
#>
param(
    [ValidateSet('phone', 'watch', 'all')]
    [string]$Target = 'phone',
    [string]$Serial = '',
    [switch]$Push,
    [string]$Repo = 'yufenghub/CourseWatch'
)

$ErrorActionPreference = 'Stop'

function Resolve-Gh {
    $cmd = Get-Command gh -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $fallback = 'E:\Productive\Code\GitHub CLI\gh.cmd'
    if (Test-Path $fallback) { return $fallback }
    throw 'GitHub CLI (gh) not found. Please install gh or add it to PATH.'
}

$gh = Resolve-Gh

if ($Push) {
    Write-Host '[1/4] Pushing current branch to origin/main...' -ForegroundColor Cyan
    git push origin main
    if ($LASTEXITCODE -ne 0) { throw 'git push failed.' }
    Start-Sleep -Seconds 3
}

Write-Host '[2/4] Locating latest Build & Deploy OWC cloud run...' -ForegroundColor Cyan
$runJson = & $gh run list -R $Repo -b main -L 1 --json databaseId,status,conclusion,headSha,displayTitle
if ($LASTEXITCODE -ne 0 -or -not $runJson) { throw 'Failed to query GitHub Actions runs.' }
$run = ($runJson | ConvertFrom-Json)[0]
if (-not $run) { throw 'No workflow runs found on main.' }

$runId = $run.databaseId
Write-Host ("Run #{0} ({1}) - {2} [{3}]" -f $runId, $run.headSha.Substring(0, 7), $run.displayTitle, $run.status)

if ($run.status -ne 'completed') {
    Write-Host 'Waiting for cloud build to finish...' -ForegroundColor Yellow
    & $gh run watch $runId -R $Repo --exit-status
    if ($LASTEXITCODE -ne 0) { throw "Cloud build Run #$runId failed. Inspect with: gh run view $runId --log-failed" }
} elseif ($run.conclusion -ne 'success') {
    throw "Latest Run #$runId finished with conclusion '$($run.conclusion)'."
}

$tempDir = Join-Path $env:TEMP ("owc-cloud-" + $runId)
if (Test-Path $tempDir) { Remove-Item -Recurse -Force $tempDir }
New-Item -ItemType Directory -Path $tempDir | Out-Null

try {
    Write-Host '[3/4] Downloading signed APKs from cloud artifact...' -ForegroundColor Cyan
    & $gh run download $runId -R $Repo --pattern 'owc-release-apks-*' -D $tempDir
    if ($LASTEXITCODE -ne 0) { throw 'Failed to download APK artifacts.' }

    $phoneApk = Get-ChildItem $tempDir -Recurse -Filter 'OWC-phone-*.apk' | Select-Object -First 1
    $watchApk = Get-ChildItem $tempDir -Recurse -Filter 'OWC-watch-*.apk' | Select-Object -First 1

    Write-Host '[4/4] Installing via ADB...' -ForegroundColor Cyan
    $adbLines = (& adb devices) | Where-Object { $_ -match '\tdevice$' }
    $devices = @($adbLines | ForEach-Object { ($_ -split '\t')[0].Trim() })
    if ($devices.Count -eq 0) {
        Write-Host 'No ADB device connected. Downloaded APKs are saved in:' -ForegroundColor Yellow
        if ($phoneApk) { Write-Host "  Phone: $($phoneApk.FullName)" }
        if ($watchApk) { Write-Host "  Watch: $($watchApk.FullName)" }
        return
    }

    function Install-Apk([string]$apkPath, [string]$devSerial) {
        $args = @()
        if ($devSerial) { $args += @('-s', $devSerial) }
        $args += @('install', '-r', $apkPath)
        Write-Host ("adb {0}" -f ($args -join ' ')) -ForegroundColor Green
        & adb @args
        if ($LASTEXITCODE -ne 0) { throw "adb install failed for $apkPath" }
    }

    $chosenSerial = $Serial
    if (-not $chosenSerial -and $devices.Count -eq 1) {
        $chosenSerial = $devices[0]
    } elseif (-not $chosenSerial -and $devices.Count -gt 1) {
        Write-Host ("Multiple ADB devices detected: {0}" -f ($devices -join ', ')) -ForegroundColor Yellow
        Write-Host 'Pass -Serial <id> to choose a specific device. Defaulting to first device.' -ForegroundColor Yellow
        $chosenSerial = $devices[0]
    }

    if (($Target -eq 'phone' -or $Target -eq 'all') -and $phoneApk) {
        Install-Apk $phoneApk.FullName $chosenSerial
    }
    if (($Target -eq 'watch' -or $Target -eq 'all') -and $watchApk) {
        Install-Apk $watchApk.FullName $chosenSerial
    }
    Write-Host 'Done!' -ForegroundColor Green
} finally {
    if ($devices -and $devices.Count -gt 0 -and (Test-Path $tempDir)) {
        Remove-Item -Recurse -Force $tempDir
    }
}
