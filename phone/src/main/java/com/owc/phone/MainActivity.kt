package com.owc.phone

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.owc.shared.CourseItem
import com.owc.shared.ScheduleCodec
import com.owc.shared.ScheduleEngine
import com.owc.shared.ScheduleParsers
import com.owc.shared.SchedulePayload
import com.owc.shared.WatchConfig
import com.owc.shared.formatMin
import com.owc.shared.parseMin
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@Suppress("DEPRECATION")
class MainActivity : Activity() {
    private enum class Document(val request: Int, val mime: String, val ext: String) {
        FILE(1, "*/*", ""), IMAGE(2, "image/*", ""), JSON(3, "application/json", "json"),
        MARKDOWN(4, "text/markdown", "md"), ICS(5, "text/calendar", "ics"),
    }

    private lateinit var state: PhoneState
    private lateinit var colors: PhoneColors
    private lateinit var content: FrameLayout
    private lateinit var dock: LinearLayout
    private lateinit var ble: BleSyncClient
    private val clock = Handler(Looper.getMainLooper())
    private val refreshToday = Runnable { if (tab == 0) render(keepScroll = true, animate = false) }
    private var tab = 0
    private var week = 1
    private var lastAutoDate: LocalDate = LocalDate.now()
    private var mergeImport = false
    private var documentSemester: String? = null
    private var permissionAction: (() -> Unit)? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        PhoneTheme.mode = runCatching { PhoneStore.load(this).themeMode }.getOrDefault("system")
        setTheme(if (isNightMode()) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        state = PhoneStore.load(this)
        PhoneTheme.mode = state.themeMode
        colors = PhoneColors(this)
        ble = BleSyncClient(this)
        tab = savedInstanceState?.getInt("tab") ?: 0
        week = savedInstanceState?.getInt("week") ?: currentWeek().coerceIn(1, maxWeeks())
        lastAutoDate = LocalDate.now()
        mergeImport = savedInstanceState?.getBoolean("merge") ?: false
        documentSemester = savedInstanceState?.getString("documentSemester")

        content = FrameLayout(this)
        dock = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(colors.glassDock, 32, colors.rim)
            elevation = dp(10).toFloat()
            setPadding(dp(8), dp(7), dp(8), dp(7))
        }
        val root = FrameLayout(this).apply {
            background = ambientCanvas(colors)
            addView(content, FrameLayout.LayoutParams(-1, -1))
            addView(dock, FrameLayout.LayoutParams(-1, dp(66), Gravity.BOTTOM).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
                bottomMargin = dp(12)
            })
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                } else {
                    view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        }
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.post {
                runCatching {
                    val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    window.insetsController?.setSystemBarsAppearance(if (isNightMode()) 0 else mask, mask)
                }
            }
        } else {
            val layoutFlags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            val lightFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            window.decorView.systemUiVisibility = layoutFlags or (if (isNightMode()) 0 else lightFlags)
        }
        if (Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }
        root.requestApplyInsets()
        render(animate = true)
    }

    override fun onResume() {
        super.onResume()
        val today = LocalDate.now()
        if (today != lastAutoDate) {
            lastAutoDate = today
            week = currentWeek(today).coerceIn(1, maxWeeks())
        }
        PhoneAlarm.reschedule(this)
        updateAllWidgets(this)
        if (tab == 0 || tab == 1) render(keepScroll = true, animate = false)
    }

    override fun onPause() {
        clock.removeCallbacks(refreshToday)
        super.onPause()
    }

    override fun onDestroy() {
        ble.close()
        clock.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("tab", tab)
        outState.putInt("week", week)
        outState.putBoolean("merge", mergeImport)
        outState.putString("documentSemester", documentSemester)
        super.onSaveInstanceState(outState)
    }

    private fun maxWeeks() = state.active.totalWeeks.coerceIn(1, 30)

    private fun currentWeek(date: LocalDate = LocalDate.now()) =
        ScheduleEngine.weekNumber(LocalDate.parse(state.active.startDate), date)

    private fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun commit(next: PhoneState, redraw: Boolean = true): Boolean {
        try {
            PhoneStore.save(this, next)
        } catch (error: Exception) {
            message("保存失败：${error.localizedMessage.orEmpty()}")
            return false
        }
        state = next
        PhoneAlarm.reschedule(this)
        updateAllWidgets(this)
        if (redraw) render(keepScroll = true, animate = false)
        return true
    }

    private fun updateSemester(value: Semester): Boolean =
        commit(state.copy(semesters = state.semesters.map { if (it.id == value.id) value else it }))

    private fun render(keepScroll: Boolean = false, animate: Boolean = true, slideDir: Int = 0) {
        clock.removeCallbacks(refreshToday)
        val scrollY = if (keepScroll) (content.getChildAt(0) as? ScrollView)?.scrollY ?: 0 else 0
        content.removeAllViews()
        renderFloatingDock(animateSelected = animate)
        if (tab == 1) {
            val page = weekPage()
            content.addView(page)
            if (animate) page.animatePageEnter(directionX = slideDir)
            return
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val gutter = if (resources.configuration.screenWidthDp >= 600) 32 else 20
            setPadding(dp(gutter), dp(18), dp(gutter), dp(104))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(body)
        }
        content.addView(scroll)
        when (tab) {
            0 -> todayPage(body, animate)
            2 -> coursesPage(body, animate)
            3 -> morePage(body, animate)
        }
        if (animate) scroll.animatePageEnter()
        if (scrollY != 0) scroll.post { scroll.scrollTo(0, scrollY) }
    }

    private fun renderFloatingDock(animateSelected: Boolean) {
        dock.removeAllViews()
        val items = listOf(
            Triple("今日", R.drawable.ic_tab_today, 0),
            Triple("周课表", R.drawable.ic_tab_week, 1),
            Triple("课程", R.drawable.ic_tab_courses, 2),
            Triple("更多", R.drawable.ic_tab_more, 3),
        )
        for ((title, iconRes, index) in items) {
            val active = tab == index
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = if (active) rounded(colors.accentSoft, 22, colors.rim) else null
                setPadding(dp(4), dp(4), dp(4), dp(4))
                addView(ImageView(context).apply {
                    setImageResource(iconRes)
                    setColorFilter(if (active) colors.accent else colors.muted)
                }, LinearLayout.LayoutParams(dp(22), dp(22)))
                addView(label(title, 11.5f, if (active) colors.accent else colors.muted, bold = true).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(2), 0, 0)
                })
                attachSpringPress()
                setOnClickListener {
                    if (tab != index) {
                        if (index == 1) week = currentWeek().coerceIn(1, maxWeeks())
                        tab = index
                        render(animate = true)
                    } else if (index == 1) {
                        val real = currentWeek().coerceIn(1, maxWeeks())
                        if (week != real) {
                            val dir = if (real > week) 1 else -1
                            week = real
                            render(animate = true, slideDir = dir)
                        }
                    }
                }
            }
            if (active && animateSelected) {
                pill.scaleX = 0.88f
                pill.scaleY = 0.88f
                pill.animate().scaleX(1f).scaleY(1f).setDuration(240L)
                    .setInterpolator(OvershootInterpolator(1.8f)).start()
            }
            dock.addView(pill, LinearLayout.LayoutParams(0, -1, 1f).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            })
        }
    }

    private fun courseDetails(course: CourseItem) = listOf(
        "${formatMin(course.startMin)} – ${formatMin(course.endMin)}", course.room, course.teacher,
    ).filter(String::isNotBlank).joinToString("  ·  ")

    private fun LinearLayout.timelineCard(
        course: CourseItem, subtitle: String, showName: Boolean = true, staggerIndex: Int = -1,
    ) {
        val accentColor = colors.courseAccent(course.color)
        val card = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glassRipple(colors.glass, 22, colors.rim)
            elevation = dp(if (colors.night) 0 else 2).toFloat()
            clipToOutline = true
            isFocusable = true
            attachSpringPress()
            setOnClickListener { editCourse(course) }
            addView(View(context).apply {
                background = rounded(accentColor, 3)
            }, LinearLayout.LayoutParams(dp(5), dp(42)).apply {
                marginStart = dp(14)
                topMargin = dp(14)
                bottomMargin = dp(14)
            })
            val info = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(15), dp(16), dp(15))
                if (showName) {
                    addView(label(course.name, 18.5f, colors.ink, bold = true).apply {
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                addView(label(subtitle, 14.5f, if (showName) colors.muted else colors.ink, bold = !showName).apply {
                    setPadding(0, if (showName) dp(5) else 0, 0, 0)
                    fontFeatureSettings = "tnum"
                })
            }
            addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        }
        if (staggerIndex >= 0) card.animateStagger(staggerIndex)
        addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    private fun switchThemeMode(mode: String) {
        if (state.themeMode == mode) return
        PhoneTheme.mode = mode
        if (commit(state.copy(themeMode = mode), redraw = false)) {
            recreate()
        }
    }

    private fun cycleQuickTheme() {
        val next = when (state.themeMode) {
            "light" -> "dark"
            "dark" -> "light"
            else -> if (isNightMode()) "light" else "dark"
        }
        switchThemeMode(next)
    }

    private fun todayPage(body: LinearLayout, animate: Boolean) = with(body) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val now = System.currentTimeMillis()
        val payload = PhoneStore.toWatchPayload(state)
        val todayCourses = payload.classesFrom(today, zone, today).toList()
        val next = payload.classesFrom(today, zone).firstOrNull { it.startEpochMs + NEXT_CLASS_GRACE_MS > now }
        val realWeek = currentWeek(today)
        val weekLabel = if (realWeek > 0) "第${realWeek}周" else "未开学"

        val topRow = LinearLayout(this@MainActivity).apply {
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

        val hero = LinearLayout(this@MainActivity).apply {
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
                if (meta.isNotBlank()) addView(label(meta, 16f, 0xebffffff.toInt(), bold = true))
                setOnClickListener { editCourse(next.course) }
            }
        }
        addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        if (state.active.courses.isEmpty()) {
            val quickRow = LinearLayout(this@MainActivity).apply {
                setPadding(0, dp(6), 0, dp(4))
                addView(pillButton("截图识别导入", colors, primary = true) { openDocument(Document.IMAGE) },
                    LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(10) })
                addView(tonalButton("文件导入", colors) { openDocument(Document.FILE) },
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
                timelineCard(item.course, courseDetails(item.course), staggerIndex = if (animate) idx else -1)
            }
        }

        val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val transition = next?.let {
            if (it.startEpochMs > now) it.startEpochMs else it.startEpochMs + NEXT_CLASS_GRACE_MS
        } ?: midnight
        val minuteTick = now + (60_000L - now % 60_000L)
        clock.postDelayed(refreshToday, (minOf(midnight, transition, minuteTick) - now).coerceAtLeast(1000))
    }

    private fun hasWeekend(days: Set<Int> = state.active.visibleDays): Boolean = 6 in days || 7 in days

    private fun toggleWeekend(show: Boolean): Boolean {
        val base = (state.active.visibleDays - setOf(6, 7)).ifEmpty { (1..5).toSet() }
        val nextDays = if (show) base + setOf(6, 7) else base
        return updateSemester(state.active.copy(visibleDays = nextDays))
    }

    private fun weekPage(): LinearLayout {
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
                addView(label("${semester.name} · 共${semester.totalWeeks}周 · 长按拖动复制", 12.5f, colors.muted).apply {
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
            onEdit = { items ->
                if (items.size <= 1) {
                    editCourse(items.first())
                } else {
                    val labels = items.map { "${it.name} · ${formatMin(it.startMin)}–${formatMin(it.endMin)} ${it.room}".trim() }
                    glassActionSheet("选择要编辑的课程时段", labels, "该位置包含 ${items.size} 个时段") { idx ->
                        editCourse(items[idx])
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

    private fun jumpWeekDialog() {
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

    private fun editTotalWeeks() {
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

    private fun calibrateCurrentWeek() {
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

    private fun autoInferSemesterStart() {
        val today = LocalDate.now()
        val inferred = PhoneStore.inferSemesterStart(today)
        val wk = ScheduleEngine.weekNumber(inferred, today).coerceIn(1, maxWeeks())
        applySemesterStart(inferred, "已按系统时间推算第1周：$inferred，当前为第${wk}周")
    }

    private fun applySemesterStart(monday: LocalDate, toast: String) {
        val semester = state.active
        val ok = selectSemester(state.copy(semesters = state.semesters.map {
            if (it.id == semester.id) it.copy(startDate = monday.toString()) else it
        }))
        if (ok) message(toast)
    }

    private fun editSemesterStartMenu() {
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

    private fun weekOptions() {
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

    private fun visibleDays() {
        val checked = BooleanArray(7) { it + 1 in state.active.visibleDays }
        glassMultiChoiceSheet("显示的星期", weekdayNames, checked) { result ->
            val selected = (1..7).filter { result[it - 1] }.toSet()
            if (selected.isEmpty()) "请至少显示一天"
            else if (updateSemester(state.active.copy(visibleDays = selected))) null else "保存失败"
        }
    }

    private fun editPeriods() {
        val semester = state.active
        val body = form()
        var draftPeriods = semester.periods.toMutableList()
        val fields = mutableListOf<Pair<android.widget.EditText, android.widget.EditText>>()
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

    private fun coursesPage(body: LinearLayout, animate: Boolean) = with(body) {
        val allCourses = state.active.courses
        val uniqueCount = allCourses.map { it.name }.distinct().size
        val topRow = LinearLayout(this@MainActivity).apply {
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
                    val card = LinearLayout(this@MainActivity).apply {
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
                                CourseEditorDialog.pickColor(this@MainActivity, sorted.first().color) { picked ->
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

        // Keep merge-same-name switch and auto-recolor at the very bottom of the Courses tab.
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

    private fun editCourse(course: CourseItem?) {
        val semester = state.active
        val delete: (() -> Unit)? = course?.let { item ->
            { updateSemester(semester.copy(courses = semester.courses.filterNot { it.id == item.id })) }
        }
        CourseEditorDialog.show(
            activity = this,
            periods = semester.periods,
            course = course,
            totalWeeks = semester.totalWeeks,
            defaultColor = nextDistinctCourseColor(semester.courses),
            onDelete = delete,
        ) { item ->
            val courses = if (course == null) semester.courses + item
                else semester.courses.map { if (it.id == item.id) item else it }
            updateSemester(semester.copy(courses = courses))
        }
    }

    private fun morePage(body: LinearLayout, animate: Boolean) = with(body) {
        addView(label("更多与同步", 32f, colors.ink, bold = true).apply { setPadding(dp(2), dp(4), dp(2), dp(16)) })

        val syncHero = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = glassDrawable(colors, 24)
            elevation = dp(if (colors.night) 0 else 3).toFloat()
            setPadding(dp(20), dp(18), dp(20), dp(18))
            addView(label("手表蓝牙同步", 19f, colors.ink, bold = true))
            addView(label("在 OPPO Watch 2 打开「蓝牙接收课表」，支持已配对手表直传与 BLE 发现", 14f, colors.muted).apply {
                setPadding(0, dp(5), 0, dp(14))
            })
            val buttons = LinearLayout(context).apply {
                addView(pillButton("发送到手表", colors, primary = true) { findWatch(test = false) },
                    LinearLayout.LayoutParams(0, dp(50), 1.35f).apply { marginEnd = dp(10) })
                addView(tonalButton("测试提醒", colors) { findWatch(test = true) },
                    LinearLayout.LayoutParams(0, dp(50), 1f))
            }
            addView(buttons)
        }
        if (animate) syncHero.animateStagger(0)
        addView(syncHero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        sectionTitle("外观与显示", colors)
        cardGroup(colors) {
            val themeBox = LinearLayout(this@MainActivity).apply {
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
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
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
            settingToggle("主屏显示倒计时", colors, cfg.showCountdown) { value -> watch({ it.copy(showCountdown = value) }) }
            settingToggle("主屏显示周次", colors, cfg.showWeek) { value -> watch({ it.copy(showWeek = value) }) }
        }.also { if (animate) it.animateStagger(2) }

        sectionTitle("导入与导出", colors)
        cardGroup(colors) {
            settingRow("截图智能识别导入（离线 OCR）", colors, subtitle = "自动识别边框、课程名、教室、教师与周次") {
                openDocument(Document.IMAGE)
            }
            settingRow("文件导入课表", colors, subtitle = "支持 WakeUp / ICS / JSON / Markdown / CSV") {
                openDocument(Document.FILE)
            }
            settingToggle("合并模式导入", colors, mergeImport, subtitle = "关闭时导入将替换当前学期课表") { value ->
                mergeImport = value
                true
            }
            settingRow("导出课表", colors, subtitle = "支持 OWC JSON / Markdown / ICS") {
                glassActionSheet("选择导出格式", listOf("OWC JSON (.json)", "Markdown (.md)", "iCalendar (.ics)")) { i ->
                    openDocument(when (i) { 0 -> Document.JSON; 1 -> Document.MARKDOWN; else -> Document.ICS })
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
            settingToggle("手机课程通知", colors, state.phoneNotifyEnabled) { value ->
                val saved = commit(state.copy(phoneNotifyEnabled = value), redraw = false)
                if (saved && value) withPermissions(notificationPermissions()) {
                    PhoneAlarm.reschedule(this@MainActivity)
                    if (!PhoneAlarm.canNotify(this@MainActivity)) message("请在系统设置中允许通知")
                }
                saved
            }
            settingRow("手机提前提醒", colors, trailing = if (state.phoneLeadMinutes == 0) "不提前" else "${state.phoneLeadMinutes} 分钟") {
                minutePicker("手机提前提醒", state.phoneLeadMinutes, WatchConfig.LEAD_MINUTE_OPTIONS) {
                    commit(state.copy(phoneLeadMinutes = it))
                }
            }
            settingRow("通知渠道设置", colors, subtitle = "开启悬浮通知以获得更好体验") {
                PhoneAlarm.openChannelSettings(this@MainActivity)
            }
        }.also { if (animate) it.animateStagger(5) }
    }

    private fun minutePicker(title: String, current: Int, options: IntArray, onSave: (Int) -> Boolean) {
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

    private fun numberDialog(title: String, initial: Int, range: IntRange, onSave: (Int) -> Boolean) {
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

    private fun chooseSemester() {
        val semesters = state.semesters
        glassSingleChoiceSheet("切换学期", semesters.map { it.name }, semesters.indexOf(state.active)) { i ->
            selectSemester(state.copy(activeId = semesters[i].id))
        }
    }

    private fun selectSemester(next: PhoneState): Boolean {
        if (!commit(next, redraw = false)) return false
        week = currentWeek().coerceIn(1, maxWeeks())
        render(keepScroll = true, animate = false)
        return true
    }

    private fun semesterName(create: Boolean) {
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

    private fun editSemesterStart() {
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

    private fun deleteSemester() {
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
            selectSemester(state.copy(semesters = remaining, activeId = remaining.first().id))
        }
    }

    private fun fetchHolidays() {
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

    private fun openDocument(document: Document) {
        if (busy) {
            message("请等待当前操作完成")
            return
        }
        documentSemester = state.activeId
        val action = when (document) {
            Document.FILE -> Intent.ACTION_OPEN_DOCUMENT
            Document.IMAGE -> Intent.ACTION_GET_CONTENT
            else -> Intent.ACTION_CREATE_DOCUMENT
        }
        val intent = Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType(document.mime)
        if (document.ext.isNotEmpty()) intent.putExtra(Intent.EXTRA_TITLE, "OWC.${document.ext}")
        try {
            startActivityForResult(intent, document.request)
        } catch (_: android.content.ActivityNotFoundException) {
            documentSemester = null
            message("系统没有可用的文件选择器")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val document = Document.entries.firstOrNull { it.request == requestCode } ?: return
        val semester = state.semesters.firstOrNull { it.id == documentSemester } ?: state.active
        documentSemester = null
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        val merge = mergeImport
        when (document) {
            Document.FILE -> background("正在解析课表…", {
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
            Document.IMAGE -> backgroundWithProgress("正在初始化离线 OCR…", { report ->
                readScreenshot(uri, semester.periods, report)
            }) { result ->
                if (result.courses.isEmpty()) message("未识别出课程，请使用清晰的完整周课表截图")
                else previewScreenshot(semester, result, merge)
            }
            else -> {
                val payload = PhoneStore.toWatchPayload(state.copy(activeId = semester.id))
                background("正在导出课表…", {
                    val source = when (document) {
                        Document.JSON -> ScheduleCodec.toJson(payload)
                        Document.MARKDOWN -> ScheduleParsers.exportMarkdown(payload)
                        Document.ICS -> ScheduleParsers.exportIcs(payload)
                        else -> error("不支持的导出格式")
                    }
                    requireNotNull(contentResolver.openOutputStream(uri, "wt")) { "无法写入文件" }
                        .bufferedWriter(Charsets.UTF_8).use { it.write(source) }
                }) { message("课表已导出") }
            }
        }
    }

    private fun readScreenshot(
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

    private fun previewScreenshot(semester: Semester, result: ScreenshotResult, merge: Boolean) {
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
            val scroll = MaxHeightScrollView(this, maxH).apply {
                addView(rows)
            }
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
                                activity = this@MainActivity,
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

    private fun importSchedule(
        id: String,
        payload: SchedulePayload,
        merge: Boolean,
        newPeriods: List<PeriodSlot>? = null,
        autoColorIncoming: Boolean = true,
    ): Boolean {
        val semester = state.semesters.firstOrNull { it.id == id } ?: return false
        val incoming = if (autoColorIncoming) {
            assignDistinctCourseColors(
                payload.courses,
                recolorAll = true,
                existing = if (merge) semester.courses else emptyList(),
            )
        } else {
            assignDistinctCourseColors(
                payload.courses,
                recolorAll = false,
                existing = if (merge) semester.courses else emptyList(),
            )
        }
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
        if (saved) message("已导入，学期现有 ${unique.size} 条上课安排")
        return saved
    }

    private fun <T> background(status: String, task: () -> T, success: (T) -> Unit) =
        backgroundWithProgress(status, { task() }, success)

    private fun <T> backgroundWithProgress(
        initial: String,
        task: ((String) -> Unit) -> T,
        success: (T) -> Unit,
    ) {
        if (busy) {
            message("请等待当前操作完成")
            return
        }
        busy = true
        val progress = glassProgressSheet(initial)
        Thread {
            val result = runCatching {
                task { text ->
                    runOnUiThread { if (!isDestroyed && !isFinishing) progress.update(text) }
                }
            }
            runOnUiThread {
                if (!isDestroyed && !isFinishing) {
                    busy = false
                    progress.dismiss()
                    result.fold(success) { message("操作失败：${it.localizedMessage.orEmpty()}") }
                }
            }
        }.start()
    }

    private fun notificationPermissions() =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()

    private fun withPermissions(permissions: Array<String>, action: () -> Unit) {
        val pending = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (pending.isEmpty()) action()
        else if (permissionAction == null) {
            permissionAction = action
            requestPermissions(pending.toTypedArray(), 100)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 100) return
        val action = permissionAction
        permissionAction = null
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) action?.invoke()
        else message("未获得权限，可在系统设置中授权")
    }

    private fun findWatch(test: Boolean) {
        val permissions = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        withPermissions(permissions) {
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
                val scroll = MaxHeightScrollView(this, maxH).apply {
                    addView(list)
                }
                sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                sheet.addView(tonalButton("取消", colors) { d.dismiss() }, LinearLayout.LayoutParams(-1, dp(46)))
            }

            fun rebuildList() {
                emptyHint.visibility = if (targets.isEmpty()) View.VISIBLE else View.GONE
                list.removeAllViews()
                for (target in targets.values) {
                    val row = LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        background = glassRipple(
                            if (target.fromBleScan) colors.accentSoft else colors.glassAlt,
                            16,
                            if (target.fromBleScan) colors.accent else colors.border,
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
                        addView(badgeChip(if (target.fromBleScan) "BLE" else "已配对",
                            if (target.fromBleScan) colors.accent else colors.glass,
                            if (target.fromBleScan) colors.onAccent else colors.muted))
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

    private fun sendToWatch(target: WatchTarget, test: Boolean) {
        val progress = glassProgressSheet("正在连接手表…") { ble.close() }
        val done: (Result<String>) -> Unit = { result ->
            progress.dismiss()
            result.fold({
                message(if (test) "手表已收到测试提醒" else "手表已接收课表（$it 条）")
            }, { message("手表同步失败：${it.localizedMessage.orEmpty()}") })
        }
        if (test) ble.sendTestReminder(this, target, done)
        else ble.sendSchedule(this, target, PhoneStore.toWatchPayload(state),
            { percent -> progress.update(if (percent == 100) "正在等待手表确认…" else "正在发送课表 · $percent%") }, done)
    }
}
