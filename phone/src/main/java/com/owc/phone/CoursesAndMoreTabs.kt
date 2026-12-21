package com.owc.phone

import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.owc.shared.CourseItem
import com.owc.shared.WatchConfig
import com.owc.shared.formatMin
import java.time.LocalDate

internal fun MainActivity.morePage(body: LinearLayout) = with(body) {
    addView(label("更多", 22f, colors.ink, bold = true).apply {
        setPadding(dp(2), dp(2), dp(2), dp(8))
    })

    val cfg = state.watchConfig
    fun watch(transform: (WatchConfig) -> WatchConfig, redraw: Boolean = false) =
        commit(state.copy(watchConfig = transform(state.watchConfig)), redraw)

    sectionTitle("手表", colors)
    cardGroup(colors) {
        val watchTrailing = state.lastWatchName.ifBlank {
            state.lastWatchAddress.takeIf { it.isNotBlank() } ?: "未连接"
        }
        settingRow("同步到手表", colors, trailing = watchTrailing, trailingAccent = state.lastWatchAddress.isNotBlank()) {
            openWatchSyncSheet()
        }
        val watchSummary = buildList {
            add(if (cfg.leadMinutes == 0) "准点" else "提前${cfg.leadMinutes}分")
            if (cfg.vibrate) add("震动")
        }.joinToString(" · ")
        settingRow("手表提醒与显示", colors, trailing = watchSummary) {
            openWatchSettingsSheet(watch = ::watch)
        }
    }

    val uniqueCount = state.active.courses.map { it.name }.distinct().size
    sectionTitle("课表", colors)
    cardGroup(colors) {
        settingRow("全部课程", colors, trailing = "$uniqueCount 门") {
            openCoursesLibrarySheet()
        }
        settingRow("截图导入", colors) {
            openDocument(MainActivity.Document.IMAGE)
        }
        settingRow("文件导入", colors) {
            openDocument(MainActivity.Document.FILE)
        }
        settingRow("导出课表", colors) {
            glassActionSheet("导出格式", listOf("课表备份 (.json)", "Markdown (.md)", "系统日历 (.ics)")) { i ->
                openDocument(when (i) {
                    0 -> MainActivity.Document.JSON
                    1 -> MainActivity.Document.MARKDOWN
                    else -> MainActivity.Document.ICS
                })
            }
        }
    }

    sectionTitle("学期与作息", colors)
    cardGroup(colors) {
        settingRow("当前学期", colors, trailing = state.active.name) {
            openSemesterSheet()
        }
        val shortStart = state.active.startDate.drop(5).ifBlank { state.active.startDate }
        settingRow("当前周与开学", colors, trailing = "${formatWeekLabel()} · $shortStart") {
            editSemesterStartMenu()
        }
        settingRow("学期周数", colors, trailing = "${state.active.totalWeeks} 周") {
            editTotalWeeks()
        }
        settingRow("作息时间", colors, trailing = "${state.active.periods.size} 节") {
            editPeriods()
        }
        settingToggle("跳过节假日", colors, cfg.skipHolidays) { value ->
            watch({ it.copy(skipHolidays = value) })
        }
        settingRow("更新节假日", colors, trailing = "${state.holidays.size} 天") {
            fetchHolidays()
        }
    }

    sectionTitle("手机提醒", colors)
    cardGroup(colors) {
        settingToggle("课程通知", colors, state.phoneNotifyEnabled) { value ->
            val saved = commit(state.copy(phoneNotifyEnabled = value), redraw = true)
            if (saved && value) withPermissions(notificationPermissions()) {
                PhoneAlarm.reschedule(this@morePage)
                if (!PhoneAlarm.canNotify(this@morePage)) message("请开启通知权限")
                else if (PhoneAlarm.canPostPromoted(this@morePage) == false) {
                    message("请开启实况通知权限")
                }
            } else if (saved && !value) {
                PhoneAlarm.cancelLiveIsland(this@morePage)
            }
            saved
        }
        if (state.phoneNotifyEnabled) {
            settingRow("提前提醒", colors, trailing = if (state.phoneLeadMinutes == 0) "准点" else "${state.phoneLeadMinutes} 分钟") {
                minutePicker("提前提醒", state.phoneLeadMinutes, WatchConfig.LEAD_MINUTE_OPTIONS) {
                    commit(state.copy(phoneLeadMinutes = it))
                }
            }
            if (Build.VERSION.SDK_INT >= 31 && !PhoneAlarm.canScheduleExactAlarms(this@morePage)) {
                settingRow("准时提醒权限", colors, trailing = "去开启", trailingAccent = true) {
                    if (!PhoneAlarm.openExactAlarmSettings(this@morePage)) {
                        message("请在系统设置开启闹钟权限")
                    }
                }
            }
            val promotedState = PhoneAlarm.canPostPromoted(this@morePage)
            if (promotedState == false || !PhoneAlarm.isLiveIslandSupportedApi()) {
                settingRow(
                    title = if (PhoneAlarm.isLiveIslandSupportedApi()) "实况通知权限" else "通知显示设置",
                    colors = colors,
                    trailing = if (promotedState == false) "去开启" else null,
                    trailingAccent = promotedState == false,
                ) {
                    PhoneAlarm.openPromotionOrChannelSettings(this@morePage)
                }
            }
            settingRow("预览灵动岛", colors) {
                withPermissions(notificationPermissions()) {
                    message(PhoneAlarm.showPreviewIsland(this@morePage))
                }
            }
        }
    }

    val (photoCount, photoBytes) = CoursePhotoStore.stats(this@morePage)
    sectionTitle("外观与存储", colors)
    cardGroup(colors) {
        val themeBox = LinearLayout(this@morePage).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(14), dp(12))
            addView(label("外观模式", 15.5f, colors.ink), LinearLayout.LayoutParams(0, -2, 1f))
            val seg = LinearLayout(context).apply {
                background = rounded(colors.surfaceSubtle, 10)
                setPadding(dp(3), dp(3), dp(3), dp(3))
                val modes = listOf("system" to "自动", "light" to "浅色", "dark" to "深色")
                for ((key, title) in modes) {
                    val selected = state.themeMode == key
                    addView(TextView(context).apply {
                        text = title
                        textSize = 13f
                        setTypeface(typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
                        gravity = Gravity.CENTER
                        setTextColor(if (selected) colors.ink else colors.muted)
                        background = if (selected) rounded(colors.surface, 8) else null
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                        setOnClickListener { switchThemeMode(key) }
                    })
                }
            }
            addView(seg)
        }
        addView(themeBox)

        settingRow(
            title = "课程照片",
            colors = colors,
            trailing = if (photoCount > 0) "$photoCount 张 · ${CoursePhotoStore.formatBytes(photoBytes)}" else "0 张",
        ) {
            if (photoCount == 0) {
                message("暂无照片")
            } else {
                glassConfirmSheet(
                    title = "清空全部照片？",
                    message = "共 $photoCount 张（${CoursePhotoStore.formatBytes(photoBytes)}），清空后无法恢复，不影响系统相册。",
                    confirmText = "清空",
                    danger = true,
                ) {
                    CoursePhotoStore.deleteAll(this@morePage)
                    clearPhotoThumbCache()
                    updateAllWidgets(this@morePage)
                    render(keepScroll = true, animate = false)
                    message("已清空")
                }
            }
        }
    }
}

