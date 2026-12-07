package com.owc.phone

import android.app.DatePickerDialog
import android.graphics.Color
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.owc.shared.ScheduleEngine
import com.owc.shared.formatMin
import com.owc.shared.parseMin
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

internal fun MainActivity.todayPage(body: LinearLayout, animate: Boolean) = with(body) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val now = System.currentTimeMillis()
    val payload = PhoneStore.toWatchPayload(state)
    val todayCourses = payload.classesFrom(today, zone, today).toList()
    val next = payload.classesFrom(today, zone).firstOrNull { it.endEpochMs > now }
    val realWeek = currentWeek(today)
    val weekLabel = if (realWeek > 0) "第${realWeek}周" else "未开学"

    val topRow = LinearLayout(this@todayPage).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(4), dp(2), dp(18))
        val left = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("${today.monthValue}月${today.dayOfMonth}日 ${weekdayNames[today.dayOfWeek.value - 1]}",
                32f, colors.ink, bold = true))
            addView(label(state.active.name, 15f, colors.muted, bold = true).apply { setPadding(0, dp(4), 0, 0) })
        }
        addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        val themeLabel = if (colors.night) "浅色" else "深色"
        addView(badgeChip(themeLabel, colors.glass, colors.ink, colors.rim) {
            cycleQuickTheme()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        addView(badgeChip(weekLabel, colors.glass, colors.accent, colors.rim) {
            week = realWeek.coerceIn(1, maxWeeks())
            tab = 1
            render(animate = true)
        })
    }
    addView(topRow)

    val hero = LinearLayout(this@todayPage).apply {
        orientation = LinearLayout.VERTICAL
        background = heroGlass(colors, 26)
        elevation = dp(if (colors.night) 2 else 6).toFloat()
        setPadding(dp(22), dp(24), dp(22), dp(24))
        attachSpringPress()
        if (next == null) {
            addView(badgeChip("轻松时刻", 0x33ffffff, Color.WHITE), LinearLayout.LayoutParams(-2, -2))
            addView(label("近期暂无待上课程", 26f, Color.WHITE, bold = true).apply {
                setPadding(0, dp(14), 0, dp(6))
            })
            addView(label(if (state.active.courses.isEmpty()) "支持离线截图识课或主流课表导入" else "享受自由时光吧",
                15f, 0xe6ffffff.toInt()))
        } else {
            val statusText = when {
                next.date == today && now >= next.startEpochMs -> "上课中"
                next.date == today -> {
                    val mins = ((next.startEpochMs - now + 59_999) / 60_000).toInt()
                    if (mins >= 60) "${mins / 60}小时${mins % 60}分钟后" else "${mins}分钟后上课"
                }
                next.date == today.plusDays(1) -> "明日首节"
                else -> "${next.date.monthValue}月${next.date.dayOfMonth}日"
            }
            val topMeta = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(badgeChip(statusText, 0x38ffffff, Color.WHITE))
                addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                addView(label("${formatMin(next.course.startMin)} – ${formatMin(next.course.endMin)}",
                    17f, 0xf7ffffff.toInt(), bold = true).apply { fontFeatureSettings = "tnum" })
            }
            addView(topMeta)
            addView(label(next.course.name, 29f, Color.WHITE, bold = true).apply {
                setPadding(0, dp(14), 0, dp(8))
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            val meta = listOf(next.course.room.takeIf { it.isNotBlank() }?.let { "@${it}" },
                next.course.teacher.takeIf { it.isNotBlank() }?.let { "教师 $it" })
                .filterNotNull().joinToString("  ·  ")
            val heroPhotos = CoursePhotoStore.photosForOccurrence(
                this@todayPage, state.activeId, next.course, next.week, state.active.courses, state.mergeSameNameCourses,
            )
            val bottomRow = LinearLayout(context).apply {
                gravity = Gravity.BOTTOM
                val metaCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    if (meta.isNotBlank()) addView(label(meta, 16f, 0xebffffff.toInt(), bold = true))
                    addView(label(
                        if (heroPhotos.isNotEmpty()) "轻点卡片继续拍照 · 点右下角管理照片" else "轻点卡片快速拍照备注",
                        12f, 0xb8ffffff.toInt(),
                    ).apply { setPadding(0, dp(if (meta.isNotBlank()) 6 else 2), 0, 0) })
                }
                addView(metaCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
                if (heroPhotos.isNotEmpty()) {
                    addView(
                        buildPhotoThumbBadge(
                            photos = heroPhotos,
                            sizeDp = 50,
                            radiusDp = 14,
                            borderColor = 0xd8ffffff.toInt(),
                            countBg = 0xcc0a84ff.toInt(),
                        ) {
                            openCoursePhotosSheet(next.course, next.week)
                        },
                        LinearLayout.LayoutParams(-2, -2),
                    )
                } else {
                    addView(badgeChip("相册", 0x38ffffff, Color.WHITE) {
                        launchPrivacyPhotoPicker(next.course, next.week)
                    })
                }
            }
            addView(bottomRow, LinearLayout.LayoutParams(-1, -2))
            setOnClickListener { launchNativeCameraForCourse(next.course, next.week) }
        }
    }
    addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

    if (state.active.courses.isEmpty()) {
        val quickRow = LinearLayout(this@todayPage).apply {
            setPadding(0, dp(6), 0, dp(4))
            addView(pillButton("截图识别导入", colors, primary = true) { openDocument(MainActivity.Document.IMAGE) },
                LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(10) })
            addView(tonalButton("文件导入", colors) { openDocument(MainActivity.Document.FILE) },
                LinearLayout.LayoutParams(0, dp(50), 1f))
        }
        addView(quickRow)
    }

    sectionTitle("今日行程（${todayCourses.size}）", colors)
    if (todayCourses.isEmpty()) {
        val holiday = ScheduleEngine.isOffDay(today, state.holidays, state.watchConfig.skipHolidays) &&
            today.toString() !in state.workdays
        cardGroup(colors) {
            addView(label(if (holiday) "法定节假日，今日自动停课" else "今天没有排课", 16.5f, colors.muted, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(36), dp(20), dp(36))
            })
        }
    } else {
        todayCourses.forEachIndexed { idx, item ->
            val photos = CoursePhotoStore.photosForOccurrence(
                this@todayPage, state.activeId, item.course, item.week, state.active.courses, state.mergeSameNameCourses,
            )
            val corner: View = if (photos.isNotEmpty()) {
                buildPhotoThumbBadge(
                    photos = photos,
                    sizeDp = 44,
                    radiusDp = 12,
                    borderColor = colors.rim,
                    countBg = colors.accent,
                ) {
                    openCoursePhotosSheet(item.course, item.week)
                }
            } else {
                badgeChip("相册", colors.glassAlt, colors.muted, colors.border) {
                    launchPrivacyPhotoPicker(item.course, item.week)
                }
            }
            timelineCard(
                course = item.course,
                subtitle = courseDetails(item.course),
                staggerIndex = if (animate) idx else -1,
                onClick = { launchNativeCameraForCourse(item.course, item.week) },
                bottomRightView = corner,
            )
        }
    }

    val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val transition = next?.let {
        if (it.startEpochMs > now) it.startEpochMs else it.endEpochMs
    } ?: midnight
    val minuteTick = now + (60_000L - now % 60_000L)
    clock.postDelayed(refreshToday, (minOf(midnight, transition, minuteTick) - now).coerceAtLeast(1000))
}

