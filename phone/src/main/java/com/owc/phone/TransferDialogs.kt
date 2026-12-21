package com.owc.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.owc.shared.ScheduleCodec
import com.owc.shared.ScheduleEngine
import com.owc.shared.ScheduleParsers
import com.owc.shared.SchedulePayload
import java.time.LocalDate
import java.util.UUID

private fun isSystemPhotoPickerAvailable(): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return true
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        return runCatching { SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2 }.getOrDefault(false)
    }
    return false
}

internal fun MainActivity.openDocument(document: MainActivity.Document) {
    if (busy) {
        message("请稍候")
        return
    }
    documentSemester = state.activeId
    val intent = when (document) {
        MainActivity.Document.IMAGE -> {
            if (isSystemPhotoPickerAvailable()) {
                Intent(MediaStore.ACTION_PICK_IMAGES).apply { type = "image/*" }
            } else {
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
            }
        }
        MainActivity.Document.FILE -> Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(document.mime)
        else -> Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(document.mime)
            .putExtra(Intent.EXTRA_TITLE, "OWC.${document.ext}")
    }
    try {
        @Suppress("DEPRECATION")
        startActivityForResult(intent, document.request)
    } catch (_: android.content.ActivityNotFoundException) {
        documentSemester = null
        message("无法打开文件管理")
    }
}

internal fun MainActivity.handleDocumentResult(requestCode: Int, resultCode: Int, data: Intent?) {
    val document = MainActivity.Document.entries.firstOrNull { it.request == requestCode } ?: return
    val semester = state.semesters.firstOrNull { it.id == documentSemester } ?: state.active
    documentSemester = null
    val uri = data?.data ?: return
    if (resultCode != Activity.RESULT_OK) return
    when (document) {
        MainActivity.Document.FILE -> background("解析中…", {
            val source = requireNotNull(contentResolver.openInputStream(uri)) { "无法打开文件" }
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            val header = source.trimStart().removePrefix("\uFEFF").trimStart()
            val ics = header.startsWith("BEGIN:VCALENDAR", ignoreCase = true) ||
                header.startsWith("BEGIN:VEVENT", ignoreCase = true)
            ScheduleParsers.parse(source, if (ics) "" else semester.startDate).also { result ->
                require(LocalDate.parse(result.payload.semesterStart).year in 1900..9999) { "学期年份无效" }
                require(result.payload.courses.all { course ->
                    course.name.isNotBlank() && course.endMin > course.startMin &&
                        ScheduleEngine.parseWeeks(course.weeks).isNotEmpty()
                }) { "部分课程时间或周次有误" }
                require(result.payload.courses.isNotEmpty() || result.format == "OWC") { "未找到可导入的课程" }
            }
        }, title = "导入课表") { result ->
            showFileImportConfirm(semester, result.payload)
        }
        MainActivity.Document.IMAGE -> backgroundWithProgress("识别中…", { report ->
            readScreenshot(uri, semester.periods, report)
        }, title = "截图导入") { result ->
            if (result.courses.isEmpty()) message("未识别到课程，请换清晰的课表截图")
            else previewScreenshot(semester, result)
        }
        else -> {
            val payload = PhoneStore.toWatchPayload(state.copy(activeId = semester.id))
            background("导出中…", {
                val source = when (document) {
                    MainActivity.Document.JSON -> ScheduleCodec.toJson(payload)
                    MainActivity.Document.MARKDOWN -> ScheduleParsers.exportMarkdown(payload)
                    MainActivity.Document.ICS -> ScheduleParsers.exportIcs(payload)
                    else -> error("暂不支持该格式")
                }
                requireNotNull(contentResolver.openOutputStream(uri, "wt")) { "无法写入文件" }
                    .bufferedWriter(Charsets.UTF_8).use { it.write(source) }
            }, title = "导出课表") { message("导出成功") }
        }
    }
}