private fun MainActivity.openWatchSyncSheet() {
    val hasLast = state.lastWatchAddress.isNotBlank()
    val lastName = state.lastWatchName.ifBlank { state.lastWatchAddress }
    buildGlassSheet(
        title = "同步到手表",
        subtitle = "请先在手表打开接收页面",
    ) { dialog, sheet ->
        if (hasLast) {
            sheet.addView(pillButton("同步到 $lastName", colors, primary = true) {
                dialog.dismiss()
                quickSyncLastWatch(test = false)
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        val row = LinearLayout(this).apply {
            addView(
                if (hasLast) neutralButton("更换手表", colors) {
                    dialog.dismiss()
                    findWatch(test = false)
                } else pillButton("选择手表", colors, primary = true) {
                    dialog.dismiss()
                    findWatch(test = false)
                },
                LinearLayout.LayoutParams(0, -2, 1.3f).apply { marginEnd = dp(8) },
            )
            addView(neutralButton("测试提醒", colors) {
                dialog.dismiss()
                if (hasLast) quickSyncLastWatch(test = true) else findWatch(test = true)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        sheet.addView(row)
    }
}

private fun MainActivity.openWatchSettingsSheet(watch: ((WatchConfig) -> WatchConfig, Boolean) -> Boolean) {
    buildGlassSheet(
        title = "手表提醒与显示",
        onDismiss = { if (tab == 2) render(keepScroll = true, animate = false) },
    ) { dialog, sheet ->
        val cfg = state.watchConfig
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.settingRow("提前提醒", colors, trailing = if (cfg.leadMinutes == 0) "准点" else "${cfg.leadMinutes} 分钟") {
            dialog.dismiss()
            minutePicker("提前提醒", cfg.leadMinutes, WatchConfig.LEAD_MINUTE_OPTIONS) { value ->
                watch({ it.copy(leadMinutes = value) }, true)
            }
        }
        box.settingToggle("震动提醒", colors, cfg.vibrate) { value -> watch({ it.copy(vibrate = value) }, false) }
        box.settingToggle("显示教室", colors, cfg.showRoom) { value -> watch({ it.copy(showRoom = value) }, false) }
        box.settingToggle("显示周次", colors, cfg.showWeek) { value -> watch({ it.copy(showWeek = value) }, false) }
        sheet.addView(box)
    }
}

private fun MainActivity.openSemesterSheet() {
    val semesters = state.semesters
    buildGlassSheet(
        title = "学期管理",
        headerAction = "+ 新建" to { dialog ->
            dialog.dismiss()
            semesterName(create = true)
        },
    ) { dialog, sheet ->
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        semesters.forEachIndexed { idx, sem ->
            if (idx > 0) {
                list.addView(View(this).apply { setBackgroundColor(colors.border) }, LinearLayout.LayoutParams(-1, 1))
            }
            val active = sem.id == state.activeId
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = glassRipple(Color.TRANSPARENT, 8)
                setPadding(dp(4), dp(13), dp(4), dp(13))
                addView(label(sem.name, 15.5f, if (active) colors.accent else colors.ink, bold = active),
                    LinearLayout.LayoutParams(0, -2, 1f))
                if (active) addView(label("✓", 16f, colors.accent, bold = true))
                setOnClickListener {
                    dialog.dismiss()
                    if (!active) selectSemester(state.copy(activeId = sem.id))
                }
            }
            list.addView(row)
        }
        val maxH = (resources.displayMetrics.heightPixels * 0.36f).toInt()
        sheet.addView(MaxHeightScrollView(this, maxH).apply { addView(list) },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val bar = LinearLayout(this).apply {
            addView(neutralButton("重命名当前", colors, compact = true) {
                dialog.dismiss()
                semesterName(create = false)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(pillButton("删除当前", colors, primary = false, danger = true, compact = true) {
                dialog.dismiss()
                deleteSemester()
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        sheet.addView(bar)
    }
}

/** Clean Courses Library Sheet with in-place rebuild (zero flicker / scroll jump on recolor or delete). */
internal fun MainActivity.openCoursesLibrarySheet() {
    var subtitleView: TextView? = null
    buildGlassSheet(
        title = "全部课程",
        subtitle = " ",
        headerAction = "+ 加课" to { dialog ->
            dialog.dismiss()
            editCourse(null)
        },
        onHeaderReady = { sub, _ -> subtitleView = sub },
    ) { dialog, sheet ->
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val maxH = (resources.displayMetrics.heightPixels * 0.56f).toInt()
        val scroll = MaxHeightScrollView(this, maxH).apply { addView(list) }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val footerHolder = FrameLayout(this)
        sheet.addView(footerHolder, LinearLayout.LayoutParams(-1, -2))

        lateinit var rebuild: () -> Unit
        rebuild = {
            val allCourses = state.active.courses
            val uniqueCount = allCourses.map { it.name }.distinct().size
            subtitleView?.text = "${state.active.name} · 共 $uniqueCount 门"
            subtitleView?.visibility = View.VISIBLE
            list.removeAllViews()
            footerHolder.removeAllViews()

            if (allCourses.isEmpty()) {
                list.addView(label("暂无课程", 15f, colors.muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(24), dp(16), dp(20))
                })
                val row = LinearLayout(this).apply {
                    addView(pillButton("截图导入", colors, primary = true, compact = true) {
                        dialog.dismiss()
                        openDocument(MainActivity.Document.IMAGE)
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                    addView(neutralButton("文件导入", colors, compact = true) {
                        dialog.dismiss()
                        openDocument(MainActivity.Document.FILE)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                footerHolder.addView(row)
            } else {
                allCourses.groupBy { it.name }.toSortedMap().forEach { (name, slots) ->
                    val sorted = slots.sortedWith(compareBy(CourseItem::weekday, CourseItem::startMin))
                    val first = sorted.first()
                    val accentColor = colors.courseAccent(first.color)

                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = rounded(colors.surfaceSubtle, 14)
                        clipToOutline = true

                        val head = LinearLayout(context).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(4), dp(6), dp(6), dp(6))
                            // 36dp hit target wrapping 16dp color dot
                            val colorBtn = FrameLayout(context).apply {
                                background = glassRipple(Color.TRANSPARENT, 18)
                                addView(View(context).apply {
                                    background = rounded(accentColor, 8)
                                }, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
                                setOnClickListener {
                                    CourseEditorDialog.pickColor(this@openCoursesLibrarySheet, first.color) { picked ->
                                        val updated = state.active.courses.map {
                                            if (it.name == name) it.copy(color = picked) else it
                                        }
                                        if (updateSemester(state.active.copy(courses = updated))) rebuild()
                                    }
                                }
                            }
                            addView(colorBtn, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(2) })

                            addView(label(name, 15.5f, colors.ink, bold = true).apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            }, LinearLayout.LayoutParams(0, -2, 1f))

                            addView(compactChip("+ 时段", colors.surface, colors.accent) {
                                dialog.dismiss()
                                editCourse(
                                    course = null,
                                    presetName = name,
                                    presetTeacher = first.teacher,
                                    presetColor = first.color,
                                )
                            }.apply {
                                textSize = 12f
                                setPadding(dp(8), dp(4), dp(8), dp(4))
                            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })

                            addView(TextView(context).apply {
                                text = "⋯"
                                textSize = 17f
                                setTextColor(colors.muted)
                                gravity = Gravity.CENTER
                                background = glassRipple(Color.TRANSPARENT, 14)
                                setOnClickListener {
                                    glassActionSheet(name, listOf("修改颜色", "删除整门课"), dangerIndices = setOf(1)) { which ->
                                        if (which == 0) {
                                            CourseEditorDialog.pickColor(this@openCoursesLibrarySheet, first.color) { picked ->
                                                val updated = state.active.courses.map {
                                                    if (it.name == name) it.copy(color = picked) else it
                                                }
                                                if (updateSemester(state.active.copy(courses = updated))) rebuild()
                                            }
                                        } else {
                                            glassConfirmSheet("删除「$name」？", "将删除该课程全部 ${sorted.size} 个时段。", "删除", danger = true) {
                                                val ids = sorted.map { it.id }.toSet()
                                                ids.forEach { CoursePhotoStore.deleteForCourse(this@openCoursesLibrarySheet, state.activeId, it) }
                                                if (updateSemester(state.active.copy(courses = state.active.courses.filterNot { it.id in ids }))) {
                                                    rebuild()
                                                }
                                            }
                                        }
                                    }
                                }
                            }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginStart = dp(2) })
                        }
                        addView(head)

                        sorted.forEach { slot ->
                            addDividerIfNeeded(colors, insetDp = 12)
                            val row = LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                background = glassRipple(Color.TRANSPARENT, 0)
                                setPadding(dp(14), dp(9), dp(12), dp(9))
                                setOnClickListener {
                                    dialog.dismiss()
                                    editCourse(slot)
                                }
                                val line1 = buildString {
                                    append(weekdayNames[slot.weekday - 1])
                                    append("  ")
                                    append(formatMin(slot.startMin))
                                    append("–")
                                    append(formatMin(slot.endMin))
                                    if (slot.room.isNotBlank()) append("  ·  ${slot.room}")
                                }
                                addView(label(line1, 13.5f, colors.ink).apply { fontFeatureSettings = "tnum" })
                                val line2 = listOfNotNull(
                                    "第${slot.weeks}周",
                                    slot.teacher.takeIf { it.isNotBlank() },
                                ).joinToString(" · ")
                                addView(label(line2, 12f, colors.muted).apply { setPadding(0, dp(2), 0, 0) })
                            }
                            addView(row)
                        }
                    }
                    list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                }

                footerHolder.addView(neutralButton("重新配色", colors, compact = true) {
                    val recolored = assignDistinctCourseColors(state.active.courses, recolorAll = true)
                    if (updateSemester(state.active.copy(courses = recolored))) {
                        message("已重新配色")
                        rebuild()
                    }
                }, LinearLayout.LayoutParams(-1, -2))
            }
        }
        rebuild()
    }
}

private fun MainActivity.minutePicker(title: String, current: Int, options: IntArray, onSave: (Int) -> Boolean) {
    val labels = options.map { if (it == 0) "准点提醒" else "$it 分钟" } + "自定义"
    val exact = options.indexOf(current)
    val preselect = if (exact >= 0) exact else labels.lastIndex
    glassSingleChoiceSheet(title, labels, preselect) { which ->
        if (which < options.size) {
            onSave(options[which])
        } else {
            numberDialog(title, current, options.first()..options.last(), onSave)
        }
    }
}

private fun MainActivity.numberDialog(title: String, initial: Int, range: IntRange, onSave: (Int) -> Boolean) {
    val body = form()
    val input = body.field("数值", initial.toString(), InputType.TYPE_CLASS_NUMBER, hint = "输入 ${range.first}–${range.last}")
    showForm(title, body) {
        val number = input.text.toString().trim().toIntOrNull()
        when {
            number == null || number !in range -> "请输入 ${range.first}–${range.last} 的数字"
            onSave(number) -> null
            else -> "保存失败"
        }
    }
}

private fun MainActivity.semesterName(create: Boolean) {
    val semester = state.active
    val body = form()
    val field = body.field("学期名称", if (create) "" else semester.name, hint = "例如 2026 秋")
    showForm(if (create) "新建学期" else "重命名学期", body) {
        val name = field.text.toString().trim()
        if (name.isEmpty()) return@showForm "请输入学期名称"
        val saved = if (create) {
            val new = PhoneStore.newSemester(name)
            selectSemester(state.copy(semesters = state.semesters + new, activeId = new.id))
        } else updateSemester(semester.copy(name = name))
        if (saved) null else "保存失败"
    }
}

private fun MainActivity.deleteSemester() {
    val semester = state.active
    glassConfirmSheet(
        title = "删除「${semester.name}」？",
        message = "将清空该学期全部课程，删除后无法恢复。",
        confirmText = "删除",
        danger = true,
    ) {
        val remaining = state.semesters.filterNot { it.id == semester.id }
            .ifEmpty { listOf(PhoneStore.newSemester("默认学期")) }
        CoursePhotoStore.deleteForSemester(this, semester.id)
        selectSemester(state.copy(semesters = remaining, activeId = remaining.first().id))
    }
}

private fun MainActivity.fetchHolidays() {
    val body = form()
    val year = body.field("年份", LocalDate.now().year.toString(), InputType.TYPE_CLASS_NUMBER, hint = "例如 2026")
    showForm("更新节假日", body) {
        val value = year.text.toString().toIntOrNull()
        if (value == null || value !in 1900..9999) return@showForm "年份格式有误"
        background("更新中…", { PhoneStore.fetchOnlineHolidays(value) }, title = "更新节假日") { (holidays, workdays) ->
            val prefix = "$value-"
            val next = state.copy(
                holidays = state.holidays.filterNot { it.startsWith(prefix) }.toSet() + holidays,
                workdays = state.workdays.filterNot { it.startsWith(prefix) }.toSet() + workdays,
            )
            if (commit(next)) message("已更新 $value 年节假日")
        }
        null
    }
}
