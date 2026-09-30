param([string]$Serial = "")

$ErrorActionPreference = "Stop"
$adb = Join-Path $PSScriptRoot "portable\adb.exe"
$apk = Join-Path $PSScriptRoot "portable\CourseWatch-watch.apk"
$package = "com.fengyu.coursewatch"

function Test-RemoteFile([string]$DeviceSerial, [string]$RemotePath) {
    & $adb -s $DeviceSerial shell test -f $RemotePath 2>$null
    return ($LASTEXITCODE -eq 0)
}

function Install-PreservingData([string]$DeviceSerial) {
    $remoteDir = "/sdcard/Android/data/$package/files"
    $backupRoot = if ($env:TEMP) { $env:TEMP } else { $PSScriptRoot }
    $backupDir = Join-Path $backupRoot ("CourseWatch\watch-backups\" + (Get-Date -Format "yyyyMMdd-HHmmss"))
    New-Item -ItemType Directory -Force -Path $backupDir | Out-Null
    Write-Host "已安装版本的签名不同，正在备份课表和设置到：$backupDir" -ForegroundColor Yellow

    # Stop if private data cannot be read. Uninstalling before a complete backup loses it.
    & $adb -s $DeviceSerial shell run-as $package pwd | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "旧版应用数据无法备份，已保留原安装。请先导出课表再处理签名冲突。" }

    foreach ($name in @("schedule.md", "schedule.backup.md")) {
        $remote = "$remoteDir/$name"
        if (Test-RemoteFile $DeviceSerial $remote) {
            & $adb -s $DeviceSerial pull $remote (Join-Path $backupDir $name)
            if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath (Join-Path $backupDir $name))) {
                throw "备份 $name 失败，已保留原安装。"
            }
        }
    }

    $prefsPath = "shared_prefs/course_watch.xml"
    if ((& $adb -s $DeviceSerial shell run-as $package ls $prefsPath 2>$null) -notmatch "No such file") {
        if ($LASTEXITCODE -eq 0) {
            $stage = "$remoteDir/course_watch.xml.stage"
            & $adb -s $DeviceSerial shell run-as $package cp $prefsPath $stage
            if ($LASTEXITCODE -ne 0) { throw "备份提醒设置失败，已保留原安装。" }
            & $adb -s $DeviceSerial pull $stage (Join-Path $backupDir "course_watch.xml")
            if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath (Join-Path $backupDir "course_watch.xml"))) {
                throw "备份提醒设置失败，已保留原安装。"
            }
        }
    }

    & $adb -s $DeviceSerial uninstall $package
    if ($LASTEXITCODE -ne 0) { throw "卸载旧版失败；备份已保留在 $backupDir。" }
    & $adb -s $DeviceSerial install $apk
    if ($LASTEXITCODE -ne 0) { throw "新版安装失败；备份已保留在 $backupDir。" }

    & $adb -s $DeviceSerial shell mkdir -p $remoteDir
    if ($LASTEXITCODE -ne 0) { throw "恢复课表目录失败；备份已保留在 $backupDir。" }
    foreach ($name in @("schedule.md", "schedule.backup.md")) {
        $local = Join-Path $backupDir $name
        if (Test-Path -LiteralPath $local) {
            & $adb -s $DeviceSerial push $local "$remoteDir/$name"
            if ($LASTEXITCODE -ne 0) { throw "恢复 $name 失败；备份已保留在 $backupDir。" }
        }
    }
    $localPrefs = Join-Path $backupDir "course_watch.xml"
    if (Test-Path -LiteralPath $localPrefs) {
        $stage = "$remoteDir/course_watch.xml.stage"
        & $adb -s $DeviceSerial push $localPrefs $stage
        if ($LASTEXITCODE -ne 0) { throw "恢复提醒设置失败；备份已保留在 $backupDir。" }
        & $adb -s $DeviceSerial shell run-as $package mkdir -p shared_prefs
        & $adb -s $DeviceSerial shell run-as $package cp $stage $prefsPath
        if ($LASTEXITCODE -ne 0) { throw "恢复提醒设置失败；备份已保留在 $backupDir。" }
        & $adb -s $DeviceSerial shell rm $stage | Out-Null
    }
    Write-Host "旧课表及提醒设置已恢复。备份：$backupDir" -ForegroundColor Green
}