private fun MainActivity.readScreenshot(
    uri: Uri,
    periods: List<PeriodSlot>,
    onProgress: (String) -> Unit,
): ScreenshotResult {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    requireNotNull(contentResolver.openInputStream(uri)) { "无法读取图片" }.use {
        BitmapFactory.decodeStream(it, null, options)
    }
    require(options.outWidth > 0 && options.outHeight > 0) { "无法读取图片" }
    options.inSampleSize = 1
    while (options.outWidth / options.inSampleSize > 2400 || options.outHeight / options.inSampleSize > 4800) {
        options.inSampleSize *= 2
    }
    options.inJustDecodeBounds = false
    val bitmap = requireNotNull(contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, options)
    }) { "无法读取图片" }
    return try {
        ScreenshotGridParser.parseBitmap(bitmap, periods, onProgress)
    } finally {
        bitmap.recycle()
    }
}

private fun MainActivity.buildImportModeBar(
    semester: Semester,
    initialMerge: Boolean,
    onModeChanged: (Boolean) -> Unit,
): LinearLayout {
    var merge = initialMerge
    lateinit var replaceBtn: TextView
    lateinit var mergeBtn: TextView

    fun sync() {
        replaceBtn.setTextColor(if (!merge) (if (semester.courses.isNotEmpty()) colors.danger else colors.ink) else colors.muted)
        replaceBtn.setTypeface(null, if (!merge) Typeface.BOLD else Typeface.NORMAL)
        replaceBtn.background = if (!merge) rounded(colors.surface, 8) else null

        mergeBtn.setTextColor(if (merge) colors.accent else colors.muted)
        mergeBtn.setTypeface(null, if (merge) Typeface.BOLD else Typeface.NORMAL)
        mergeBtn.background = if (merge) rounded(colors.surface, 8) else null
    }

    return LinearLayout(this).apply {
        background = rounded(colors.surfaceSubtle, 10)
        setPadding(dp(3), dp(3), dp(3), dp(3))
        replaceBtn = TextView(context).apply {
            text = "替换当前学期"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener {
                merge = false
                sync()
                onModeChanged(false)
            }
        }
        mergeBtn = TextView(context).apply {
            text = "合并到当前学期"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener {
                merge = true
                sync()
                onModeChanged(true)
            }
        }
        addView(replaceBtn, LinearLayout.LayoutParams(0, -2, 1f))
        addView(mergeBtn, LinearLayout.LayoutParams(0, -2, 1f))
        sync()
    }
}