internal fun MainActivity.weekPage(): LinearLayout {
    val semester = state.active
    val today = LocalDate.now()
    val realWeek = currentWeek(today)
    val isCurrentWeek = week == realWeek
    val weekMonday = LocalDate.parse(semester.startDate).plusWeeks(week - 1L)
    val weekendOn = hasWeekend(semester.visibleDays)

    val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val toolbar = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(12), dp(12), dp(6))

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val line = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label("第${week}周", 27f, colors.ink, bold = true).apply {
                    fontFeatureSettings = "tnum"
                    setOnClickListener { jumpWeekDialog() }
                })
                val statusChip = if (isCurrentWeek) {
                    badgeChip("本周", colors.accentSoft, colors.accent, colors.rim) { calibrateCurrentWeek() }
                } else {
                    badgeChip("回本周", colors.warnSoft, colors.warnInk) {
                        val dir = if (realWeek > week) 1 else -1
                        week = realWeek.coerceIn(1, maxWeeks())
                        render(animate = true, slideDir = dir)
                    }
                }
                addView(statusChip, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            }
            addView(line)
            addView(label("${semester.name} · 单击拍照 · 双击编辑 · 长按复制", 12.5f, colors.muted).apply {
                setPadding(0, dp(2), 0, 0)
                setOnClickListener { editSemesterStartMenu() }
            })
        }
        addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))

        addView(badgeChip(
            if (weekendOn) "周末 开" else "周末 关",
            if (weekendOn) colors.accentSoft else colors.glass,
            if (weekendOn) colors.accent else colors.muted,
            colors.rim,
        ) {
            toggleWeekend(!weekendOn)
        }.apply {
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })

        addView(badgeChip("+ 加课", colors.accent, colors.onAccent) { editCourse(null) }.apply {
            setPadding(dp(12), dp(7), dp(12), dp(7))
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })

        addView(badgeChip("⋯", colors.glass, colors.ink, colors.rim) { weekOptions() }.apply {
            setPadding(dp(11), dp(7), dp(11), dp(7))
        })
    }
    page.addView(toolbar)

    page.addView(WeekGridView(
        context = this,
        semesterId = semester.id,
        week = week,
        weekMonday = weekMonday,
        today = today,
        periods = semester.periods,
        visibleDays = semester.visibleDays,
        allCourses = semester.courses,
        showNonCurrentWeek = state.showNonCurrentWeek,
        mergeSameNameCourses = state.mergeSameNameCourses,
        holidays = state.holidays,
        workdays = state.workdays,
        skipHolidays = state.watchConfig.skipHolidays,
        onPeriods = ::editPeriods,
        onHeader = ::weekOptions,
        onCamera = { items ->
            launchNativeCameraForCourse(items.first(), week)
        },
        onOpenPhotos = { items ->
            openCoursePhotosSheet(items.first(), week, items.map { it.id }.toSet())
        },
        onEdit = { items ->
            if (items.size <= 1) {
                editCourse(items.first(), photoWeek = week)
            } else {
                val labels = items.map { "${it.name} · ${formatMin(it.startMin)}–${formatMin(it.endMin)} ${it.room}".trim() }
                glassActionSheet("选择要编辑的课程时段", labels, "该位置包含 ${items.size} 个时段") { idx ->
                    editCourse(items[idx], photoWeek = week)
                }
            }
        },
        onDragCopy = { source, targetWeekday, startMin, endMin ->
            val latest = state.active
            val copy = source.copy(
                id = UUID.randomUUID().toString(),
                weekday = targetWeekday,
                startMin = startMin,
                endMin = endMin,
            )
            if (updateSemester(latest.copy(courses = latest.courses + copy))) {
                message("已复制「${source.name}」到 ${weekdayNames[targetWeekday - 1]} ${formatMin(startMin)}–${formatMin(endMin)}")
            }
        },
        onEmptySlot = { weekday, period ->
            CourseEditorDialog.show(
                activity = this,
                periods = semester.periods,
                course = null,
                initialWeekday = weekday,
                initialStartMin = period.startMin,
                initialEndMin = period.endMin,
                totalWeeks = semester.totalWeeks,
                defaultColor = nextDistinctCourseColor(semester.courses),
            ) { item -> updateSemester(semester.copy(courses = semester.courses + item)) }
        },
        onSwipeWeek = { delta ->
            val target = (week + delta).coerceIn(1, maxWeeks())
            if (target != week) {
                week = target
                render(animate = true, slideDir = delta)
            }
        },
    ), LinearLayout.LayoutParams(-1, 0, 1f))
    return page
}

