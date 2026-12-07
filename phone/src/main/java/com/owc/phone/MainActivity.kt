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
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.animation.OvershootInterpolator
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
    internal val refreshToday = Runnable { if (tab == 0) render(keepScroll = true, animate = false) }
    internal var tab = 0
    internal var week = 1
    internal var mergeImport = false
    internal var documentSemester: String? = null
    internal var pendingPhotoSemesterId: String? = null
    internal var pendingPhotoCourseId: String? = null
    internal var pendingPhotoWeek: Int = 0
    internal var pendingCaptureFileName: String? = null
    internal var busy = false

    private lateinit var content: FrameLayout
    private lateinit var dock: LinearLayout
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
        tab = savedInstanceState?.getInt("tab") ?: 0
        week = savedInstanceState?.getInt("week") ?: currentWeek().coerceIn(1, maxWeeks())
        lastAutoDate = LocalDate.now()
        mergeImport = savedInstanceState?.getBoolean("merge") ?: false
        documentSemester = savedInstanceState?.getString("documentSemester")
        pendingPhotoSemesterId = savedInstanceState?.getString("pendingPhotoSemesterId")
        pendingPhotoCourseId = savedInstanceState?.getString("pendingPhotoCourseId")
        pendingPhotoWeek = savedInstanceState?.getInt("pendingPhotoWeek") ?: 0
        pendingCaptureFileName = savedInstanceState?.getString("pendingCaptureFileName")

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
        else message("未获得权限，可在系统设置中授权")
    }

    internal fun maxWeeks() = state.active.totalWeeks.coerceIn(1, 30)

    internal fun currentWeek(date: LocalDate = LocalDate.now()) =
        ScheduleEngine.weekNumber(LocalDate.parse(state.active.startDate), date)

    internal fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    internal fun commit(next: PhoneState, redraw: Boolean = true): Boolean {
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

    internal fun updateSemester(value: Semester): Boolean =
        commit(state.copy(semesters = state.semesters.map { if (it.id == value.id) value else it }))

    internal fun selectSemester(next: PhoneState): Boolean {
        if (!commit(next, redraw = false)) return false
        week = currentWeek().coerceIn(1, maxWeeks())
        render(keepScroll = true, animate = false)
        return true
    }

    internal fun switchThemeMode(mode: String) {
        if (state.themeMode == mode) return
        PhoneTheme.mode = mode
        if (commit(state.copy(themeMode = mode), redraw = false)) recreate()
    }

    internal fun cycleQuickTheme() {
        val next = when (state.themeMode) {
            "light" -> "dark"
            "dark" -> "light"
            else -> if (isNightMode()) "light" else "dark"
        }
        switchThemeMode(next)
    }

    internal fun hasWeekend(days: Set<Int> = state.active.visibleDays): Boolean = 6 in days || 7 in days

    internal fun toggleWeekend(show: Boolean): Boolean {
        val base = (state.active.visibleDays - setOf(6, 7)).ifEmpty { (1..5).toSet() }
        val nextDays = if (show) base + setOf(6, 7) else base
        return updateSemester(state.active.copy(visibleDays = nextDays))
    }

    internal fun render(keepScroll: Boolean = false, animate: Boolean = true, slideDir: Int = 0) {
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

    internal fun courseDetails(course: CourseItem) = listOf(
        "${formatMin(course.startMin)} – ${formatMin(course.endMin)}", course.room, course.teacher,
    ).filter(String::isNotBlank).joinToString("  ·  ")

    internal fun LinearLayout.timelineCard(
        course: CourseItem,
        subtitle: String,
        showName: Boolean = true,
        staggerIndex: Int = -1,
        onClick: (() -> Unit)? = null,
        bottomRightView: View? = null,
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
            setOnClickListener { (onClick ?: { editCourse(course) }).invoke() }
            addView(View(context).apply {
                background = rounded(accentColor, 3)
            }, LinearLayout.LayoutParams(dp(5), dp(42)).apply {
                marginStart = dp(14)
                topMargin = dp(14)
                bottomMargin = dp(14)
            })
            val info = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(15), dp(if (bottomRightView != null) 10 else 16), dp(15))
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
            if (bottomRightView != null) {
                addView(bottomRightView, LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = Gravity.BOTTOM
                    marginEnd = dp(12)
                    bottomMargin = dp(11)
                    topMargin = dp(11)
                })
            }
        }
        if (staggerIndex >= 0) card.animateStagger(staggerIndex)
        addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    internal fun editCourse(course: CourseItem?, photoWeek: Int = currentWeek().coerceIn(1, maxWeeks())) {
        val semester = state.active
        val delete: (() -> Unit)? = course?.let { item ->
            {
                CoursePhotoStore.deleteForCourse(this, semester.id, item.id)
                updateSemester(semester.copy(courses = semester.courses.filterNot { it.id == item.id }))
            }
        }
        val photoCount = course?.let {
            CoursePhotoStore.photosForOccurrence(
                this, semester.id, it, photoWeek, semester.courses, state.mergeSameNameCourses,
            ).size
        } ?: 0
        CourseEditorDialog.show(
            activity = this,
            periods = semester.periods,
            course = course,
            totalWeeks = semester.totalWeeks,
            defaultColor = nextDistinctCourseColor(semester.courses),
            photoActionLabel = course?.let {
                if (photoCount > 0) "第${photoWeek}周照片备注（$photoCount 张）" else "第${photoWeek}周照片备注（拍照 / 相册导入）"
            },
            onPhotoAction = course?.let { item ->
                { openCoursePhotosSheet(item, photoWeek) }
            },
            onDelete = delete,
        ) { item ->
            val courses = if (course == null) semester.courses + item
                else semester.courses.map { if (it.id == item.id) item else it }
            updateSemester(semester.copy(courses = courses))
        }
    }

    internal fun <T> background(status: String, task: () -> T, success: (T) -> Unit) =
        backgroundWithProgress(status, { task() }, success)

    internal fun <T> backgroundWithProgress(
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