private fun MainActivity.showFileImportConfirm(semester: Semester, payload: SchedulePayload) {
    val count = payload.courses.size
    var merge = semester.courses.isNotEmpty()
    buildGlassSheet("导入课表", showClose = false) { dialog, sheet ->
        val summaryView = label("", 14f, colors.muted).apply {
            setPadding(dp(2), 0, dp(2), dp(10))
        }
        lateinit var confirmBtn: TextView
        fun refreshSummary() {
            summaryView.text = if (merge) {
                "将合并 $count 节课到「${semester.name}」"
            } else {
                "将替换「${semester.name}」课表（共 $count 节）"
            }
            if (semester.courses.isNotEmpty()) {
                confirmBtn.text = if (merge) "合并导入" else "替换导入"
            }
        }
        sheet.addView(summaryView)

        if (semester.courses.isNotEmpty()) {
            sheet.addView(buildImportModeBar(semester, merge) { next ->
                merge = next
                refreshSummary()
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }

        if (payload.courses.isNotEmpty()) {
            val previewList = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(colors.surfaceSubtle, 12)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }
            payload.courses.take(6).forEachIndexed { idx, c ->
                if (idx > 0) {
                    previewList.addView(View(this).apply { setBackgroundColor(colors.border) },
                        LinearLayout.LayoutParams(-1, 1))
                }
                previewList.addView(label(
                    "${c.name}  ·  ${weekdayNames[c.weekday - 1]} ${courseDetails(c)}",
                    13f,
                    colors.ink,
                ).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(6), 0, dp(6))
                })
            }
            if (payload.courses.size > 6) {
                previewList.addView(label("等共 $count 节课", 12f, colors.muted).apply {
                    setPadding(0, dp(4), 0, dp(2))
                })
            }
            sheet.addView(previewList, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }

        confirmBtn = pillButton("导入", colors, primary = true) {
            if (importSchedule(semester.id, payload, merge)) dialog.dismiss()
        }
        refreshSummary()
        val bar = LinearLayout(this).apply {
            addView(neutralButton("取消", colors) { dialog.dismiss() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(confirmBtn, LinearLayout.LayoutParams(0, -2, 1.3f))
        }
        sheet.addView(bar)
    }
}

private fun MainActivity.previewScreenshot(semester: Semester, result: ScreenshotResult) {
    var merge = semester.courses.isNotEmpty()
    val drafts = assignDistinctCourseColors(
        result.courses,
        recolorAll = true,
        existing = if (merge) semester.courses else emptyList(),
    ).toMutableList()
    var syncPeriods = result.suggestedPeriods != null

    buildGlassSheet("识别结果", showClose = false) { dialog, sheet ->
        val summary = label("", 13.5f, colors.muted).apply {
            setPadding(dp(2), 0, dp(2), dp(8))
        }
        sheet.addView(summary)

        lateinit var confirmBtn: TextView
        fun refreshModeLabel() {
            if (semester.courses.isNotEmpty()) {
                confirmBtn.text = if (merge) "合并导入" else "替换导入"
            }
        }

        if (semester.courses.isNotEmpty()) {
            sheet.addView(buildImportModeBar(semester, merge) { next ->
                merge = next
                refreshModeLabel()
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        val toolsRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        lateinit var rebuild: () -> Unit
        toolsRow.addView(compactChip("统一周次 ▾", colors.surfaceSubtle, colors.ink) {
            multiWeekGridSheet(
                title = "统一设置周次",
                totalWeeks = semester.totalWeeks,
                initialSelected = (1..semester.totalWeeks).toSet(),
            ) { picked ->
                if (picked.isEmpty()) "请至少选择一周" else {
                    val spec = CourseEditorDialog.formatWeeksCompact(picked)
                    for (i in drafts.indices) drafts[i] = drafts[i].copy(weeks = spec)
                    rebuild()
                    null
                }
            }
        }.apply {
            setPadding(dp(12), dp(7), dp(12), dp(7))
        })

        result.suggestedPeriods?.let { detected ->
            toolsRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            val sw = GlassSwitch(this, colors, true) {
                syncPeriods = it
                true
            }
            val periodToggle = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label("更新作息(${detected.size}节)", 12.5f, colors.muted).apply {
                    setPadding(0, 0, dp(6), 0)
                })
                addView(sw)
                setOnClickListener { sw.toggle() }
            }
            toolsRow.addView(periodToggle)
        }
        sheet.addView(toolsRow)

        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val maxH = (resources.displayMetrics.heightPixels * 0.50f).toInt()
        val scroll = MaxHeightScrollView(this, maxH).apply { addView(rows) }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        rebuild = {
            summary.text = "共 ${drafts.size} 节课 · 点课程编辑"
            rows.removeAllViews()
            if (drafts.isEmpty()) {
                rows.addView(label("暂无课程", 14.5f, colors.muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(24), dp(16), dp(24))
                })
            } else {
                drafts.forEach { item ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = glassRipple(colors.surfaceSubtle, 12)
                        setPadding(dp(10), dp(9), dp(8), dp(9))
                        addView(View(context).apply {
                            background = rounded(colors.courseAccent(item.color), 2)
                        }, LinearLayout.LayoutParams(dp(3), dp(30)).apply { marginEnd = dp(10) })
                        val textCol = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(label(item.name, 14.5f, colors.ink, bold = true).apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            })
                            addView(label("${weekdayNames[item.weekday - 1]} · ${courseDetails(item)} · 第${item.weeks}周",
                                12f, colors.muted).apply {
                                setPadding(0, dp(2), 0, 0)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                fontFeatureSettings = "tnum"
                            })
                        }
                        addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(TextView(context).apply {
                            text = "✕"
                            textSize = 14f
                            setTextColor(colors.muted)
                            gravity = Gravity.CENTER
                            background = context.glassRipple(Color.TRANSPARENT, 14)
                            setOnClickListener {
                                drafts.remove(item)
                                rebuild()
                            }
                        }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(4) })

                        setOnClickListener {
                            CourseEditorDialog.show(
                                activity = this@previewScreenshot,
                                periods = result.suggestedPeriods ?: semester.periods,
                                course = item,
                                totalWeeks = semester.totalWeeks,
                                defaultColor = nextDistinctCourseColor(drafts, item.name),
                                onDelete = {
                                    drafts.remove(item)
                                    rebuild()
                                },
                            ) { edited ->
                                val idx = drafts.indexOf(item)
                                if (idx >= 0) drafts[idx] = edited
                                rebuild()
                                true
                            }
                        }
                    }
                    rows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
                }
            }
        }
        rebuild()

        confirmBtn = pillButton("导入", colors, primary = true) {
            if (drafts.isEmpty()) {
                message("暂无可导入的课程")
                return@pillButton
            }
            val syncedPeriods = if (syncPeriods) result.suggestedPeriods else null
            if (importSchedule(
                    semester.id,
                    SchedulePayload(semester.startDate, drafts.toList()),
                    merge,
                    syncedPeriods,
                    autoColorIncoming = false,
                )
            ) {
                dialog.dismiss()
            }
        }
        refreshModeLabel()
        val bar = LinearLayout(this).apply {
            addView(neutralButton("取消", colors) { dialog.dismiss() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(confirmBtn, LinearLayout.LayoutParams(0, -2, 1.3f))
        }
        sheet.addView(bar)
    }
}