internal fun MainActivity.jumpWeekDialog() {
    val total = maxWeeks()
    val realWeek = currentWeek().coerceIn(1, total)
    val labels = (1..total).map { if (it == realWeek) "第${it}周（本周）" else "第${it}周" }
    glassSingleChoiceSheet("切换查看周次（共${total}周）", labels, (week - 1).coerceIn(0, total - 1)) { which ->
        val target = which + 1
        val dir = if (target > week) 1 else -1
        week = target
        render(animate = true, slideDir = dir)
    }
}

internal fun MainActivity.editTotalWeeks() {
    val options = (1..30).map { "共 $it 周" }
    glassSingleChoiceSheet("设置本学期总周数", options, (state.active.totalWeeks - 1).coerceIn(0, 29)) { which ->
        val total = which + 1
        if (updateSemester(state.active.copy(totalWeeks = total))) {
            week = week.coerceIn(1, total)
            render(keepScroll = true, animate = false)
            message("已设置本学期共 $total 周")
        }
    }
}

internal fun MainActivity.calibrateCurrentWeek() {
    val today = LocalDate.now()
    val total = maxWeeks()
    val realWeek = currentWeek(today).coerceIn(1, total)
    val labels = (1..total).map { wk ->
        val start = PhoneStore.startDateForCurrentWeek(wk, today)
        "今天是第${wk}周（推算第1周周一：$start）"
    }
    glassSingleChoiceSheet("校准当前周（自动推算第1周）", labels, realWeek - 1) { which ->
        val targetWeek = which + 1
        val start = PhoneStore.startDateForCurrentWeek(targetWeek, today)
        applySemesterStart(start, "已推算第1周周一：$start，已跳转到第${targetWeek}周")
    }
}

