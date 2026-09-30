param(
    [ValidateSet("menu", "status", "edit", "import", "export", "reload", "studio", "receive", "install")]
    [string]$Action = "menu",
    [string]$File = ""
)

$ErrorActionPreference = "Stop"
$Package = "com.fengyu.coursewatch"
$Remote = "/sdcard/Android/data/$Package/files/schedule.md"
$ReloadComponent = "$Package/.ScheduleReloadReceiver"
$ReloadAction = "$Package.RELOAD"

function Find-Adb {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $candidates = @(
        (Join-Path $PSScriptRoot "portable\adb.exe"),
        "E:\AndroidSDK\platform-tools\adb.exe",
        (Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe")
    )
    foreach ($c in $candidates) {
        if (Test-Path $c) { return $c }
    }
    throw "找不到 adb。请在 Android Studio -> SDK Manager -> SDK Tools 安装 Android SDK Platform-Tools，或将 adb 所在目录加入系统 PATH。"
}

$Adb = Find-Adb
$SelectedSerial = ""

function Get-TargetDevice {
    if ($script:SelectedSerial) { return $script:SelectedSerial }
    $lines = & $Adb devices
    $devList = @()
    foreach ($l in $lines) {
        if ($l -match "^([^\s]+)\s+device$") {
            $devList += $matches[1]
        }
    }
    if ($devList.Count -eq 0) {
        throw "没有发现已授权的设备或手表。先连接设备并确认 ADB 调试授权。"
    }
    if ($devList.Count -eq 1) {
        $script:SelectedSerial = $devList[0]
        return $script:SelectedSerial
    }
    Write-Host ""
    Write-Host "检测到多台连接设备 (手表 / 模拟器)：" -ForegroundColor Yellow
    for ($i = 0; $i -lt $devList.Count; $i++) {
        $tag = ""
        if ($devList[$i] -match "127\.0\.0\.1|emulator|16384|16416|16448|7555") {
            $tag = "[MuMu 模拟器]"
        } else {
            $tag = "[手表 / 真实设备]"
        }
        Write-Host "  [$($i+1)] $($devList[$i]) $tag"
    }
    $sel = Read-Host "请选择要操作的目标设备编号 (1-$($devList.Count))"
    $idx = [int]$sel - 1
    if ($idx -lt 0 -or $idx -ge $devList.Count) { throw "无效选择" }
    $script:SelectedSerial = $devList[$idx]
    Write-Host "已选择设备: $($script:SelectedSerial)" -ForegroundColor Green
    return $script:SelectedSerial
}

function ADB {
    param([Parameter(ValueFromRemainingArguments=$true)][string[]]$Args)
    $dev = Get-TargetDevice
    & $Adb -s $dev @Args
    if ($LASTEXITCODE -ne 0) { throw "adb 命令失败：$($Args -join ' ')" }
}

function Ensure-Remote {
    [void](Get-TargetDevice)
    ADB shell mkdir -p "/sdcard/Android/data/$Package/files"
}

function Reload-App {
    ADB shell am broadcast -a $ReloadAction -n $ReloadComponent | Out-Host
    Write-Host "已通知 CourseWatch 重新读取课表并重建提醒。" -ForegroundColor Green
}

function Open-WebStudio {
    $htmlPath = Join-Path $PSScriptRoot "web_importer\index.html"
    if (-not (Test-Path $htmlPath)) {
        $htmlPath = Join-Path (Get-Location) "tools\web_importer\index.html"
    }
    if (Test-Path $htmlPath) {
        Write-Host "正在打开 CourseWatch 可视化课表工作室..." -ForegroundColor Cyan
        Start-Process $htmlPath
    } else {
        Write-Host "找不到 web_importer/index.html 文件" -ForegroundColor Red
    }
}

function Open-ReceiveMode {
    $dev = Get-TargetDevice
    Write-Host "正在启动目标设备上的 Wi-Fi 接收课表模式..." -ForegroundColor Cyan
    & $Adb -s $dev shell am start -n "com.fengyu.coursewatch/.ReceiveScheduleActivity" | Out-Host
}

function Install-App {
    $dev = Get-TargetDevice
    & (Join-Path $PSScriptRoot "InstallWatch.ps1") -Serial $dev
    if ($LASTEXITCODE -ne 0) { throw "安装未完成。" }
}

function Edit-Schedule {
    Ensure-Remote
    $temp = Join-Path $env:TEMP "CourseWatch_schedule.md"
    $dev = Get-TargetDevice
    & $Adb -s $dev pull $Remote $temp | Out-Host
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $temp)) {
        throw "没有读到设备上的 schedule.md。请先至少打开一次 CourseWatch，让它创建课表文件。"
    }
    Write-Host "正在用记事本打开：$temp" -ForegroundColor Cyan
    Write-Host "保存并关闭记事本后，会自动同步回设备。" -ForegroundColor Yellow
    Start-Process notepad.exe -ArgumentList ('"' + $temp + '"') -Wait
    ADB push $temp $Remote | Out-Host
    Reload-App
}