private fun MainActivity.importSchedule(
    id: String,
    payload: SchedulePayload,
    merge: Boolean,
    newPeriods: List<PeriodSlot>? = null,
    autoColorIncoming: Boolean = true,
): Boolean {
    val semester = state.semesters.firstOrNull { it.id == id } ?: return false
    val incoming = assignDistinctCourseColors(
        payload.courses,
        recolorAll = autoColorIncoming,
        existing = if (merge) semester.courses else emptyList(),
    )
    val courses = (if (merge) semester.courses + incoming else incoming)
        .distinctBy { it.copy(id = "", color = 0, weeks = ScheduleEngine.parseWeeks(it.weeks).sorted().joinToString(",")) }
    val ids = mutableSetOf<String>()
    val unique = courses.map {
        if (it.id.isNotBlank() && ids.add(it.id)) it
        else it.copy(id = UUID.randomUUID().toString().also(ids::add))
    }
    val date = LocalDate.parse(payload.semesterStart)
    val updated = semester.copy(
        startDate = if (merge) semester.startDate else date.minusDays(date.dayOfWeek.value - 1L).toString(),
        courses = unique,
        periods = newPeriods ?: semester.periods,
    )
    val next = state.copy(
        semesters = state.semesters.map { if (it.id == id) updated else it },
        watchConfig = if (merge) state.watchConfig else payload.config ?: state.watchConfig,
        holidays = (state.holidays + payload.holidays) - payload.workdays,
        workdays = (state.workdays + payload.workdays) - (payload.holidays - payload.workdays),
    )
    val saved = selectSemester(next)
    if (saved) {
        if (!merge) CoursePhotoStore.pruneMissingCourses(this, id, unique.map { it.id }.toSet())
        message("导入成功，共 ${unique.size} 节课")
    }
    return saved
}

@SuppressLint("MissingPermission")
internal fun MainActivity.quickSyncLastWatch(test: Boolean) {
    val address = state.lastWatchAddress
    if (address.isBlank()) {
        findWatch(test)
        return
    }
    withPermissions(bluetoothPermissions()) {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            message("请开启蓝牙")
            return@withPermissions
        }
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            findWatch(test)
            return@withPermissions
        }
        val bonded = runCatching { adapter.bondedDevices.orEmpty().any { it.address == address } }.getOrDefault(false)
        val label = state.lastWatchName.ifBlank { runCatching { device.name }.getOrNull().orEmpty().ifBlank { address } }
        sendToWatch(WatchTarget(device, label, fromBleScan = false, bonded = bonded), test)
    }
}