internal fun MainActivity.autoInferSemesterStart() {
    val today = LocalDate.now()
    val inferred = PhoneStore.inferSemesterStart(today)
    val wk = ScheduleEngine.weekNumber(inferred, today).coerceIn(1, maxWeeks())
    applySemesterStart(inferred, "已按系统时间推算第1周：$inferred，当前为第${wk}周")
}

private fun MainActivity.applySemesterStart(monday: LocalDate, toast: String) {
    val semester = state.active
    val ok = selectSemester(state.copy(semesters = state.semesters.map {
        if (it.id == semester.id) it.copy(startDate = monday.toString()) else it
    }))
    if (ok) message(toast)
}

internal fun MainActivity.editSemesterStartMenu() {
    val today = LocalDate.now()
    val inferred = PhoneStore.inferSemesterStart(today)
    val inferredWk = ScheduleEngine.weekNumber(inferred, today).coerceIn(1, maxWeeks())
    glassActionSheet(
        title = "设置第 1 周周一",
        items = listOf(
            "按系统时间自动推算（$inferred · 第${inferredWk}周）",
            "指定今天是第几周（反向推算第1周）",
            "手动选择第 1 周日期",
        ),
        subtitle = "当前设置：${state.active.startDate}（今日为第${currentWeek(today)}周）",
    ) { which ->
        when (which) {
            0 -> autoInferSemesterStart()
            1 -> calibrateCurrentWeek()
            2 -> editSemesterStart()
        }
    }
}

internal fun MainActivity.editSemesterStart() {
    val semester = state.active
    val old = LocalDate.parse(semester.startDate)
    DatePickerDialog(this, { _, year, month, day ->
        val picked = LocalDate.of(year, month + 1, day)
        val monday = picked.minusDays(picked.dayOfWeek.value - 1L)
        if (monday != picked) message("已自动对齐至该周周一：$monday")
        selectSemester(state.copy(semesters = state.semesters.map {
            if (it.id == semester.id) it.copy(startDate = monday.toString()) else it
        }))
    }, old.year, old.monthValue - 1, old.dayOfMonth).apply { setTitle("选择第 1 周日期") }.show()
}

internal fun MainActivity.weekOptions() {
    val nonWeekLabel = if (state.showNonCurrentWeek) "隐藏非本周课程" else "显示非本周课程"
    val weekendLabel = if (hasWeekend()) "关闭周末显示（仅周一至周五）" else "开启周末显示（含周六周日）"
    val mergeLabel = if (state.mergeSameNameCourses) "关闭合并同名课程" else "开启合并同名课程"
    glassActionSheet(
        "周课表设置",
        listOf(
            "按系统时间自动推算第1周并跳转",
            "校准今天是第几周",
            "设置本学期总周数（当前 ${state.active.totalWeeks} 周）",
            "设置每天节数与作息时间（当前 ${state.active.periods.size} 节）",
            "切换到指定周",
            weekendLabel,
            nonWeekLabel,
            mergeLabel,
            "自定义显示的星期",
            "手动选择第 1 周日期",
        ),
    ) { which ->
        when (which) {
            0 -> autoInferSemesterStart()
            1 -> calibrateCurrentWeek()
            2 -> editTotalWeeks()
            3 -> editPeriods()
            4 -> jumpWeekDialog()
            5 -> toggleWeekend(!hasWeekend())
            6 -> commit(state.copy(showNonCurrentWeek = !state.showNonCurrentWeek))
            7 -> commit(state.copy(mergeSameNameCourses = !state.mergeSameNameCourses))
            8 -> visibleDays()
            9 -> editSemesterStart()
        }
    }
}

