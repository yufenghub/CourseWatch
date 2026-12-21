package com.owc.phone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.owc.shared.CourseItem
import com.owc.shared.ScheduleEngine
import com.owc.shared.formatMin
import java.time.LocalDate

@Suppress("DEPRECATION")
class MainActivity : Activity() {
    internal companion object {
        const val REQ_COURSE_CAMERA = 101
        const val REQ_COURSE_GALLERY = 102
    }

    internal enum class Document(val request: Int, val mime: String, val ext: String) {
        FILE(1, "*/*", ""), IMAGE(2, "image/*", ""), JSON(3, "application/json", "json"),
        MARKDOWN(4, "text/markdown", "md"), ICS(5, "text/calendar", "ics"),
    }

    internal lateinit var state: PhoneState
    internal lateinit var colors: PhoneColors
    internal lateinit var ble: BleSyncClient
    internal val clock = Handler(Looper.getMainLooper())
    internal val refreshToday = Runnable { if (tab == 1) render(keepScroll = true, animate = false) }
    // Tab 0 = 课表 (default), Tab 1 = 今日, Tab 2 = 更多
    internal var tab = 0
    internal var week = 1
    internal var weekScrollY = -1 // -1 means auto-scroll to current time on first render
    internal var documentSemester: String? = null
    internal var pendingPhotoSemesterId: String? = null
    internal var pendingPhotoCourseId: String? = null
    internal var pendingPhotoWeek: Int = 0
    internal var pendingCaptureFileName: String? = null
    internal var busy = false

