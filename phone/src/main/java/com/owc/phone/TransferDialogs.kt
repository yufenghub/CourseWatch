package com.owc.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.owc.shared.ScheduleCodec
import com.owc.shared.ScheduleEngine
import com.owc.shared.ScheduleParsers
import com.owc.shared.SchedulePayload
import java.time.LocalDate
import java.util.UUID

internal fun MainActivity.openDocument(document: MainActivity.Document) {
    if (busy) {
        message("请等待当前操作完成")
        return
    }
    documentSemester = state.activeId
    val action = when (document) {
        MainActivity.Document.FILE -> Intent.ACTION_OPEN_DOCUMENT
        MainActivity.Document.IMAGE -> Intent.ACTION_GET_CONTENT
        else -> Intent.ACTION_CREATE_DOCUMENT
    }
    val intent = Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType(document.mime)
    if (document.ext.isNotEmpty()) intent.putExtra(Intent.EXTRA_TITLE, "OWC.${document.ext}")
    try {
        @Suppress("DEPRECATION")
        startActivityForResult(intent, document.request)
    } catch (_: android.content.ActivityNotFoundException) {
        documentSemester = null
        message("系统没有可用的文件选择器")
    }
}

internal fun MainActivity.handleDocumentResult(requestCode: Int, resultCode: Int, data: Intent?) {
    val document = MainActivity.Document.entries.firstOrNull { it.request == requestCode } ?: return
    val semester = state.semesters.firstOrNull { it.id == documentSemester } ?: state.active
    documentSemester = null
    val uri = data?.data ?: return
    if (resultCode != Activity.RESULT_OK) return
    val merge = mergeImport
    when (document) {
        MainActivity.Document.FILE -> background("正在解析课表…", {
            val source = requireNotNull(contentResolver.openInputStream(uri)) { "无法打开文件" }
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            val header = source.trimStart().removePrefix("\uFEFF").trimStart()
            val ics = header.startsWith("BEGIN:VCALENDAR", ignoreCase = true) ||
                header.startsWith("BEGIN:VEVENT", ignoreCase = true)
            ScheduleParsers.parse(source, if (ics && !merge) "" else semester.startDate).also { result ->
                require(LocalDate.parse(result.payload.semesterStart).year in 1900..9999) { "学期年份无效" }
                require(result.payload.courses.all { course ->
                    course.name.isNotBlank() && course.endMin > course.startMin &&
                        ScheduleEngine.parseWeeks(course.weeks).isNotEmpty()
                }) { "课表中有无效的课程、时间或周次" }
                require(result.payload.courses.isNotEmpty() || result.format == "OWC") { "文件里没有可导入的课程" }
            }
        }) { result ->
            glassConfirmSheet(
                title = "导入 ${result.format} 课表",
                message = importSummary(semester, result.payload.courses.size, merge),
                confirmText = "导入",
            ) { importSchedule(semester.id, result.payload, merge) }
        }
        MainActivity.Document.IMAGE -> backgroundWithProgress("正在初始化离线 OCR…", { report ->
            readScreenshot(uri, semester.periods, report)
        }) { result ->
            if (result.courses.isEmpty()) message("未识别出课程，请使用清晰的完整周课表截图")
            else previewScreenshot(semester, result, merge)
        }
        else -> {
            val payload = PhoneStore.toWatchPayload(state.copy(activeId = semester.id))
            background("正在导出课表…", {
                val source = when (document) {
                    MainActivity.Document.JSON -> ScheduleCodec.toJson(payload)
                    MainActivity.Document.MARKDOWN -> ScheduleParsers.exportMarkdown(payload)
                    MainActivity.Document.ICS -> ScheduleParsers.exportIcs(payload)
                    else -> error("不支持的导出格式")
                }
                requireNotNull(contentResolver.openOutputStream(uri, "wt")) { "无法写入文件" }
                    .bufferedWriter(Charsets.UTF_8).use { it.write(source) }
            }) { message("课表已导出") }
        }
    }
}

