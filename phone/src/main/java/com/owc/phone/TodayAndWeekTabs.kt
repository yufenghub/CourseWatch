package com.owc.phone

import android.app.DatePickerDialog
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.owc.shared.CourseItem
import com.owc.shared.ScheduleEngine
import com.owc.shared.UpcomingClass
import com.owc.shared.formatMin
import com.owc.shared.parseMin
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

private fun formatLeadTime(mins: Int): String = when {
    mins <= 0 -> "即将上课"
    mins < 60 -> "${mins}分钟后"
    mins % 60 == 0 -> "${mins / 60}小时后"
    else -> "${mins / 60}小时${mins % 60}分后"
}

/** Resolve real raw CourseItem slots in semester matching a (possibly merged) UpcomingClass. */
private fun MainActivity.resolveRawSlots(course: CourseItem): List<CourseItem> {
    val ids = CoursePhotoStore.relatedCourseIds(course, state.active.courses, state.mergeSameNameCourses)
    val matched = state.active.courses
        .filter { it.id in ids }
        .sortedBy { it.startMin }
    return matched.ifEmpty { listOf(course) }
}

internal fun MainActivity.todayPage(body: LinearLayout) = with(body) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val tomorrow = today.plusDays(1)
    val now = System.currentTimeMillis()
    val payload = PhoneStore.toWatchPayload(state)
    val todayCourses = payload.classesFrom(today, zone, today).toList()
    val tomorrowCourses = payload.classesFrom(tomorrow, zone, tomorrow).toList()
    val focusClass = todayCourses.firstOrNull { it.endEpochMs > now }
    val realWeek = currentWeek(today)

    val topRow = LinearLayout(this@todayPage).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(2), dp(2), dp(14))
        addView(label("${today.monthValue}月${today.dayOfMonth}日 ${weekdayNames[today.dayOfWeek.value - 1]}",
            22f, colors.ink, bold = true).apply {
            fontFeatureSettings = "tnum"
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(compactChip(formatWeekLabel(realWeek), colors.surfaceSubtle, colors.accent) {
            week = realWeek.coerceIn(1, maxWeeks())
            tab = 0
            render(animate = false)
        })
    }
    addView(topRow)

    if (state.active.courses.isEmpty()) {
        cardGroup(colors) {
            setPadding(dp(20), dp(30), dp(20), dp(24))
            addView(label("暂无课程", 17f, colors.ink, bold = true).apply { gravity = Gravity.CENTER })
            val row = LinearLayout(context).apply {
                setPadding(0, dp(18), 0, 0)
                addView(pillButton("截图导入", colors, primary = true) { openDocument(MainActivity.Document.IMAGE) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                addView(neutralButton("文件导入", colors) { openDocument(MainActivity.Document.FILE) },
                    LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(row)
        }
        return@with
    }

    val holiday = ScheduleEngine.isOffDay(today, state.holidays, state.watchConfig.skipHolidays) &&
        today.toString() !in state.workdays

    if (todayCourses.isEmpty()) {
        cardGroup(colors) {
            addView(label(if (holiday) "节假日休课" else "今天没课", 15.5f, colors.muted).apply {
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(28), dp(20), dp(28))
            })
        }
    } else {
        addView(label("今日 · ${todayCourses.size} 节", 13f, colors.muted, bold = true).apply {
            setPadding(dp(4), 0, dp(4), dp(8))
        })
        for (item in todayCourses) {
            val isFinished = item.endEpochMs <= now
            val isFocus = focusClass != null && item == focusClass
            addTodayCourseCard(item, now, isFocus, isFinished)
        }
    }

    if (focusClass == null) {
        sectionTitle("明天 · ${tomorrow.monthValue}月${tomorrow.dayOfMonth}日 ${weekdayNames[tomorrow.dayOfWeek.value - 1]}", colors)
        if (tomorrowCourses.isEmpty()) {
            val tmrHoliday = ScheduleEngine.isOffDay(tomorrow, state.holidays, state.watchConfig.skipHolidays) &&
                tomorrow.toString() !in state.workdays
            cardGroup(colors) {
                addView(label(if (tmrHoliday) "明天节假日休课" else "明天没课", 15f, colors.muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(20), dp(22), dp(20), dp(22))
                })
            }
        } else {
            for (item in tomorrowCourses) {
                addTodayCourseCard(item, now, isFocus = false, isFinished = false, allowQuickCamera = false)
            }
        }
    }

    val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val transition = focusClass?.let {
        if (it.startEpochMs > now) it.startEpochMs else it.endEpochMs
    } ?: midnight
    val minuteTick = now + (60_000L - now % 60_000L)
    clock.postDelayed(refreshToday, (minOf(midnight, transition, minuteTick) - now).coerceAtLeast(1000))
}

private fun LinearLayout.addTodayCourseCard(
    item: UpcomingClass,
    now: Long,
    isFocus: Boolean,
    isFinished: Boolean,
    allowQuickCamera: Boolean = true,
) {
    val activity = context as MainActivity
    val colors = activity.colors
    val course = item.course
    val accentColor = colors.courseAccent(course.color)
    val rawSlots = activity.resolveRawSlots(course)
    val photos = CoursePhotoStore.photosForOccurrence(
        activity, activity.state.activeId, course, item.week, activity.state.active.courses, activity.state.mergeSameNameCourses,
    )

    val container = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = if (isFocus) {
            activity.glassRipple(colors.surface, 16, accentColor)
        } else {
            activity.glassRipple(colors.surface, 16, colors.border)
        }
        alpha = if (isFinished) 0.48f else 1f
        setPadding(activity.dp(14), activity.dp(13), activity.dp(12), activity.dp(13))
        setOnClickListener { activity.showCourseQuickSheet(rawSlots, item.week) }

        if (isFocus) {
            val inProgress = now >= item.startEpochMs
            val mins = ((item.startEpochMs - now + 59_999) / 60_000).toInt()
            val statusText = if (inProgress) "上课中" else formatLeadTime(mins)
            val statusRow = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, activity.dp(9))
                addView(context.compactChip(
                    statusText,
                    if (inProgress) colors.accentSoft else colors.surfaceSubtle,
                    if (inProgress) colors.accent else colors.ink,
                ).apply {
                    textSize = 11.5f
                    setPadding(context.dp(8), context.dp(3), context.dp(8), context.dp(3))
                })
                if (inProgress) {
                    val remain = ((item.endEpochMs - now + 59_999) / 60_000).toInt().coerceAtLeast(1)
                    addView(context.label("还剩 ${remain} 分钟", 12f, colors.muted).apply {
                        fontFeatureSettings = "tnum"
                        setPadding(context.dp(8), 0, 0, 0)
                    })
                }
            }
            addView(statusRow)
        }

        val mainRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL

            val timeCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                addView(context.label(formatMin(course.startMin), 14.5f, colors.ink, bold = true).apply {
                    fontFeatureSettings = "tnum"
                    includeFontPadding = false
                })
                addView(context.label(formatMin(course.endMin), 12f, colors.muted).apply {
                    fontFeatureSettings = "tnum"
                    includeFontPadding = false
                    setPadding(0, context.dp(3), 0, 0)
                })
            }
            addView(timeCol, LinearLayout.LayoutParams(activity.dp(46), -2).apply { marginEnd = activity.dp(10) })

            addView(View(context).apply {
                background = context.rounded(accentColor, 2)
            }, LinearLayout.LayoutParams(activity.dp(3), activity.dp(36)).apply { marginEnd = activity.dp(11) })

            val infoCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.label(course.name, if (isFocus) 17.5f else 16f, colors.ink, bold = true).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                val metaParts = listOf(course.room, course.teacher).filter(String::isNotBlank)
                if (metaParts.isNotEmpty()) {
                    addView(context.label(metaParts.joinToString(" · "), 13.5f, if (isFocus) colors.ink else colors.muted).apply {
                        setPadding(0, context.dp(3), 0, 0)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
            }
            addView(infoCol, LinearLayout.LayoutParams(0, -2, 1f))

            if (photos.isNotEmpty()) {
                addView(
                    context.buildPhotoThumbBadge(
                        photos = photos,
                        sizeDp = 40,
                        radiusDp = 10,
                        borderColor = colors.border,
                        countBg = colors.accent,
                    ) {
                        activity.openCoursePhotosSheet(
                            course = rawSlots.first(),
                            week = item.week,
                            relatedCourseIds = rawSlots.map { it.id }.toSet(),
                            displayEndMin = course.endMin,
                        )
                    },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = activity.dp(8) },
                )
            } else if (allowQuickCamera && !isFinished) {
                addView(context.compactChip("拍照", colors.surfaceSubtle, colors.ink) {
                    activity.launchNativeCameraForCourse(rawSlots.first(), item.week)
                }.apply {
                    textSize = 12.5f
                    setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
                }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = activity.dp(8) })
            }
        }
        addView(mainRow)

        if (isFocus && now >= item.startEpochMs) {
            val total = (item.endEpochMs - item.startEpochMs).coerceAtLeast(1L)
            val progress = ((now - item.startEpochMs).toFloat() / total).coerceIn(0f, 1f)
            val track = LinearLayout(context).apply {
                background = context.rounded(colors.surfaceSubtle, 3)
                addView(View(context).apply {
                    background = context.rounded(accentColor, 3)
                }, LinearLayout.LayoutParams(0, -1, progress.coerceAtLeast(0.02f)))
                if (progress < 0.98f) {
                    addView(View(context), LinearLayout.LayoutParams(0, -1, (1f - progress).coerceAtLeast(0.02f)))
                }
            }
            addView(track, LinearLayout.LayoutParams(-1, activity.dp(4)).apply { topMargin = activity.dp(11) })
        }
    }
    addView(container, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(10) })
}

