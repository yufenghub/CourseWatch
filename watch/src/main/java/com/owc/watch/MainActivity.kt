package com.owc.watch

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.owc.shared.ScheduleEngine
import com.owc.shared.SchedulePayload
import com.owc.shared.WatchConfig
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

internal fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

internal object WatchGlass {
    const val BG = Color.BLACK
    val GLASS_TOP = 0xff192b3b.toInt()
    val GLASS_BOTTOM = 0xff0d1822.toInt()
    val GLASS_WAKE_TOP = 0xff133847.toInt()
    val GLASS_WAKE_BOTTOM = 0xff0b202b.toInt()
    val GLASS_CARD = 0xff121e29.toInt()
    val GLASS_PILL = 0xff101a24.toInt()
    val RIM = 0xff2f5570.toInt()
    val RIM_SUBTLE = 0xff22384a.toInt()
    val ACCENT = 0xff67e8f9.toInt()
    val ACCENT_BG = 0xff103647.toInt()
    val ACCENT_RIM = 0xff2d7d9a.toInt()
    val INK = 0xfff8fbff.toInt()
    val MUTED = 0xff869fb2.toInt()
    val OFF_BG = 0xff1a242e.toInt()
    val STEP_BTN = 0xff1b2c3b.toInt()
}

internal fun Context.glassSurface(
    topColor: Int,
    bottomColor: Int,
    radiusDp: Int,
    strokeColor: Int = WatchGlass.RIM,
) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(topColor, bottomColor)).apply {
    cornerRadius = dp(radiusDp).toFloat()
    if (strokeColor != 0) setStroke(dp(1).coerceAtLeast(1), strokeColor)
}

internal fun Context.glassRipple(
    fill: Int,
    radiusDp: Int,
    strokeColor: Int = WatchGlass.RIM_SUBTLE,
): RippleDrawable {
    val bg = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != 0) setStroke(dp(1).coerceAtLeast(1), strokeColor)
    }
    val mask = GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadius = dp(radiusDp).toFloat()
    }
    return RippleDrawable(ColorStateList.valueOf(0x3867e8f9), bg, mask)
}

internal fun Context.glassBadge(fill: Int, radiusDp: Int, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(fill)
    cornerRadius = dp(radiusDp).toFloat()
    if (strokeColor != 0) setStroke(dp(1).coerceAtLeast(1), strokeColor)
}

