package com.owc.phone

import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.owc.shared.CourseItem
import com.owc.shared.WatchConfig
import com.owc.shared.formatMin
import java.time.LocalDate

internal fun MainActivity.coursesPage(body: LinearLayout, animate: Boolean) = with(body) {
    val allCourses = state.active.courses
    val uniqueCount = allCourses.map { it.name }.distinct().size
    val topRow = LinearLayout(this@coursesPage).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(4), dp(2), dp(14))
        val left = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("课程管理", 32f, colors.ink, bold = true))
            addView(label("${state.active.name} · $uniqueCount 门课 · ${allCourses.size} 个时段", 14.5f, colors.muted, bold = true).apply {
                setPadding(0, dp(4), 0, 0)
            })
        }
        addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        addView(pillButton("+ 添加", colors, primary = true) { editCourse(null) }.apply {
            minHeight = dp(42)
            setPadding(dp(18), dp(8), dp(18), dp(8))
        })
    }
    addView(topRow)

    if (allCourses.isEmpty()) {
        cardGroup(colors) {
            addView(label("暂无课程，点右上角添加或去「更多」导入课表。", 16f, colors.muted, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(38), dp(20), dp(38))
            })
        }
    } else {
        var idx = 0
        if (state.mergeSameNameCourses) {
            allCourses.groupBy { it.name }.toSortedMap().forEach { (name, slots) ->
                val sorted = slots.sortedWith(compareBy(CourseItem::weekday, CourseItem::startMin))
                val accentColor = colors.courseAccent(sorted.first().color)
                val card = LinearLayout(this@coursesPage).apply {
                    orientation = LinearLayout.VERTICAL
                    background = glassDrawable(colors, 22)
                    elevation = dp(if (colors.night) 0 else 2).toFloat()
                    clipToOutline = true

                    val head = LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(16), dp(15), dp(14), dp(12))
                        addView(View(context).apply {
                            background = rounded(accentColor, 3)
                        }, LinearLayout.LayoutParams(dp(5), dp(24)).apply { marginEnd = dp(12) })
                        addView(label(name, 19f, colors.ink, bold = true).apply {
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(badgeChip("${sorted.size}时段", colors.accentSoft, colors.accent),
                            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
                        addView(badgeChip("改色", colors.glassAlt, colors.ink, colors.border) {
                            CourseEditorDialog.pickColor(this@coursesPage, sorted.first().color) { picked ->
                                val updated = state.active.courses.map {
                                    if (it.name == name) it.copy(color = picked) else it
                                }
                                updateSemester(state.active.copy(courses = updated))
                            }
                        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
                    }
                    addView(head)

                    sorted.forEach { slot ->
                        addDividerIfNeeded(colors)
                        val row = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            background = glassRipple(Color.TRANSPARENT, 0)
                            setPadding(dp(20), dp(12), dp(16), dp(12))
                            attachSpringPress()
                            setOnClickListener { editCourse(slot) }
                            addView(label("${weekdayNames[slot.weekday - 1]}  ${formatMin(slot.startMin)}–${formatMin(slot.endMin)}" +
                                (if (slot.room.isNotBlank()) "  ·  @${slot.room}" else ""),
                                15f, colors.ink, bold = true).apply {
                                fontFeatureSettings = "tnum"
                            })
                            val sub = listOf(
                                "第 ${slot.weeks} 周",
                                slot.teacher.takeIf { it.isNotBlank() }?.let { "教师 $it" },
                            ).filterNotNull().joinToString("  ·  ")
                            addView(label(sub, 13.5f, colors.muted).apply { setPadding(0, dp(3), 0, 0) })
                        }
                        addView(row, LinearLayout.LayoutParams(-1, -2))
                    }
                }
                if (animate) card.animateStagger(idx++)
                addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(6)
                    bottomMargin = dp(8)
                })
            }
        } else {
            allCourses.sortedWith(compareBy(CourseItem::weekday, CourseItem::startMin, CourseItem::name)).forEach { item ->
                timelineCard(
                    item,
                    "${weekdayNames[item.weekday - 1]} · ${courseDetails(item)}\n第 ${item.weeks} 周",
                    showName = true,
                    staggerIndex = if (animate) idx++ else -1,
                )
            }
        }
    }

    sectionTitle("显示方式", colors)
    cardGroup(colors) {
        settingToggle(
            title = "合并同名课程",
            colors = colors,
            checked = state.mergeSameNameCourses,
            subtitle = "默认开启：同名课程合并为一张卡片，周课表连续节次也会合并显示",
        ) { value ->
            commit(state.copy(mergeSameNameCourses = value), redraw = true)
        }
        if (allCourses.isNotEmpty()) {
            settingRow("一键自动分色", colors, subtitle = "按课程名称重新分配互不相同的主题色") {
                val recolored = assignDistinctCourseColors(state.active.courses, recolorAll = true)
                if (updateSemester(state.active.copy(courses = recolored))) message("已为全部课程自动分色")
            }
        }
    }
}

