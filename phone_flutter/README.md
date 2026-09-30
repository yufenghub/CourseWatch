# CourseWatch 手机课表（Flutter）

Android 手机课表应用。课程按学期保存在本机；主界面包含今日课表、周课表、课程管理和更多设置。

## 使用

1. 在“更多 → 选择学期”新建或切换学期；在“第一教学周”选择第一周的任意一天，应用会自动取该周周一。周次按所选学期的第一教学周与当前日期自动计算。
2. 到“课程”页添加课程，或在“今天/更多 → 导入”点“一键导入课表”。选图后先按边框定位每个方框，裁切放大后分别识别课程名、地点、教师和周次；星期和节次由所在方框确定，同格不同周次的课程分别保留，连续相同课程合并为一次课。预览确认后才保存。同名课程在课程列表中归为一门。截图没有钟点时采用估计时间，请在保存前核对，也可从课表左侧修改。
3. “周课表”背景与其他页面一致。左右滑动可看周末，上下滑动可看晚间节次；点击空格可添加，点击课程可编辑，长按课程拖到另一格可复制。时间重叠的课程会并排显示。点击左侧时间可调整上午、下午、晚间节数及每节时间；点击顶部日期可选择显示哪些星期。编辑页支持单周、双周、全部或自选周次。
4. 手机桌面长按空白处，添加“CourseWatch 课表”小组件。只有三种尺寸：1 高×2 宽显示下一门课，2 高×2 宽和 2 高×4 宽显示接下来两门课。桌面启动器一般按“宽×高”标为 2×1、2×2、4×2。卡片显示课程名、地点、教师和时间，课程左侧色条与应用内课程颜色一致，并跟随系统深色模式。
5. 在“更多 → 发送到手表”选择已配对手表；Wi-Fi 发送可点击地址右侧扫码按钮扫描手表接收页二维码，也可手动填写地址。手表需先打开相应接收页面。
6. “导入与备份”可导出 `schedule.md`、CourseWatch JSON 或通用日历 `.ics`。`schedule.md` 可直接由手表接收，`.ics` 可导入支持 iCalendar 的日历应用。

### 图片课表识别

有清晰边框的课表优先在本机识别，不上传图片：先提取星期、时间标记，再检测像素中的横竖边框；逐列判断合并格，分别裁切、去掉边框并放大识别。深色课表会反转为适合 OCR 的颜色。界面显示逐格识别进度。

本机结果使用原图和不同放大倍率的识别交叉核对；同一课程重复出现时，也利用一致的原图名称减少单字变体。没有可靠边框时继续使用原有文字坐标解析，必要时使用 [OCR.space 公共接口](https://ocr.space/ocrapi) 辅助提取文字并转换为可编辑课程草稿。如果已定位边框但本机未读出课程，联网返回的每个词也按相同方框归类，不把相邻格子的文字拼在一起。联网步骤会上传整张图片；公共接口可能限流，失败时保留本机结果。无需注册或自行配置 API Key。

课表截图的版式差异很大，识别只创建草稿；没有写明上课时间的课程会按常见节次推算，保存前必须校对。WakeUp 样张来自 https://www.gameyj.com/down/25557.html，用于验证另一种课表版式。蓝牙端沿用原有 `CW1` RFCOMM 协议；已安装的旧手机传输器可以用同一应用 ID 的 Flutter APK 更新。

## 本机构建

```powershell
$env:JAVA_HOME='E:\生产力\Android\jbr'
& 'E:\AndroidSDK\flutter\bin\flutter.bat' pub get
& 'E:\AndroidSDK\flutter\bin\flutter.bat' test
& 'E:\AndroidSDK\flutter\bin\flutter.bat' build apk --release --split-per-abi --target lib/main.dart
& 'E:\AndroidSDK\platform-tools\adb.exe' -s 127.0.0.1:16384 install -r build\app\outputs\flutter-apk\app-x86_64-release.apk
```

正式安装包位于 `build/app/outputs/flutter-apk/`：普通 Android 手机使用 `app-arm64-v8a-release.apk`，MuMu 使用 `app-x86_64-release.apk`。`tool/ocr_check.dart` 仅为开发验证入口，不用于正式应用。Android 桌面小组件由原生 `CourseWidgetProvider` 绘制，课表更新后由 Flutter 通知刷新。
