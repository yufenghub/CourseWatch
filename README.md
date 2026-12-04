# OWC — OPPO Watch 2 极简液态玻璃课表套件

面向 **OPPO Watch 2（42mm eSIM / Android 8.1 / API 27）** 与 **Android 手机** 的原生 Kotlin 课表套件。手机 App（方案 C）与免安装蓝牙网页（方案 B）共用同一套 BLE / 经典蓝牙分包传输协议。

## 模块结构

| 模块 | 说明 |
| :--- | :--- |
| `:shared` | 纯 Kotlin 公共层：数据模型、周次与提醒窗口/节假日引擎、5 种主流课表解析器（WakeUp / ICS / OWC JSON / Markdown / CSV）、GZIP + CRC32 蓝牙分包协议与单元测试 |
| `:watch` | 手表端（零第三方依赖，R8 Release 约 **65 KB**）：纯黑 OLED + 暗色液态玻璃首页、左侧右滑返回、息屏精准唤醒、提醒时段每次亮屏自动显示（息屏遵循手表原策略）、重启自恢复、BLE + RFCOMM 双通道接收 |
| `:phone` | 原生 Android 手机端：鸿蒙轻量化液态玻璃 UI、深浅色切换、今日 / 周课表 / 课程 / 更多、按系统时间推算第 1 周并自动跳转、可调每天节数（4–16 节）与总周数（默认 18 周）、长按课表直接拖动复制、离线 ML Kit 中文截图识课与自动分色、三尺寸桌面小组件（`2×1` / `2×2` / `4×2`）、双通道蓝牙同步手表 |
| `web/index.html` | 单文件零依赖 Web Bluetooth 网页端（方案 B），支持 GitHub Pages 免安装直连手表 |

## 本地构建

需要 JDK 17 与 Android SDK（API 35）：

```bash
./gradlew :shared:test :watch:assembleRelease :phone:assembleRelease --no-daemon
```

## 安装

- **手表端**：`adb install -r watch/build/outputs/apk/release/watch-release.apk`
- **手机端**：直接安装 `phone/build/outputs/apk/release/phone-release.apk`（或在 [Releases](https://github.com/yufenghub/CourseWatch/releases) 下载已构建安装包）