private fun MainActivity.visibleDays() {
    val checked = BooleanArray(7) { it + 1 in state.active.visibleDays }
    glassMultiChoiceSheet("显示的星期", weekdayNames, checked) { result ->
        val selected = (1..7).filter { result[it - 1] }.toSet()
        if (selected.isEmpty()) "请至少显示一天"
        else if (updateSemester(state.active.copy(visibleDays = selected))) null else "保存失败"
    }
}

internal fun MainActivity.editPeriods() {
    val semester = state.active
    val body = form()
    var draftPeriods = semester.periods.toMutableList()
    val fields = mutableListOf<Pair<EditText, EditText>>()
    val rowsHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    lateinit var countLabel: TextView

    fun captureEdits() {
        for (i in fields.indices) {
            if (i < draftPeriods.size) {
                val s = parseMin(fields[i].first.text.toString())
                val e = parseMin(fields[i].second.text.toString())
                if (s != null && e != null && s < e) {
                    draftPeriods[i] = draftPeriods[i].copy(startMin = s, endMin = e)
                }
            }
        }
    }

    fun rebuildRows() {
        countLabel.text = "每天 ${draftPeriods.size} 节"
        rowsHost.removeAllViews()
        fields.clear()
        for (slot in draftPeriods) {
            val row = LinearLayout(this)
            rowsHost.addView(row)
            fun input(title: String, value: Int) = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                row.addView(this, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
            }.field(title, formatMin(value), InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME)
            fields += input("第${slot.index}节开始", slot.startMin) to input("结束", slot.endMin)
        }
    }

    val stepper = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(colors.glassAlt, 16, colors.border)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        addView(tonalButton("－", colors) {
            if (draftPeriods.size > 4) {
                captureEdits()
                draftPeriods = PhoneStore.resizePeriods(draftPeriods, draftPeriods.size - 1).toMutableList()
                rebuildRows()
            }
        }.apply {
            minHeight = dp(40)
            setPadding(dp(16), dp(6), dp(16), dp(6))
        }, LinearLayout.LayoutParams(dp(56), dp(42)))

        countLabel = label("每天 ${draftPeriods.size} 节", 17f, colors.ink, bold = true).apply {
            gravity = Gravity.CENTER
        }
        addView(countLabel, LinearLayout.LayoutParams(0, -2, 1f))

        addView(tonalButton("＋", colors) {
            if (draftPeriods.size < 16) {
                captureEdits()
                draftPeriods = PhoneStore.resizePeriods(draftPeriods, draftPeriods.size + 1).toMutableList()
                rebuildRows()
            }
        }.apply {
            minHeight = dp(40)
            setPadding(dp(16), dp(6), dp(16), dp(6))
        }, LinearLayout.LayoutParams(dp(56), dp(42)))
    }
    body.caption("每天上课节数（4–16 节）")
    body.addView(stepper, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
    body.addView(rowsHost, LinearLayout.LayoutParams(-1, -2))
    rebuildRows()

    showForm("每天节数与作息时间", body) {
        val periods = fields.mapIndexed { i, (first, last) ->
            val start = parseMin(first.text.toString())
            val end = parseMin(last.text.toString())
            if (start == null || end == null || start >= end) return@showForm "第${i + 1}节时间无效，请使用 HH:mm"
            PeriodSlot(i + 1, start, end)
        }
        if (periods.zipWithNext().any { (a, b) -> a.endMin > b.startMin }) return@showForm "节次时间不能重叠"
        val updated = semester.courses.map { course ->
            val first = semester.periods.indexOfFirst { it.startMin == course.startMin }
            val last = semester.periods.indexOfFirst { it.endMin == course.endMin }
            if (first == -1 || last < first || last >= periods.size) course
            else course.copy(startMin = periods[first].startMin, endMin = periods[last].endMin)
        }
        if (updateSemester(semester.copy(periods = periods, courses = updated))) null else "未能保存节次时间"
    }
}