internal fun MainActivity.findWatch(test: Boolean) {
    withPermissions(bluetoothPermissions()) {
        val targets = linkedMapOf<String, WatchTarget>()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var statusRow: LinearLayout
        lateinit var statusSpinner: ProgressBar
        lateinit var statusText: TextView

        lateinit var startScan: () -> Unit

        val dialog = buildGlassSheet(
            title = "选择手表",
            subtitle = "请先在手表打开接收页面",
            headerAction = "重扫" to { startScan() },
            onDismiss = { ble.stopScanning() },
        ) { _, sheet ->
            statusRow = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(2), dp(2), dp(10))
                statusSpinner = ProgressBar(context)
                addView(statusSpinner, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
                statusText = label("搜索手表中…", 13.5f, colors.muted)
                addView(statusText, LinearLayout.LayoutParams(0, -2, 1f))
            }
            sheet.addView(statusRow)
            val maxH = (resources.displayMetrics.heightPixels * 0.44f).toInt()
            val scroll = MaxHeightScrollView(this, maxH).apply { addView(list) }
            sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        }

        fun rebuildList() {
            list.removeAllViews()
            val ordered = targets.values.sortedWith(
                compareByDescending<WatchTarget> { it.device.address.equals(state.lastWatchAddress, ignoreCase = true) }
                    .thenByDescending { it.fromBleScan },
            )
            ordered.forEachIndexed { idx, target ->
                if (idx > 0) {
                    list.addView(View(this).apply { setBackgroundColor(colors.border) }, LinearLayout.LayoutParams(-1, 1))
                }
                val isLast = target.device.address.equals(state.lastWatchAddress, ignoreCase = true)
                val highlight = isLast || target.fromBleScan
                val row = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = glassRipple(Color.TRANSPARENT, 8)
                    setPadding(dp(4), dp(12), dp(4), dp(12))
                    val col = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(label(target.label, 15.5f, colors.ink, bold = highlight))
                        addView(label(target.device.address, 12f, colors.muted).apply {
                            fontFeatureSettings = "tnum"
                        })
                    }
                    addView(col, LinearLayout.LayoutParams(0, -2, 1f))
                    val tagText = when {
                        isLast -> "上次"
                        target.fromBleScan -> "附近"
                        else -> "已配对"
                    }
                    addView(label(tagText, 13f, if (highlight) colors.accent else colors.muted, bold = highlight))
                    setOnClickListener {
                        dialog.dismiss()
                        sendToWatch(target, test)
                    }
                }
                list.addView(row)
            }
        }

        startScan = {
            ble.stopScanning()
            statusSpinner.visibility = View.VISIBLE
            statusText.text = "搜索手表中…"
            statusText.setTextColor(colors.muted)
            ble.scan(
                onFound = { target ->
                    targets[target.device.address] = target
                    rebuildList()
                },
                onError = { error ->
                    statusSpinner.visibility = View.GONE
                    if (targets.isEmpty()) {
                        statusText.text = error
                        statusText.setTextColor(colors.danger)
                    } else {
                        statusText.text = "已发现 ${targets.size} 台设备"
                        statusText.setTextColor(colors.muted)
                    }
                },
                onFinished = {
                    statusSpinner.visibility = View.GONE
                    statusText.text = "已发现 ${targets.size} 台设备"
                    statusText.setTextColor(colors.muted)
                },
            )
        }
        startScan()
    }
}

internal fun MainActivity.sendToWatch(target: WatchTarget, test: Boolean) {
    val progress = glassProgressSheet(
        initialMessage = "连接中…",
        title = if (test) "测试提醒" else "同步到手表",
        horizontal = !test,
    ) { ble.close() }
    val done: (Result<String>) -> Unit = { result ->
        progress.dismiss()
        if (!isDestroyed && !isFinishing) {
            result.fold({
                val addr = target.device.address
                val label = target.label
                if (state.lastWatchAddress != addr || state.lastWatchName != label) {
                    commit(state.copy(lastWatchAddress = addr, lastWatchName = label), redraw = tab == 2)
                }
                message(if (test) "已发送测试提醒" else "已同步 $it 节课")
            }, { err ->
                val reason = err.localizedMessage?.takeIf { it.isNotBlank() } ?: "连接失败"
                buildGlassSheet("同步失败", reason, showClose = false) { d, sheet ->
                    val bar = LinearLayout(this).apply {
                        addView(neutralButton("选择手表", colors) {
                            d.dismiss()
                            findWatch(test)
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                        addView(pillButton("重试", colors, primary = true) {
                            d.dismiss()
                            sendToWatch(target, test)
                        }, LinearLayout.LayoutParams(0, -2, 1.2f))
                    }
                    sheet.addView(bar)
                }
            })
        }
    }
    if (test) ble.sendTestReminder(this, target, done)
    else ble.sendSchedule(this, target, PhoneStore.toWatchPayload(state),
        { percent ->
            val msg = if (percent >= 100) "等待确认…" else "发送中 $percent%"
            progress.update(msg, percent)
        }, done)
}