try {
    if (-not (Test-Path -LiteralPath $adb)) { throw "安装包不完整：缺少 portable\adb.exe。" }
    if (-not (Test-Path -LiteralPath $apk)) { throw "安装包不完整：缺少 portable\CourseWatch-watch.apk。" }

    Write-Host "CourseWatch 手表一键安装" -ForegroundColor Cyan
    Write-Host "正在查找已授权的 ADB 设备..."
    $lines = & $adb devices -l
    if ($LASTEXITCODE -ne 0) { throw "ADB 启动失败。请检查 USB 连接。" }
    $ready = @()
    $blocked = @()
    foreach ($line in $lines) {
        if ($line -notmatch '^\s*(\S+)\s+(device|unauthorized|offline)(?:\s|$)') { continue }
        $item = [pscustomobject]@{ Serial = $matches[1]; State = $matches[2] }
        if ($item.State -eq "device") { $ready += $item } else { $blocked += $item }
    }
    if ($ready.Count -eq 0) {
        if ($blocked.Count -gt 0) {
            throw "设备尚未授权或处于 offline：$($blocked.Serial -join ', ')。请在设备上允许 USB 调试后重试。"
        }
        throw "未检测到 ADB 设备。请连接设备、开启 USB 调试并允许此电脑。"
    }

    $devices = @()
    foreach ($device in $ready) {
        $model = ((& $adb -s $device.Serial shell getprop ro.product.model) | Out-String).Trim()
        $devices += [pscustomobject]@{
            Serial = $device.Serial
            Model = if ($model) { $model } else { "未知型号" }
        }
    }
    if ($Serial) {
        $target = @($devices | Where-Object { $_.Serial -eq $Serial }) | Select-Object -First 1
        if (-not $target) { throw "指定的序列号 $Serial 不是已授权的 ADB 设备。" }
    } elseif ($devices.Count -eq 1) {
        $target = $devices[0]
    } else {
        Write-Host "检测到多台 ADB 设备，请选择安装目标：" -ForegroundColor Yellow
        for ($i = 0; $i -lt $devices.Count; $i++) {
            Write-Host "  $($i + 1). $($devices[$i].Model) [$($devices[$i].Serial)]"
        }
        $number = Read-Host "输入编号"
        $index = 0
        if (-not [int]::TryParse($number, [ref]$index) -or $index -lt 1 -or $index -gt $devices.Count) {
            throw "无效的设备编号。"
        }
        $target = $devices[$index - 1]
    }

    Write-Host "目标：$($target.Model) [$($target.Serial)]" -ForegroundColor Cyan
    $ErrorActionPreference = "Continue"
    $installOutput = (& $adb -s $target.Serial install -r $apk 2>&1 |
        ForEach-Object { $_.ToString() } | Out-String)
    $installExitCode = $LASTEXITCODE
    $ErrorActionPreference = "Stop"
    Write-Host $installOutput.Trim()
    if ($installExitCode -ne 0) {
        if (($installOutput -replace '\s+', '') -match "INSTALL_FAILED_UPDATE_INCOMPATIBLE") {
            Install-PreservingData $target.Serial
        } else {
            throw "APK 安装失败。请查看上方 ADB 错误信息。"
        }
    }
    & $adb -s $target.Serial shell am start -n 'com.fengyu.coursewatch/.MainActivity'
    if ($LASTEXITCODE -ne 0) { throw "APK 已安装，但启动失败。请在手表应用列表中打开 CourseWatch。" }
    Write-Host "安装完成，已尝试启动 CourseWatch。" -ForegroundColor Green
} catch {
    Write-Host "安装未完成：$($_.Exception.Message)" -ForegroundColor Red
    exit 1
}