internal fun MainActivity.morePage(body: LinearLayout, animate: Boolean) = with(body) {
    addView(label("更多与同步", 32f, colors.ink, bold = true).apply { setPadding(dp(2), dp(4), dp(2), dp(16)) })

    val syncHero = LinearLayout(this@morePage).apply {
        orientation = LinearLayout.VERTICAL
        background = glassDrawable(colors, 24)
        elevation = dp(if (colors.night) 0 else 3).toFloat()
        setPadding(dp(20), dp(18), dp(20), dp(18))
        addView(label("手表蓝牙同步", 19f, colors.ink, bold = true))
        val hintText = if (state.lastWatchAddress.isNotBlank()) {
            val label = state.lastWatchName.ifBlank { state.lastWatchAddress }
            "上次同步：$label · 请在手表打开「蓝牙接收课表」"
        } else {
            "在 OPPO Watch 2 打开「蓝牙接收课表」，支持已配对手表直传与 BLE 发现"
        }
        addView(label(hintText, 14f, colors.muted).apply {
            setPadding(0, dp(5), 0, dp(14))
        })
        if (state.lastWatchAddress.isNotBlank()) {
            val name = state.lastWatchName.ifBlank { "上次手表" }
            addView(pillButton("一键直连 · $name", colors, primary = true) { quickSyncLastWatch(test = false) },
                LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(10) })
        }
        val buttons = LinearLayout(context).apply {
            addView(
                pillButton(if (state.lastWatchAddress.isNotBlank()) "选择其他手表" else "发送到手表",
                    colors, primary = state.lastWatchAddress.isBlank()) { findWatch(test = false) },
                LinearLayout.LayoutParams(0, dp(48), 1.35f).apply { marginEnd = dp(10) },
            )
            addView(tonalButton("测试提醒", colors) { findWatch(test = true) },
                LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        addView(buttons)
    }
    if (animate) syncHero.animateStagger(0)
    addView(syncHero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

    sectionTitle("外观与显示", colors)
    cardGroup(colors) {
        val themeBox = LinearLayout(this@morePage).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            addView(label("深浅色模式", 16.5f, colors.ink, bold = true))
            addView(label("一键切换浅色玻璃、深色玻璃或跟随系统", 13.5f, colors.muted).apply {
                setPadding(0, dp(3), 0, dp(12))
            })
            val seg = LinearLayout(context).apply {
                background = rounded(colors.glassAlt, 16, colors.border)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                val modes = listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色")
                for ((key, title) in modes) {
                    val selected = state.themeMode == key
                    addView(TextView(context).apply {
                        text = title
                        textSize = 14.5f
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        setTextColor(if (selected) colors.onAccent else colors.ink)
                        background = if (selected) gradientRipple(colors.accent, colors.accentEnd, 13)
                        else glassRipple(Color.TRANSPARENT, 13)
                        setPadding(dp(8), dp(10), dp(8), dp(10))
                        attachSpringPress()
                        setOnClickListener { switchThemeMode(key) }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
            }
            addView(seg, LinearLayout.LayoutParams(-1, -2))
        }
        addView(themeBox)
        settingToggle("显示周末（周六/周日）", colors, hasWeekend(), subtitle = "关闭后周课表仅展示周一至周五，每列更宽更醒目") { value ->
            toggleWeekend(value)
        }
        settingToggle("合并同名课程", colors, state.mergeSameNameCourses, subtitle = "默认开启，合并课程列表卡片与周课表连续同名节次") { value ->
            commit(state.copy(mergeSameNameCourses = value), redraw = false)
        }
        settingToggle("周课表显示非本周课程", colors, state.showNonCurrentWeek) { value ->
            commit(state.copy(showNonCurrentWeek = value), redraw = false)
        }
    }.also { if (animate) it.animateStagger(1) }

    val cfg = state.watchConfig
    fun watch(transform: (WatchConfig) -> WatchConfig, redraw: Boolean = false) =
        commit(state.copy(watchConfig = transform(state.watchConfig)), redraw)

    sectionTitle("手表提醒与显示", colors)
    cardGroup(colors) {
        settingRow(
            "提前提醒",
            colors,
            subtitle = "提醒时段内每次亮屏自动显示课程，息屏跟随手表系统策略",
            trailing = if (cfg.leadMinutes == 0) "不提前" else "${cfg.leadMinutes} 分钟",
        ) {
            minutePicker("手表提前提醒", cfg.leadMinutes, WatchConfig.LEAD_MINUTE_OPTIONS) { value ->
                watch({ it.copy(leadMinutes = value) }, true)
            }
        }
        settingToggle("震动提醒", colors, cfg.vibrate) { value -> watch({ it.copy(vibrate = value) }) }
        settingToggle("主屏显示教室", colors, cfg.showRoom) { value -> watch({ it.copy(showRoom = value) }) }
        settingToggle("主屏显示周次", colors, cfg.showWeek) { value -> watch({ it.copy(showWeek = value) }) }
    }.also { if (animate) it.animateStagger(2) }

    sectionTitle("导入与导出", colors)
    cardGroup(colors) {
        settingRow("截图智能识别导入（离线 OCR）", colors, subtitle = "自动识别边框、课程名、教室、教师与周次") {
            openDocument(MainActivity.Document.IMAGE)
        }
        settingRow("文件导入课表", colors, subtitle = "支持 WakeUp / ICS / JSON / Markdown / CSV") {
            openDocument(MainActivity.Document.FILE)
        }
        settingToggle("合并模式导入", colors, mergeImport, subtitle = "关闭时导入将替换当前学期课表") { value ->
            mergeImport = value
            true
        }
        settingRow("导出课表", colors, subtitle = "支持 OWC JSON / Markdown / ICS") {
            glassActionSheet("选择导出格式", listOf("OWC JSON (.json)", "Markdown (.md)", "iCalendar (.ics)")) { i ->
                openDocument(when (i) {
                    0 -> MainActivity.Document.JSON
                    1 -> MainActivity.Document.MARKDOWN
                    else -> MainActivity.Document.ICS
                })
            }
        }
    }.also { if (animate) it.animateStagger(3) }

    sectionTitle("学期与周次", colors)
    cardGroup(colors) {
        settingRow("当前学期", colors, trailing = state.active.name) { chooseSemester() }
        settingRow("本学期总周数", colors, subtitle = "默认 18 周，影响周课表范围与新建课程默认周次", trailing = "共 ${state.active.totalWeeks} 周") {
            editTotalWeeks()
        }
        settingRow("第 1 周周一", colors, subtitle = "支持按系统时间自动推算或按当前周反向推算", trailing = state.active.startDate) {
            editSemesterStartMenu()
        }
        settingRow("校准今天是第几周", colors, trailing = "第${currentWeek()}周") { calibrateCurrentWeek() }
        settingRow("每天节数与作息时间", colors, subtitle = "可增减每天上课节数（4–16 节）并调整起止时间", trailing = "${state.active.periods.size} 节") {
            editPeriods()
        }
        settingRow("管理学期", colors, subtitle = "新建、重命名或删除当前学期") {
            glassActionSheet("学期管理", listOf("新建学期", "重命名当前学期", "删除当前学期")) { i ->
                when (i) {
                    0 -> semesterName(create = true)
                    1 -> semesterName(create = false)
                    2 -> deleteSemester()
                }
            }
        }
    }.also { if (animate) it.animateStagger(4) }

    sectionTitle("法定节假日与手机通知", colors)
    cardGroup(colors) {
        settingToggle("节假日自动跳课", colors, cfg.skipHolidays, subtitle = "手机与手表同步跳过法定节假日") { value ->
            watch({ it.copy(skipHolidays = value) })
        }
        settingRow("联网更新法定节假日", colors, trailing = "${state.holidays.size} 天") { fetchHolidays() }
        settingToggle(
            "手机灵动岛课程通知",
            colors,
            state.phoneNotifyEnabled,
            subtitle = "课前弹出实况灵动岛（适配 Android 16 实况通知 / 流体云 / 超级岛），上课全程进度追踪，下课自动收起",
        ) { value ->
            val saved = commit(state.copy(phoneNotifyEnabled = value), redraw = false)
            if (saved && value) withPermissions(notificationPermissions()) {
                PhoneAlarm.reschedule(this@morePage)
                if (!PhoneAlarm.canNotify(this@morePage)) message("请在系统设置中允许通知")
                else if (PhoneAlarm.canPostPromoted(this@morePage) == false) {
                    message("请在「实况灵动岛权限」中允许实况显示")
                }
            } else if (saved && !value) {
                PhoneAlarm.cancelLiveIsland(this@morePage)
            }
            saved
        }
        settingRow("手机提前提醒", colors, trailing = if (state.phoneLeadMinutes == 0) "不提前" else "${state.phoneLeadMinutes} 分钟") {
            minutePicker("手机提前提醒", state.phoneLeadMinutes, WatchConfig.LEAD_MINUTE_OPTIONS) {
                commit(state.copy(phoneLeadMinutes = it))
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val exactAlarmsAllowed = PhoneAlarm.canScheduleExactAlarms(this@morePage)
            settingRow(
                "准时提醒权限",
                colors,
                subtitle = "允许「闹钟和提醒」，让课程通知按设定时间发送",
                trailing = if (exactAlarmsAllowed) "已开启" else "去开启",
            ) {
                if (!PhoneAlarm.openExactAlarmSettings(this@morePage)) {
                    message("请在系统设置的「闹钟和提醒」中允许 OWC 课表")
                }
            }
        }
        val promotedState = PhoneAlarm.canPostPromoted(this@morePage)
        settingRow(
            title = if (PhoneAlarm.isLiveIslandSupportedApi()) "实况灵动岛权限设置" else "通知渠道与锁屏显示设置",
            colors = colors,
            subtitle = if (PhoneAlarm.isLiveIslandSupportedApi()) {
                "开启系统实况通知（流体云 / 超级岛 / 状态栏胶囊）以获得最佳效果"
            } else {
                "开启锁屏显示与悬浮通知以获得实时课程卡片体验"
            },
            trailing = when (promotedState) {
                true -> "已开启"
                false -> "去开启"
                null -> null
            },
        ) {
            PhoneAlarm.openPromotionOrChannelSettings(this@morePage)
        }
        settingRow("预览灵动岛效果", colors, subtitle = "立即发送一条 2 分钟实时课程灵动岛预览") {
            withPermissions(notificationPermissions()) {
                message(PhoneAlarm.showPreviewIsland(this@morePage))
            }
        }
    }.also { if (animate) it.animateStagger(5) }

    val (photoCount, photoBytes) = CoursePhotoStore.stats(this@morePage)
    sectionTitle("课程照片备注", colors)
    cardGroup(colors) {
        settingRow(
            title = "删除全部课程照片",
            colors = colors,
            subtitle = if (photoCount > 0) {
                "共 $photoCount 张照片备注（占用 ${CoursePhotoStore.formatBytes(photoBytes)}），均保存在应用私有空间"
            } else {
                "暂无课程照片 · 单击课程卡片可拉起系统原生相机拍照，相册导入使用隐私安全模式"
            },
            trailing = if (photoCount > 0) "$photoCount 张" else "0 张",
        ) {
            if (photoCount == 0) {
                message("当前没有已保存的课程照片")
            } else {
                glassConfirmSheet(
                    title = "删除全部课程照片？",
                    message = "将永久清空全部 $photoCount 张课程照片备注（释放 ${CoursePhotoStore.formatBytes(photoBytes)}），不会影响系统相册原图。",
                    confirmText = "全部删除",
                    danger = true,
                ) {
                    val removed = CoursePhotoStore.deleteAll(this@morePage)
                    updateAllWidgets(this@morePage)
                    render(keepScroll = true, animate = false)
                    message("已删除全部 $removed 张课程照片")
                }
            }
        }
    }.also { if (animate) it.animateStagger(6) }
}

private fun MainActivity.minutePicker(title: String, current: Int, options: IntArray, onSave: (Int) -> Boolean) {
    val labels = options.map { if (it == 0) "0 分钟（准点提醒）" else "$it 分钟" } + "自定义分钟…"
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
    val input = body.field("输入 ${range.first}–${range.last}", initial.toString(), InputType.TYPE_CLASS_NUMBER)
    showForm(title, body) {
        val number = input.text.toString().trim().toIntOrNull()
        when {
            number == null || number !in range -> "请输入 ${range.first}–${range.last} 之间的整数"
            onSave(number) -> null
            else -> "未能保存"
        }
    }
}

private fun MainActivity.chooseSemester() {
    val semesters = state.semesters
    glassSingleChoiceSheet("切换学期", semesters.map { it.name }, semesters.indexOf(state.active)) { i ->
        selectSemester(state.copy(activeId = semesters[i].id))
    }
}

private fun MainActivity.semesterName(create: Boolean) {
    val semester = state.active
    val body = form()
    val field = body.field("学期名称", if (create) "" else semester.name)
    showForm(if (create) "新建学期" else "重命名学期", body) {
        val name = field.text.toString().trim()
        if (name.isEmpty()) return@showForm "请输入学期名称"
        val saved = if (create) {
            val new = PhoneStore.newSemester(name)
            selectSemester(state.copy(semesters = state.semesters + new, activeId = new.id))
        } else updateSemester(semester.copy(name = name))
        if (saved) null else "未能保存学期"
    }
}

private fun MainActivity.deleteSemester() {
    val semester = state.active
    val last = state.semesters.size == 1
    glassConfirmSheet(
        title = "删除 ${semester.name}？",
        message = if (last) "该学期的课程将被删除，并新建一个空学期。" else "该学期的所有课程将被删除。",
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
    val year = body.field("年份", LocalDate.now().year.toString(), InputType.TYPE_CLASS_NUMBER)
    showForm("联网更新法定节假日", body) {
        val value = year.text.toString().toIntOrNull()
        if (value == null || value !in 1900..9999) return@showForm "请输入四位年份"
        background("正在下载法定节假日…", { PhoneStore.fetchOnlineHolidays(value) }) { (holidays, workdays) ->
            val prefix = "$value-"
            val next = state.copy(
                holidays = state.holidays.filterNot { it.startsWith(prefix) }.toSet() + holidays,
                workdays = state.workdays.filterNot { it.startsWith(prefix) }.toSet() + workdays,
            )
            if (commit(next)) message("已更新 $value 年节假日和调休")
        }
        null
    }
}