function Import-Schedule([string]$Path) {
    Ensure-Remote
    if ([string]::IsNullOrWhiteSpace($Path)) {
        $localMd = Join-Path (Get-Location) "schedule.md"
        if (Test-Path $localMd) {
            $useLocal = Read-Host "发现当前目录下存在 schedule.md，是否直接导入该文件？(Y/n)"
            if ($useLocal -ne "n" -and $useLocal -ne "N") {
                $Path = $localMd
            }
        }
        if ([string]::IsNullOrWhiteSpace($Path)) {
            $Path = Read-Host "输入要导入的课表文件路径 (.md 或 .json)"
        }
    }
    $resolved = (Resolve-Path $Path).Path
    $ext = [IO.Path]::GetExtension($resolved).ToLowerInvariant()
    if ($ext -eq ".ics") {
        Write-Host "提示：.ics 日历文件建议在可视化课表工作室中导入转换！" -ForegroundColor Yellow
        Open-WebStudio
        return
    }
    if ($ext -ne ".md" -and $ext -ne ".json") {
        throw "请选择 .md Markdown 文件或 .json 课表文件。"
    }
    $dev = Get-TargetDevice
    ADB push $resolved $Remote | Out-Host
    Reload-App
    Write-Host "导入完成：$resolved" -ForegroundColor Green
}

function Export-Schedule([string]$Path) {
    Ensure-Remote
    if ([string]::IsNullOrWhiteSpace($Path)) {
        $Path = Join-Path (Get-Location) "schedule_export.md"
    }
    $dev = Get-TargetDevice
    ADB pull $Remote $Path | Out-Host
    Write-Host "已导出到：$Path" -ForegroundColor Green
}

function Show-Status {
    Write-Host "ADB 路径: $Adb"
    & $Adb devices
}

if ($Action -eq "menu") {
    Write-Host ""
    Write-Host "=============================================" -ForegroundColor Cyan
    Write-Host "          CourseWatch 课表管理器 v2.1        " -ForegroundColor Cyan
    Write-Host "=============================================" -ForegroundColor Cyan
    Write-Host "0. 打开可视化课表工作室 (Web Importer · 支持日历/表格/JSON导入与实时预览)" -ForegroundColor Green
    Write-Host "1. 连接设备后直接用记事本编辑课表"
    Write-Host "2. 导入课表文件 (.md / .json)"
    Write-Host "3. 导出设备课表到电脑"
    Write-Host "4. 重新加载课表与闹钟提醒"
    Write-Host "5. 查看 ADB 连接状态与设备列表"
    Write-Host "6. 手表开启 Wi-Fi 局域网接收课表 (启动内置 Web Server & 二维码)" -ForegroundColor Cyan
    Write-Host "7. 安装并启动随工具附带的手表 APK" -ForegroundColor Green
    Write-Host ""
    $choice = Read-Host "选择 0-7"
    switch ($choice) {
      "0" { Open-WebStudio }
      "1" { Edit-Schedule }
      "2" { Import-Schedule $File }
      "3" { Export-Schedule $File }
      "4" { Reload-App }
      "5" { Show-Status }
      "6" { Open-ReceiveMode }
      "7" { Install-App }
      default { throw "无效选项" }
    }
    exit
}

switch ($Action) {
    "studio" { Open-WebStudio }
    "status" { Show-Status }
    "edit" { Edit-Schedule }
    "import" { Import-Schedule $File }
    "export" { Export-Schedule $File }
    "reload" { Reload-App }
    "receive" { Open-ReceiveMode }
    "install" { Install-App }
}