private fun MainActivity.readScreenshot(
    uri: Uri,
    periods: List<PeriodSlot>,
    onProgress: (String) -> Unit,
): ScreenshotResult {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    requireNotNull(contentResolver.openInputStream(uri)) { "无法打开截图" }.use {
        BitmapFactory.decodeStream(it, null, options)
    }
    require(options.outWidth > 0 && options.outHeight > 0) { "无法解码截图" }
    options.inSampleSize = 1
    while (options.outWidth / options.inSampleSize > 2400 || options.outHeight / options.inSampleSize > 4800) {
        options.inSampleSize *= 2
    }
    options.inJustDecodeBounds = false
    val bitmap = requireNotNull(contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, options)
    }) { "无法解码截图" }
    return try {
        ScreenshotGridParser.parseBitmap(bitmap, periods, onProgress)
    } finally {
        bitmap.recycle()
    }
}

private fun importSummary(semester: Semester, count: Int, merge: Boolean): String =
    if (merge) "将 $count 条上课安排合并到「${semester.name}」，沿用当前周次起点。"
    else "用 $count 条上课安排替换「${semester.name}」的现有课程。"

private fun MainActivity.previewScreenshot(semester: Semester, result: ScreenshotResult, merge: Boolean) {
    val drafts = assignDistinctCourseColors(
        result.courses,
        recolorAll = true,
        existing = if (merge) semester.courses else emptyList(),
    ).toMutableList()
    var syncPeriods = result.suggestedPeriods != null
    buildGlassSheet("截图识别预览", "已识别 ${result.recognizedBoxes} 个课程格，轻点条目可微调") { dialog, sheet ->
        val summary = label("", 13.5f, colors.ink, bold = true)
        sheet.addView(summary, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        result.suggestedPeriods?.let { detected ->
            val sw = GlassSwitch(this, colors, true) {
                syncPeriods = it
                true
            }
            val toggleRow = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(colors.glassAlt, 14, colors.border)
                setPadding(dp(14), dp(10), dp(12), dp(10))
                addView(label("同步识别到的 ${detected.size} 节作息时间", 13.5f, colors.ink),
                    LinearLayout.LayoutParams(0, -2, 1f))
                addView(sw)
                setOnClickListener { sw.toggle() }
            }
            sheet.addView(toggleRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var rebuild: () -> Unit
        sheet.addView(tonalButton("批量设周次（默认 1-${semester.totalWeeks} 周）", colors) {
            val options = listOf("1-${semester.totalWeeks}", "1-16", "1-18", "1-20").distinct()
            glassActionSheet("批量设置全部草稿周次", options.map { "$it 周" }) { which ->
                val spec = options[which]
                for (i in drafts.indices) drafts[i] = drafts[i].copy(weeks = spec)
                rebuild()
            }
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(10) })

        val maxH = (resources.displayMetrics.heightPixels * 0.44f).toInt()
        val scroll = MaxHeightScrollView(this, maxH).apply { addView(rows) }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        rebuild = {
            summary.text = importSummary(semester, drafts.size, merge)
            rows.removeAllViews()
            drafts.forEach { item ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = glassRipple(colors.glassAlt, 14, colors.border)
                    setPadding(dp(12), dp(11), dp(14), dp(11))
                    addView(View(context).apply {
                        background = rounded(colors.courseAccent(item.color), 3)
                    }, LinearLayout.LayoutParams(dp(4), dp(32)).apply { marginEnd = dp(10) })
                    val textCol = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(label(item.name, 14.5f, colors.ink, bold = true))
                        addView(label("${weekdayNames[item.weekday - 1]} · ${courseDetails(item)} · 周次 ${item.weeks}",
                            12f, colors.muted).apply { setPadding(0, dp(3), 0, 0) })
                    }
                    addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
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
                rows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
            }
        }
        rebuild()

        val bar = LinearLayout(this).apply {
            addView(tonalButton("取消", colors) { dialog.dismiss() },
                LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
            addView(pillButton("确认导入", colors, primary = true) {
                if (drafts.isEmpty()) {
                    message("没有可导入的课程")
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
            }, LinearLayout.LayoutParams(0, dp(46), 1.3f))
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
        message("已导入，学期现有 ${unique.size} 条上课安排")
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
            message("请先打开手机蓝牙")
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
        lateinit var emptyHint: TextView
        val dialog = buildGlassSheet(
            title = "选择手表设备",
            subtitle = "请先在手表打开「蓝牙接收课表」，支持已配对手表直传或 BLE 发现",
            onDismiss = { ble.stopScanning() },
        ) { d, sheet ->
            emptyHint = label("正在搜索附近手表与已配对设备…", 13.5f, colors.muted).apply {
                setPadding(dp(4), dp(8), dp(4), dp(12))
            }
            sheet.addView(emptyHint)
            val maxH = (resources.displayMetrics.heightPixels * 0.42f).toInt()
            val scroll = MaxHeightScrollView(this, maxH).apply { addView(list) }
            sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            sheet.addView(tonalButton("取消", colors) { d.dismiss() }, LinearLayout.LayoutParams(-1, dp(46)))
        }

        fun rebuildList() {
            emptyHint.visibility = if (targets.isEmpty()) View.VISIBLE else View.GONE
            list.removeAllViews()
            val ordered = targets.values.sortedWith(
                compareByDescending<WatchTarget> { it.device.address.equals(state.lastWatchAddress, ignoreCase = true) }
                    .thenByDescending { it.fromBleScan },
            )
            for (target in ordered) {
                val isLast = target.device.address.equals(state.lastWatchAddress, ignoreCase = true)
                val highlight = isLast || target.fromBleScan
                val row = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = glassRipple(
                        if (highlight) colors.accentSoft else colors.glassAlt,
                        16,
                        if (highlight) colors.accent else colors.border,
                    )
                    setPadding(dp(16), dp(13), dp(14), dp(13))
                    attachSpringPress()
                    val col = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(label(target.label, 15f, colors.ink, bold = true))
                        addView(label(target.device.address, 12f, colors.muted).apply {
                            fontFeatureSettings = "tnum"
                        })
                    }
                    addView(col, LinearLayout.LayoutParams(0, -2, 1f))
                    val badgeText = when {
                        isLast -> "上次使用"
                        target.fromBleScan -> "BLE"
                        else -> "已配对"
                    }
                    addView(badgeChip(
                        badgeText,
                        if (highlight) colors.accent else colors.glass,
                        if (highlight) colors.onAccent else colors.muted,
                    ))
                    setOnClickListener {
                        dialog.dismiss()
                        sendToWatch(target, test)
                    }
                }
                list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
        }

        ble.scan({ target ->
            targets[target.device.address] = target
            rebuildList()
        }, { error ->
            if (targets.isEmpty()) {
                dialog.dismiss()
                message(error)
            }
        })
    }
}

internal fun MainActivity.sendToWatch(target: WatchTarget, test: Boolean) {
    val progress = glassProgressSheet("正在连接手表…") { ble.close() }
    val done: (Result<String>) -> Unit = { result ->
        progress.dismiss()
        result.fold({
            val addr = target.device.address
            val label = target.label
            if (state.lastWatchAddress != addr || state.lastWatchName != label) {
                commit(state.copy(lastWatchAddress = addr, lastWatchName = label), redraw = tab == 3)
            }
            message(if (test) "手表已收到测试提醒" else "手表已接收课表（$it 条）")
        }, { message("手表同步失败：${it.localizedMessage.orEmpty()}") })
    }
    if (test) ble.sendTestReminder(this, target, done)
    else ble.sendSchedule(this, target, PhoneStore.toWatchPayload(state),
        { percent -> progress.update(if (percent == 100) "正在等待手表确认…" else "正在发送课表 · $percent%") }, done)
}
