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

    private lateinit var wakeBadge: TextView
    private lateinit var clock: TextView
    private lateinit var glassCard: LinearLayout
    private lateinit var name: TextView
    private lateinit var time: TextView
    private lateinit var room: TextView
    private lateinit var countdown: TextView
    private lateinit var week: TextView
    private lateinit var action: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        clock = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 52f
            setTextColor(WatchGlass.INK)
            fontFeatureSettings = "tnum"
            letterSpacing = 0.03f
            includeFontPadding = false
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }

        glassCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = glassSurface(WatchGlass.GLASS_TOP, WatchGlass.GLASS_BOTTOM, 22, WatchGlass.RIM)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        wakeBadge = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 10.5f
            setTextColor(WatchGlass.ACCENT)
            setTypeface(typeface, Typeface.BOLD)
            background = glassBadge(WatchGlass.ACCENT_BG, 10, WatchGlass.ACCENT_RIM)
            setPadding(dp(9), dp(2), dp(9), dp(2))
            visibility = View.GONE
            glassCard.addView(this, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(4) })
        }
        name = glassCard.label(25f, WatchGlass.INK).apply {
            setTypeface(typeface, Typeface.BOLD)
            setSingleLine(false)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        time = glassCard.label(18f, WatchGlass.ACCENT).apply {
            fontFeatureSettings = "tnum"
            setTypeface(typeface, Typeface.BOLD)
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(6)
        }
        room = glassCard.label(13f, WatchGlass.MUTED).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(4)
        }
        countdown = glassCard.label(13f, WatchGlass.ACCENT).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(3)
        }
        week = glassCard.label(11.5f, WatchGlass.MUTED).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(2)
        }

        action = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(WatchGlass.MUTED)
            background = glassRipple(WatchGlass.GLASS_PILL, 18, WatchGlass.RIM_SUBTLE)
            text = "设置"
            setOnClickListener { if (wake != null) exitWake() else openSettings() }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(WatchGlass.BG)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            addView(clock, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            addView(glassCard, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(6) })
            addView(action, LinearLayout.LayoutParams(-1, dp(34)))
        }
        setContentView(root)
        acceptBootInit(intent)
        acceptWake(intent)
        glassCard.animateGlassEnter()
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON))
    }

    override fun onResume() {
        super.onResume()
        WatchAlarm.scheduleNext(this)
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
        val isTest = intent.getBooleanExtra(WatchAlarm.EXTRA_TEST, false)
        wakeBadge.text = if (isTest) "测试提醒" else "课前提醒"
        wakeBadge.visibility = View.VISIBLE
        glassCard.background = glassSurface(WatchGlass.GLASS_WAKE_TOP, WatchGlass.GLASS_WAKE_BOTTOM, 22, WatchGlass.ACCENT_RIM)
        glassCard.animateGlassEnter()
        action.text = "知道了"
        action.setTextColor(WatchGlass.ACCENT)
        action.background = glassRipple(WatchGlass.ACCENT_BG, 18, WatchGlass.ACCENT_RIM)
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
        wakeBadge.visibility = View.GONE
        glassCard.background = glassSurface(WatchGlass.GLASS_TOP, WatchGlass.GLASS_BOTTOM, 22, WatchGlass.RIM)
        action.text = "设置"
        action.setTextColor(WatchGlass.MUTED)
        action.background = glassRipple(WatchGlass.GLASS_PILL, 18, WatchGlass.RIM_SUBTLE)
        render()
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun refreshPeriodically() {
        clearExpiredWake()
        render()
        val interval = if (config.showCountdown) 15_000L else 30_000L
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
            room.show(null)
            countdown.show(null)
            week.show(null)
            return
        }

        val next = if (activeWake == null) payload?.let {
            ScheduleEngine.findNextClass(it, now, zone, config.skipHolidays)
        } else null
        val start = activeWake?.getLongExtra(WatchAlarm.START_MS, 0) ?: next?.startEpochMs
        val end = activeWake?.getLongExtra(WatchAlarm.END_MS, 0) ?: next?.endEpochMs
        val courseWeek = activeWake?.getIntExtra(WatchAlarm.WEEK, 0) ?: next?.week
        name.text = activeWake?.getStringExtra(WatchAlarm.COURSE_NAME) ?: next?.course?.name
            ?: if (payload == null) "点设置导入课表" else "今日无课"
        time.show(if (start != null && end != null) "${hhmm(start)} – ${hhmm(end)}" else null)
        room.show(if (config.showRoom) activeWake?.getStringExtra(WatchAlarm.COURSE_ROOM) ?: next?.course?.room else null)
        countdown.show(if (config.showCountdown && start != null) {
            if (start <= now) "上课中" else "${(start - now + 59_999) / 60_000}分钟后"
        } else null)
        week.show(if (config.showWeek && start != null && courseWeek != null) {
            val day = Instant.ofEpochMilli(start).atZone(zone).dayOfWeek.value
            "第${courseWeek}周 · 周${weekdays[day - 1]}"
        } else null)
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