internal fun MainActivity.weekPageWithGrid(): Pair<LinearLayout, WeekGridView> {
    val semester = state.active
    val today = LocalDate.now()
    val realWeek = currentWeek(today)
    val clampedNowWeek = realWeek.coerceIn(1, maxWeeks())
    val isCurrentWeek = week == clampedNowWeek
    val weekMonday = LocalDate.parse(semester.startDate).plusWeeks(week - 1L)

    val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    val toolbar = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(colors.surface)
        setPadding(dp(14), dp(8), dp(10), dp(8))

        val weekPickerBtn = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glassRipple(Color.TRANSPARENT, 10)
            setPadding(dp(4), dp(4), dp(6), dp(4))
            setOnClickListener { jumpWeekDialog() }
            addView(label("第${week}周", 21f, colors.ink, bold = true).apply {
                fontFeatureSettings = "tnum"
            })
            addView(label(" ▾", 14f, colors.muted))
        }
        addView(weekPickerBtn)

        if (!isCurrentWeek) {
            addView(compactChip("今", colors.accentSoft, colors.accent) {
                val dir = if (clampedNowWeek > week) 1 else -1
                week = clampedNowWeek
                render(keepScroll = true, animate = true, slideDir = dir)
            }.apply {
                textSize = 12.5f
                setPadding(dp(9), dp(4), dp(9), dp(4))
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
        }

        addView(label(semester.name, 13f, colors.muted).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(8), 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))

        addView(TextView(context).apply {
            text = "＋"
            textSize = 20f
            setTextColor(colors.ink)
            gravity = Gravity.CENTER
            background = glassRipple(Color.TRANSPARENT, 10)
            setOnClickListener { editCourse(null) }
        }, LinearLayout.LayoutParams(dp(38), dp(36)).apply { marginEnd = dp(2) })

        addView(TextView(context).apply {
            text = "⋯"
            textSize = 20f
            setTextColor(colors.ink)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = glassRipple(Color.TRANSPARENT, 10)
            setOnClickListener { weekOptions() }
        }, LinearLayout.LayoutParams(dp(38), dp(36)))
    }
    page.addView(toolbar)

    val grid = WeekGridView(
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
        quickCameraTap = state.quickCameraTap,
        canSwipePrev = week > 1,
        canSwipeNext = week < maxWeeks(),
        holidays = state.holidays,
        workdays = state.workdays,
        skipHolidays = state.watchConfig.skipHolidays,
        onPeriods = ::editPeriods,
        onCourseTap = { primaryItems, stackedItems ->
            showCourseQuickSheet(primaryItems, week, stackedItems)
        },
        onCamera = { items -> launchNativeCameraForCourse(items.first(), week) },
        onOpenPhotos = { items ->
            openCoursePhotosSheet(
                course = items.first(),
                week = week,
                relatedCourseIds = items.map { it.id }.toSet(),
                displayEndMin = items.maxOf { it.endMin },
            )
        },
        onEdit = { items -> editCourseItems(items) },
        onDragCopy = { source, targetWeekday, startMin, endMin ->
            val latest = state.active
            val copy = source.copy(
                id = UUID.randomUUID().toString(),
                weekday = targetWeekday,
                startMin = startMin,
                endMin = endMin,
            )
            if (updateSemester(latest.copy(courses = latest.courses + copy))) {
                message("已复制到${weekdayNames[targetWeekday - 1]} ${formatMin(startMin)}")
            }
        },
        onEmptySlot = { weekday, startPeriod, endPeriod ->
            editCourse(
                course = null,
                initialWeekday = weekday,
                initialStartMin = startPeriod.startMin,
                initialEndMin = endPeriod.endMin,
            )
        },
        onSwipeWeek = { delta ->
            val target = (week + delta).coerceIn(1, maxWeeks())
            if (target != week) {
                week = target
                render(keepScroll = true, animate = true, slideDir = delta)
            }
        },
    )

    if (semester.courses.isEmpty()) {
        val gridHolder = FrameLayout(this).apply {
            addView(grid, FrameLayout.LayoutParams(-1, -1))
            val emptyCard = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = surfaceCardBg(colors, 16)
                elevation = dp(4).toFloat()
                setPadding(dp(22), dp(22), dp(22), dp(20))
                addView(label("暂无课程", 16.5f, colors.ink, bold = true))
                val btns = LinearLayout(context).apply {
                    setPadding(0, dp(16), 0, 0)
                    addView(pillButton("截图导入", colors, primary = true, compact = true) {
                        openDocument(MainActivity.Document.IMAGE)
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                    addView(neutralButton("文件导入", colors, compact = true) {
                        openDocument(MainActivity.Document.FILE)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                addView(btns, LinearLayout.LayoutParams(dp(236), -2))
            }
            addView(emptyCard, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        page.addView(gridHolder, LinearLayout.LayoutParams(-1, 0, 1f))
    } else {
        page.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
    }
    return page to grid
}

internal fun MainActivity.editCourseItems(items: List<CourseItem>) {
    if (items.size <= 1) {
        editCourse(items.first())
    } else {
        val labels = items.map { "${it.name} · ${formatMin(it.startMin)}–${formatMin(it.endMin)} ${it.room}".trim() }
        glassActionSheet("编辑课程", labels) { idx ->
            editCourse(items[idx])
        }
    }
}

/** 0-delay Course Quick Sheet: full details + live-refreshing week photos + 1-tap 拍照 / 相册 / 编辑. */
internal fun MainActivity.showCourseQuickSheet(
    primaryItems: List<CourseItem>,
    targetWeek: Int,
    stackedItems: List<CourseItem> = emptyList(),
) {
    val primary = primaryItems.firstOrNull() ?: return
    val safeWeek = targetWeek.coerceIn(1, maxWeeks())
    val relatedIds = primaryItems.map { it.id }.toSet() + CoursePhotoStore.relatedCourseIds(
        primary, state.active.courses, state.mergeSameNameCourses,
    )
    val startMin = primaryItems.minOf { it.startMin }
    val endMin = primaryItems.maxOf { it.endMin }
    val accent = colors.courseAccent(primary.color)
    val subtitle = "${weekdayNames[primary.weekday - 1]} ${formatMin(startMin)}–${formatMin(endMin)} · 第${primary.weeks}周"

    buildGlassSheet(
        title = primary.name,
        subtitle = subtitle,
        headerAction = "编辑" to { dialog ->
            dialog.dismiss()
            editCourseItems(primaryItems)
        },
    ) { dialog, sheet ->
        val details = listOfNotNull(
            primary.room.takeIf { it.isNotBlank() }?.let { "教室  $it" },
            primary.teacher.takeIf { it.isNotBlank() }?.let { "教师  $it" },
        )
        if (details.isNotEmpty()) {
            val metaBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(colors.surfaceSubtle, 12)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                details.forEachIndexed { idx, line ->
                    addView(label(line, 14.5f, colors.ink).apply {
                        if (idx > 0) setPadding(0, dp(4), 0, 0)
                    })
                }
            }
            sheet.addView(metaBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }

        val photosHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sheet.addView(photosHost, LinearLayout.LayoutParams(-1, -2))

        lateinit var rebuildPhotos: () -> Unit
        rebuildPhotos = {
            photosHost.removeAllViews()
            val photos = CoursePhotoStore.photosFor(this, state.activeId, relatedIds, safeWeek)
            if (photos.isNotEmpty()) {
                val photoHeader = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), 0, dp(2), dp(8))
                    addView(label("第${safeWeek}周照片 · ${photos.size} 张", 13f, colors.muted, bold = true),
                        LinearLayout.LayoutParams(0, -2, 1f))
                    addView(TextView(context).apply {
                        text = "管理 ›"
                        textSize = 13f
                        setTextColor(colors.accent)
                        setTypeface(typeface, Typeface.BOLD)
                        setOnClickListener {
                            dialog.dismiss()
                            openCoursePhotosSheet(primary, safeWeek, relatedIds, displayEndMin = endMin)
                        }
                    })
                }
                photosHost.addView(photoHeader)

                val strip = LinearLayout(this)
                photos.forEachIndexed { idx, entry ->
                    val img = ImageView(this).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        outlineProvider = roundedOutline(10)
                        clipToOutline = true
                        setBackgroundColor(colors.surfaceSubtle)
                        bindAsyncThumbnail(entry.fileName, dp(110))
                        setOnClickListener {
                            openFullPhotoViewer(photos, idx, primary, safeWeek) {
                                clearPhotoThumbCache()
                                updateAllWidgets(this@showCourseQuickSheet)
                                render(keepScroll = true, animate = false)
                                rebuildPhotos()
                            }
                        }
                    }
                    strip.addView(img, LinearLayout.LayoutParams(dp(72), dp(72)).apply {
                        if (idx < photos.lastIndex) marginEnd = dp(8)
                    })
                }
                photosHost.addView(HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(strip)
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
            }
        }
        rebuildPhotos()

        val actionBar = LinearLayout(this).apply {
            addView(pillButton("拍照", colors, primary = true) {
                dialog.dismiss()
                launchNativeCameraForCourse(primary, safeWeek)
            }.apply {
                background = glassRipple(accent, 12)
            }, LinearLayout.LayoutParams(0, -2, 1.3f).apply { marginEnd = dp(8) })
            addView(neutralButton("相册", colors) {
                dialog.dismiss()
                launchPrivacyPhotoPicker(primary, safeWeek)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        sheet.addView(actionBar)

        if (stackedItems.isNotEmpty()) {
            val stackedNames = stackedItems.map { it.name }.distinct().joinToString("、")
            sheet.addView(TextView(this).apply {
                text = "同时段非本周：$stackedNames ›"
                textSize = 13f
                setTextColor(colors.muted)
                gravity = Gravity.CENTER
                background = glassRipple(Color.TRANSPARENT, 8)
                setPadding(dp(8), dp(10), dp(8), dp(2))
                setOnClickListener {
                    dialog.dismiss()
                    editCourseItems(stackedItems)
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
    }
}

internal fun MainActivity.jumpWeekDialog() {
    val total = maxWeeks()
    val realWeek = currentWeek().coerceIn(1, total)
    singleWeekGridSheet(
        title = "选择周次",
        totalWeeks = total,
        selectedWeek = week,
        currentWeek = realWeek,
        headerAction = "设置当前周" to { dialog ->
            dialog.dismiss()
            calibrateCurrentWeek()
        },
    ) { target ->
        if (target != week) {
            val dir = if (target > week) 1 else -1
            week = target
            render(keepScroll = true, animate = true, slideDir = dir)
        }
    }
}

internal fun MainActivity.editTotalWeeks() {
    val options = (1..30).map { "$it 周" }
    glassSingleChoiceSheet("学期周数", options, (state.active.totalWeeks - 1).coerceIn(0, 29)) { which ->
        val total = which + 1
        if (updateSemester(state.active.copy(totalWeeks = total))) {
            week = week.coerceIn(1, total)
            render(keepScroll = true, animate = false)
            message("已设为 $total 周")
        }
    }
}

internal fun MainActivity.calibrateCurrentWeek() {
    val today = LocalDate.now()
    val total = maxWeeks()
    val realWeek = currentWeek(today).coerceIn(1, total)
    singleWeekGridSheet(
        title = "设置今天为第几周",
        totalWeeks = total,
        selectedWeek = realWeek,
        currentWeek = realWeek,
        headerAction = "手动选日期" to { dialog ->
            dialog.dismiss()
            editSemesterStart()
        },
    ) { targetWeek ->
        val start = PhoneStore.startDateForCurrentWeek(targetWeek, today)
        applySemesterStart(start, "已设为第${targetWeek}周")
    }
}

internal fun MainActivity.autoInferSemesterStart() {
    val today = LocalDate.now()
    val inferred = PhoneStore.inferSemesterStart(today)
    val wk = ScheduleEngine.weekNumber(inferred, today).coerceIn(1, maxWeeks())
    applySemesterStart(inferred, "已设为第${wk}周")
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
        title = "开学日期",
        items = listOf(
            "按当前周设置",
            "手动选择日期",
            "自动识别（第${inferredWk}周）",
        ),
        subtitle = "当前 ${state.active.startDate} · ${formatWeekLabel(currentWeek(today))}",
    ) { which ->
        when (which) {
            0 -> calibrateCurrentWeek()
            1 -> editSemesterStart()
            2 -> autoInferSemesterStart()
        }
    }
}

internal fun MainActivity.editSemesterStart() {
    val semester = state.active
    val old = LocalDate.parse(semester.startDate)
    DatePickerDialog(this, { _, year, month, day ->
        val picked = LocalDate.of(year, month + 1, day)
        val monday = picked.minusDays(picked.dayOfWeek.value - 1L)
        if (monday != picked) message("已对齐至周一（$monday）")
        selectSemester(state.copy(semesters = state.semesters.map {
            if (it.id == semester.id) it.copy(startDate = monday.toString()) else it
        }))
    }, old.year, old.monthValue - 1, old.dayOfMonth).apply { setTitle("开学日期") }.show()
}

internal fun MainActivity.weekOptions() {
    val weekendLabel = if (hasWeekend()) "隐藏周末" else "显示周末"
    val nonWeekLabel = if (state.showNonCurrentWeek) "隐藏非本周课程" else "显示非本周课程"
    val mergeLabel = if (state.mergeSameNameCourses) "取消合并同名课" else "合并同名课"
    val quickCamLabel = if (state.quickCameraTap) "关闭单击直接拍照" else "开启单击直接拍照"
    glassActionSheet(
        "课表设置",
        listOf(
            "全部课程（${state.active.courses.map { it.name }.distinct().size} 门）",
            weekendLabel,
            nonWeekLabel,
            mergeLabel,
            quickCamLabel,
            "作息时间 · ${state.active.periods.size} 节",
            "开学日期 · ${state.active.startDate}",
            "学期周数 · ${state.active.totalWeeks} 周",
            "显示星期",
        ),
    ) { which ->
        when (which) {
            0 -> openCoursesLibrarySheet()
            1 -> toggleWeekend(!hasWeekend())
            2 -> commit(state.copy(showNonCurrentWeek = !state.showNonCurrentWeek))
            3 -> commit(state.copy(mergeSameNameCourses = !state.mergeSameNameCourses))
            4 -> {
                val next = !state.quickCameraTap
                if (commit(state.copy(quickCameraTap = next))) {
                    message(if (next) "单击拍照，双击编辑" else "单击查看课程详情")
                }
            }
            5 -> editPeriods()
            6 -> editSemesterStartMenu()
            7 -> editTotalWeeks()
            8 -> visibleDays()
        }
    }
}

private fun MainActivity.visibleDays() {
    val checked = BooleanArray(7) { it + 1 in state.active.visibleDays }
    glassMultiChoiceSheet("显示星期", weekdayNames, checked) { result ->
        val selected = (1..7).filter { result[it - 1] }.toSet()
        if (selected.isEmpty()) "至少保留一天"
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

    fun makeTimeInput(value: Int) = EditText(this).apply {
        setSingleLine(true)
        inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
        textSize = 14.5f
        gravity = Gravity.CENTER
        fontFeatureSettings = "tnum"
        setText(formatMin(value))
        setTextColor(colors.ink)
        background = rounded(colors.surfaceSubtle, 10)
        setPadding(dp(8), dp(9), dp(8), dp(9))
    }

    fun rebuildRows() {
        countLabel.text = "每天 ${draftPeriods.size} 节"
        rowsHost.removeAllViews()
        fields.clear()
        for (slot in draftPeriods) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            row.addView(label("第${slot.index}节", 13.5f, colors.muted, bold = true).apply {
                fontFeatureSettings = "tnum"
            }, LinearLayout.LayoutParams(dp(50), -2))
            val startEt = makeTimeInput(slot.startMin)
            val endEt = makeTimeInput(slot.endMin)
            row.addView(startEt, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(label("—", 13f, colors.muted).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8), 0, dp(8), 0)
            })
            row.addView(endEt, LinearLayout.LayoutParams(0, -2, 1f))
            rowsHost.addView(row)
            fields += startEt to endEt
        }
    }

    val stepper = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(colors.surfaceSubtle, 12)
        setPadding(dp(6), dp(6), dp(6), dp(6))
        addView(neutralButton("－", colors, compact = true) {
            if (draftPeriods.size > 4) {
                captureEdits()
                draftPeriods = PhoneStore.resizePeriods(draftPeriods, draftPeriods.size - 1).toMutableList()
                rebuildRows()
            }
        }.apply {
            background = glassRipple(colors.surface, 10)
            minHeight = dp(36)
        }, LinearLayout.LayoutParams(dp(48), dp(36)))

        countLabel = label("每天 ${draftPeriods.size} 节", 15f, colors.ink, bold = true).apply {
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
        }
        addView(countLabel, LinearLayout.LayoutParams(0, -2, 1f))

        addView(neutralButton("＋", colors, compact = true) {
            if (draftPeriods.size < 16) {
                captureEdits()
                draftPeriods = PhoneStore.resizePeriods(draftPeriods, draftPeriods.size + 1).toMutableList()
                rebuildRows()
            }
        }.apply {
            background = glassRipple(colors.surface, 10)
            minHeight = dp(36)
        }, LinearLayout.LayoutParams(dp(48), dp(36)))
    }
    body.addView(stepper, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    body.addView(rowsHost, LinearLayout.LayoutParams(-1, -2))
    rebuildRows()

    showForm("作息时间", body) {
        val periods = fields.mapIndexed { i, (first, last) ->
            val start = parseMin(first.text.toString())
            val end = parseMin(last.text.toString())
            if (start == null || end == null || start >= end) return@showForm "第${i + 1}节时间有误，如 08:00"
            PeriodSlot(i + 1, start, end)
        }
        if (periods.zipWithNext().any { (a, b) -> a.endMin > b.startMin }) return@showForm "节次时间不能重叠"
        val updated = semester.courses.map { course ->
            val first = semester.periods.indexOfFirst { it.startMin == course.startMin }
            val last = semester.periods.indexOfFirst { it.endMin == course.endMin }
            if (first == -1 || last < first || last >= periods.size) course
            else course.copy(startMin = periods[first].startMin, endMin = periods[last].endMin)
        }
        if (updateSemester(semester.copy(periods = periods, courses = updated))) null else "保存失败"
    }
}