internal fun View.animateGlassEnter(delayMs: Long = 0L) {
    alpha = 0f
    scaleX = 0.94f
    scaleY = 0.94f
    translationY = context.dp(8).toFloat()
    animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
        .setStartDelay(delayMs).setDuration(240L).setInterpolator(DecelerateInterpolator()).start()
}

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")
    private val weekdays = "一二三四五六日"
    private val refresh = Runnable { refreshPeriodically() }
    private val edgeSwipeBack = EdgeSwipeBack(this) { if (wake != null) exitWake() else finish() }
    private var config = WatchConfig()
    private var payload: SchedulePayload? = null
    private var wake: Intent? = null
    private var touchX = 0f
    private var touchY = 0f
    private val screenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (WatchStore.pendingReschedule(context)) WatchAlarm.scheduleNext(context)
        }
    }

    private lateinit var clock: TextView
    private lateinit var contentArea: LinearLayout
    private lateinit var name: TextView
    private lateinit var time: TextView
    private lateinit var week: TextView
    private lateinit var locationBar: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        clock = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 62f
            setTextColor(WatchGlass.INK)
            fontFeatureSettings = "tnum"
            letterSpacing = 0.01f
            includeFontPadding = false
            typeface = Typeface.DEFAULT_BOLD
        }

        contentArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = null
            setPadding(dp(4), dp(2), dp(4), dp(2))
            setOnLongClickListener {
                if (wake == null) {
                    openSettings()
                    true
                } else false
            }
            addView(clock, LinearLayout.LayoutParams(-1, -2))
        }
        name = contentArea.label(36f, WatchGlass.INK).apply {
            setTypeface(typeface, Typeface.BOLD)
            setSingleLine(false)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 0.95f)
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(2)
        }
        time = contentArea.label(22f, WatchGlass.ACCENT).apply {
            fontFeatureSettings = "tnum"
            setTypeface(typeface, Typeface.BOLD)
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(4)
        }
        week = contentArea.label(13f, WatchGlass.MUTED).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(2)
        }

        locationBar = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(WatchGlass.INK)
            includeFontPadding = false
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            background = null
            setPadding(dp(2), 0, dp(2), 0)
            setOnClickListener { if (wake != null) exitWake() else openSettings() }
        }
        contentArea.addView(locationBar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(WatchGlass.BG)
            setPadding(dp(4), dp(2), dp(4), dp(2))
            addView(contentArea, LinearLayout.LayoutParams(-1, -1))
        }
        setContentView(root)
        acceptBootInit(intent)
        acceptWake(intent)
        contentArea.animateGlassEnter()
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON))
    }

    override fun onResume() {
        super.onResume()
        WatchAlarm.scheduleNext(this)
        if (WatchStore.pendingReschedule(this)) {
            // Wait briefly for OLED display wakeup to report interactive=true on OW2, then upgrade to RTC_WAKEUP.
            handler.postDelayed({
                if (!isDestroyed && !isFinishing && WatchStore.pendingReschedule(this)) {
                    WatchAlarm.scheduleNext(this)
                }
            }, 450L)
        }
        config = WatchStore.loadConfig(this)
        payload = WatchStore.loadSchedule(this)
        clearExpiredWake()
        refreshPeriodically()
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    override fun onStop() {
        unregisterReceiver(screenOn)
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptBootInit(intent)
        acceptWake(intent)
        render()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (edgeSwipeBack.handle(event) { super.dispatchTouchEvent(it) }) return true
        if (wake != null) {
            if (event.actionMasked == MotionEvent.ACTION_UP) exitWake()
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchX = event.x
                touchY = event.y
            }
            MotionEvent.ACTION_UP -> {
                val dx = event.x - touchX
                if (dx < -dp(40) && -dx > abs(event.y - touchY)) {
                    event.cancelTouch { super.dispatchTouchEvent(it) }
                    openSettings()
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = true

    private fun acceptBootInit(intent: Intent) {
        if (!intent.getBooleanExtra(WatchAlarm.EXTRA_BOOT_INIT, false) || !WatchAlarm.isInternal(this, intent)) return
        intent.removeExtra(WatchAlarm.EXTRA_BOOT_INIT)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        handler.postDelayed({
            if (isDestroyed || isFinishing) return@postDelayed
            WatchAlarm.scheduleNext(this)
            if (wake == null) {
                setTurnScreenOn(false)
                setShowWhenLocked(false)
                moveTaskToBack(true)
            }
        }, 400L)
    }

    private fun acceptWake(intent: Intent) {
        if (!intent.getBooleanExtra(WatchAlarm.EXTRA_WAKE, false) || !WatchAlarm.isInternal(this, intent)) return
        wake = Intent(intent)
        intent.removeExtra(WatchAlarm.EXTRA_WAKE)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        contentArea.animateGlassEnter()
        locationBar.setTextColor(WatchGlass.ACCENT)
        if (intent.getBooleanExtra(WatchAlarm.EXTRA_VIBRATE, false)) {
            getSystemService(Vibrator::class.java)?.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 220, 120, 280), -1),
            )
        }
    }

    private fun clearExpiredWake() {
        val active = wake ?: return
        if (active.getBooleanExtra(WatchAlarm.EXTRA_TEST, false)) return
        val endMs = active.getLongExtra(WatchAlarm.EXTRA_WINDOW_END_MS, 0L)
        if (endMs > 0L && System.currentTimeMillis() >= endMs) exitWake()
    }

    private fun exitWake() {
        wake = null
        setTurnScreenOn(false)
        setShowWhenLocked(false)
        locationBar.setTextColor(WatchGlass.INK)
        render()
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun refreshPeriodically() {
        clearExpiredWake()
        render()
        val interval = 30_000L
        handler.postDelayed(refresh, interval - System.currentTimeMillis() % interval)
    }

    private fun render() {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        fun hhmm(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).format(clockFormat)

        clock.text = hhmm(now)
        val activeWake = wake
        if (activeWake?.getBooleanExtra(WatchAlarm.EXTRA_TEST, false) == true) {
            name.text = "测试课程"
            time.show("息屏跟随系统策略")
            week.show(null)
            locationBar.show("测试地点 301")
            return
        }

        val next = if (activeWake == null) payload?.let {
            ScheduleEngine.findNextClass(it, now, zone, config.skipHolidays)
        } else null
        val start = activeWake?.getLongExtra(WatchAlarm.START_MS, 0) ?: next?.startEpochMs
        val end = activeWake?.getLongExtra(WatchAlarm.END_MS, 0) ?: next?.endEpochMs
        val courseWeek = activeWake?.getIntExtra(WatchAlarm.WEEK, 0) ?: next?.week
        val roomText = activeWake?.getStringExtra(WatchAlarm.COURSE_ROOM) ?: next?.course?.room
        val titleText = activeWake?.getStringExtra(WatchAlarm.COURSE_NAME) ?: next?.course?.name
            ?: if (payload == null) "未导入课表" else "今日无课"
        name.textSize = when {
            titleText.length <= 4 -> 36f
            titleText.length <= 8 -> 30f
            else -> 24f
        }
        name.text = titleText
        time.show(if (start != null && end != null) "${hhmm(start)} – ${hhmm(end)}" else null)
        week.show(if (config.showWeek && start != null && courseWeek != null) {
            val day = Instant.ofEpochMilli(start).atZone(zone).dayOfWeek.value
            "第${courseWeek}周 · 周${weekdays[day - 1]}"
        } else null)
        val bottomText = when {
            payload == null && activeWake == null -> "点此导入课表"
            config.showRoom && !roomText.isNullOrBlank() -> roomText
            else -> null
        }
        locationBar.textSize = if ((bottomText?.length ?: 0) <= 6) 24f else 19f
        locationBar.show(bottomText)
    }

    private fun LinearLayout.label(size: Float, color: Int) = TextView(this@MainActivity).apply {
        gravity = Gravity.CENTER
        textSize = size
        setTextColor(color)
        includeFontPadding = false
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        this@label.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    private fun TextView.show(value: String?) {
        text = value
        visibility = if (value.isNullOrBlank()) View.GONE else View.VISIBLE
    }
}