    private lateinit var content: FrameLayout
    private lateinit var navBar: LinearLayout
    private var activeWeekGrid: WeekGridView? = null
    private var lastAutoDate: LocalDate = LocalDate.now()
    private var permissionAction: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        PhoneTheme.mode = runCatching { PhoneStore.load(this).themeMode }.getOrDefault("system")
        setTheme(if (isNightMode()) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        state = PhoneStore.load(this)
        PhoneTheme.mode = state.themeMode
        colors = PhoneColors(this)
        ble = BleSyncClient(this)
        tab = (savedInstanceState?.getInt("tab") ?: 0).coerceIn(0, 2)
        week = savedInstanceState?.getInt("week") ?: currentWeek().coerceIn(1, maxWeeks())
        weekScrollY = savedInstanceState?.getInt("weekScrollY") ?: -1
        lastAutoDate = LocalDate.now()
        documentSemester = savedInstanceState?.getString("documentSemester")
        pendingPhotoSemesterId = savedInstanceState?.getString("pendingPhotoSemesterId")
        pendingPhotoCourseId = savedInstanceState?.getString("pendingPhotoCourseId")
        pendingPhotoWeek = savedInstanceState?.getInt("pendingPhotoWeek") ?: 0
        pendingCaptureFileName = savedInstanceState?.getString("pendingCaptureFileName")

        content = FrameLayout(this)
        navBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(colors.barBackground)
        }
        val navDivider = View(this).apply { setBackgroundColor(colors.border) }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ambientCanvas(colors)
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(navDivider, LinearLayout.LayoutParams(-1, 1))
            addView(navBar, LinearLayout.LayoutParams(-1, -2))
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    view.setPadding(safe.left, safe.top, safe.right, 0)
                    navBar.setPadding(0, dp(4), 0, dp(4) + safe.bottom)
                } else {
                    view.setPadding(
                        insets.systemWindowInsetLeft,
                        insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight,
                        0,
                    )
                    navBar.setPadding(0, dp(4), 0, dp(4) + insets.systemWindowInsetBottom)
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
        render(animate = false)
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
        render(keepScroll = true, animate = false)
    }

    override fun onPause() {
        activeWeekGrid?.let { weekScrollY = it.currentScrollY() }
        clock.removeCallbacks(refreshToday)
        super.onPause()
    }

    override fun onDestroy() {
        ble.close()
        clock.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        activeWeekGrid?.let { weekScrollY = it.currentScrollY() }
        outState.putInt("tab", tab)
        outState.putInt("week", week)
        outState.putInt("weekScrollY", weekScrollY)
        outState.putString("documentSemester", documentSemester)
        outState.putString("pendingPhotoSemesterId", pendingPhotoSemesterId)
        outState.putString("pendingPhotoCourseId", pendingPhotoCourseId)
        outState.putInt("pendingPhotoWeek", pendingPhotoWeek)
        outState.putString("pendingCaptureFileName", pendingCaptureFileName)
        super.onSaveInstanceState(outState)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (handlePhotoActivityResult(requestCode, resultCode, data)) return
        handleDocumentResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 100) return
        val action = permissionAction
        permissionAction = null
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) action?.invoke()
        else message("未获权限，请到系统设置开启")
    }

    internal fun maxWeeks() = state.active.totalWeeks.coerceIn(1, 30)

    internal fun currentWeek(date: LocalDate = LocalDate.now()) =
        ScheduleEngine.weekNumber(LocalDate.parse(state.active.startDate), date)

    internal fun formatWeekLabel(wk: Int = currentWeek()): String = when {
        wk <= 0 -> "未开学"
        wk > maxWeeks() -> "已结课"
        else -> "第${wk}周"
    }

    internal fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    internal fun commit(next: PhoneState, redraw: Boolean = true): Boolean {
        try {
            PhoneStore.save(this, next)
        } catch (_: Exception) {
            message("保存失败")
            return false
        }
        state = next
        PhoneAlarm.reschedule(this)
        updateAllWidgets(this)
        if (redraw) render(keepScroll = true, animate = false)
        return true
    }

    internal fun updateSemester(value: Semester): Boolean =
        commit(state.copy(semesters = state.semesters.map { if (it.id == value.id) value else it }))

    internal fun selectSemester(next: PhoneState): Boolean {
        if (!commit(next, redraw = false)) return false
        week = currentWeek().coerceIn(1, maxWeeks())
        weekScrollY = -1
        render(keepScroll = false, animate = false)
        return true
    }

    internal fun switchThemeMode(mode: String) {
        if (state.themeMode == mode) return
        PhoneTheme.mode = mode
        if (commit(state.copy(themeMode = mode), redraw = false)) recreate()
    }

    internal fun hasWeekend(days: Set<Int> = state.active.visibleDays): Boolean = 6 in days || 7 in days

    internal fun toggleWeekend(show: Boolean): Boolean {
        val base = (state.active.visibleDays - setOf(6, 7)).ifEmpty { (1..5).toSet() }
        val nextDays = if (show) base + setOf(6, 7) else base
        return updateSemester(state.active.copy(visibleDays = nextDays))
    }

    internal fun render(keepScroll: Boolean = false, animate: Boolean = false, slideDir: Int = 0) {
        clock.removeCallbacks(refreshToday)
        activeWeekGrid?.let { weekScrollY = it.currentScrollY() }
        val scrollY = if (keepScroll) (content.getChildAt(0) as? ScrollView)?.scrollY ?: 0 else 0
        activeWeekGrid = null
        content.removeAllViews()
        renderNavBar()
        if (tab == 0) {
            val (page, gridView) = weekPageWithGrid()
            activeWeekGrid = gridView
            content.addView(page)
            if (keepScroll && weekScrollY >= 0) {
                gridView.restoreScrollY(weekScrollY)
            } else if (weekScrollY >= 0) {
                gridView.restoreScrollY(weekScrollY)
            } else {
                gridView.scrollToNowIfNeeded()
            }
            if (animate && slideDir != 0) page.animatePageSlide(slideDir)
            return
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val gutter = if (resources.configuration.screenWidthDp >= 600) 28 else 16
            setPadding(dp(gutter), dp(12), dp(gutter), dp(24))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(body)
        }
        content.addView(scroll)
        when (tab) {
            1 -> todayPage(body)
            2 -> morePage(body)
        }
        if (scrollY != 0) scroll.post { scroll.scrollTo(0, scrollY) }
    }

    private fun renderNavBar() {
        navBar.removeAllViews()
        val items = listOf(
            Triple("课表", R.drawable.ic_tab_week, 0),
            Triple("今日", R.drawable.ic_tab_today, 1),
            Triple("更多", R.drawable.ic_tab_more, 2),
        )
        for ((title, iconRes, index) in items) {
            val active = tab == index
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = glassRipple(Color.TRANSPARENT, 12)
                setPadding(dp(8), dp(6), dp(8), dp(4))
                minimumHeight = dp(52)
                addView(ImageView(context).apply {
                    setImageResource(iconRes)
                    setColorFilter(if (active) colors.accent else colors.muted)
                }, LinearLayout.LayoutParams(dp(22), dp(22)))
                addView(label(title, 11f, if (active) colors.accent else colors.muted, bold = active).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(2), 0, 0)
                })
                setOnClickListener {
                    if (tab != index) {
                        tab = index
                        render(animate = false)
                    } else if (index == 0) {
                        val targetNow = currentWeek().coerceIn(1, maxWeeks())
                        if (week != targetNow) {
                            val dir = if (targetNow > week) 1 else -1
                            week = targetNow
                            render(keepScroll = true, animate = true, slideDir = dir)
                        } else {
                            activeWeekGrid?.scrollToNowIfNeeded(force = true)
                        }
                    } else {
                        (content.getChildAt(0) as? ScrollView)?.smoothScrollTo(0, 0)
                    }
                }
            }
            navBar.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    internal fun courseDetails(course: CourseItem) = listOf(
        "${formatMin(course.startMin)}–${formatMin(course.endMin)}",
        course.room,
        course.teacher,
    ).filter(String::isNotBlank).joinToString(" · ")

    internal fun editCourse(
        course: CourseItem?,
        initialWeekday: Int = 1,
        initialStartMin: Int? = null,
        initialEndMin: Int? = null,
        presetName: String = "",
        presetTeacher: String = "",
        presetColor: Int? = null,
    ) {
        val semester = state.active
        val delete: (() -> Unit)? = course?.let { item ->
            {
                CoursePhotoStore.deleteForCourse(this, semester.id, item.id)
                updateSemester(semester.copy(courses = semester.courses.filterNot { it.id == item.id }))
            }
        }
        CourseEditorDialog.show(
            activity = this,
            periods = semester.periods,
            course = course,
            initialWeekday = initialWeekday,
            initialStartMin = initialStartMin,
            initialEndMin = initialEndMin,
            presetName = presetName,
            presetTeacher = presetTeacher,
            totalWeeks = semester.totalWeeks,
            defaultColor = presetColor ?: nextDistinctCourseColor(semester.courses, presetName),
            onDelete = delete,
        ) { item ->
            val courses = if (course == null) {
                semester.courses + item
            } else {
                val colorChanged = item.color != course.color
                semester.courses.map {
                    when {
                        it.id == item.id -> item
                        colorChanged && state.mergeSameNameCourses && it.name.trim() == item.name.trim() ->
                            it.copy(color = item.color)
                        else -> it
                    }
                }
            }
            updateSemester(semester.copy(courses = courses))
        }
    }

    internal fun <T> background(
        status: String,
        task: () -> T,
        title: String = "请稍候",
        success: (T) -> Unit,
    ) = backgroundWithProgress(status, { task() }, title = title, success = success)

    internal fun <T> backgroundWithProgress(
        initial: String,
        task: ((String) -> Unit) -> T,
        title: String = "请稍候",
        success: (T) -> Unit,
    ) {
        if (busy) {
            message("请稍候")
            return
        }
        busy = true
        val progress = glassProgressSheet(initial, title = title)
        Thread {
            val result = runCatching {
                task { text ->
                    runOnUiThread { if (!isDestroyed && !isFinishing) progress.update(text) }
                }
            }
            runOnUiThread {
                busy = false
                progress.dismiss()
                if (!isDestroyed && !isFinishing) {
                    result.fold(success) { err ->
                        message(err.localizedMessage?.takeIf { it.isNotBlank() } ?: "操作失败")
                    }
                }
            }
        }.start()
    }

    internal fun notificationPermissions() =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()

    internal fun bluetoothPermissions() = if (Build.VERSION.SDK_INT >= 31) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    internal fun withPermissions(permissions: Array<String>, action: () -> Unit) {
        val pending = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (pending.isEmpty()) action()
        else if (permissionAction == null) {
            permissionAction = action
            requestPermissions(pending.toTypedArray(), 100)
        }
    }
}
