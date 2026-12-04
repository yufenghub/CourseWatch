package com.owc.watch

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.owc.shared.WatchConfig

class SettingsActivity : Activity() {
    private val edgeSwipeBack = EdgeSwipeBack(this, ::finish)
    private lateinit var config: WatchConfig
    private lateinit var rows: LinearLayout
    private val updateValues = mutableListOf<() -> Unit>()

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        edgeSwipeBack.handle(event) { super.dispatchTouchEvent(it) } || super.dispatchTouchEvent(event)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        config = WatchStore.loadConfig(this)
        rows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(7), dp(10), dp(7), dp(16))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(WatchGlass.BG)
            isVerticalScrollBarEnabled = false
            addView(rows)
        })

        rows.addView(label("设置", 16f, WatchGlass.INK, bold = true).apply {
            setPadding(0, 0, 0, dp(8))
        })

        actionCard("蓝牙接收课表", primary = true) { startActivity(Intent(this, BleReceiveActivity::class.java)) }

        stepper(
            "提前提醒", WatchConfig.LEAD_MINUTE_OPTIONS,
            { it.leadMinutes }, { copy(leadMinutes = it) },
        )
        toggle("震动提醒", { it.vibrate }) { copy(vibrate = it) }
        toggle("显示教室", { it.showRoom }) { copy(showRoom = it) }
        toggle("显示倒计时", { it.showCountdown }) { copy(showCountdown = it) }
        toggle("显示周次", { it.showWeek }) { copy(showWeek = it) }
        toggle("节假日跳课", { it.skipHolidays }) { copy(skipHolidays = it) }
        actionCard("测试提醒", primary = false) { WatchAlarm.triggerTest(this) }
        rows.addView(label("返回", 13f, WatchGlass.MUTED).apply {
            background = glassRipple(WatchGlass.GLASS_PILL, 18, WatchGlass.RIM_SUBTLE)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(4) })
        rows.animateGlassEnter()
    }

    override fun onResume() {
        super.onResume()
        config = WatchStore.loadConfig(this)
        updateValues.forEach { it() }
    }

    private fun save(next: WatchConfig) {
        if (next == config) return
        config = next
        WatchStore.saveConfig(this, config)
        WatchAlarm.scheduleNext(this)
        updateValues.forEach { it() }
    }

    private fun stepper(
        title: String,
        steps: IntArray,
        get: (WatchConfig) -> Int,
        set: WatchConfig.(Int) -> WatchConfig,
    ) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassSurface(WatchGlass.GLASS_TOP, WatchGlass.GLASS_BOTTOM, 16, WatchGlass.RIM_SUBTLE)
            setPadding(dp(10), dp(9), dp(10), dp(9))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val value = label("", 14f, WatchGlass.ACCENT, bold = true).apply { fontFeatureSettings = "tnum" }
        top.addView(label(title, 13.5f, WatchGlass.INK).apply { gravity = Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(value, LinearLayout.LayoutParams(-2, -2))
        val controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, 0)
        }
        val minus = label("−", 17f, WatchGlass.INK, bold = true).apply {
            contentDescription = "减少$title"
            background = glassRipple(WatchGlass.STEP_BTN, 12, WatchGlass.RIM_SUBTLE)
            setOnClickListener { steps.lastOrNull { it < get(config) }?.let { save(config.set(it)) } }
        }
        val plus = label("+", 17f, WatchGlass.INK, bold = true).apply {
            contentDescription = "增加$title"
            background = glassRipple(WatchGlass.STEP_BTN, 12, WatchGlass.RIM_SUBTLE)
            setOnClickListener { steps.firstOrNull { it > get(config) }?.let { save(config.set(it)) } }
        }
        controls.addView(minus, LinearLayout.LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(6) })
        controls.addView(plus, LinearLayout.LayoutParams(0, dp(32), 1f))
        card.addView(top)
        card.addView(controls)
        rows.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        updateValues += { value.text = "${get(config)} 分钟" }
    }

    private fun toggle(title: String, get: (WatchConfig) -> Boolean, set: WatchConfig.(Boolean) -> WatchConfig) {
        val pill = label("", 12f, WatchGlass.MUTED, bold = true).apply {
            setPadding(dp(10), dp(3), dp(10), dp(3))
        }
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glassRipple(WatchGlass.GLASS_CARD, 16, WatchGlass.RIM_SUBTLE)
            setPadding(dp(12), 0, dp(10), 0)
            addView(label(title, 13.5f, WatchGlass.INK).apply { gravity = Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(0, -1, 1f))
            addView(pill, LinearLayout.LayoutParams(-2, dp(24)))
            setOnClickListener { save(config.set(!get(config))) }
        }
        rows.addView(row, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(7) })
        updateValues += {
            val on = get(config)
            pill.text = if (on) "开" else "关"
            pill.setTextColor(if (on) WatchGlass.ACCENT else WatchGlass.MUTED)
            pill.background = glassBadge(if (on) WatchGlass.ACCENT_BG else WatchGlass.OFF_BG, 12,
                if (on) WatchGlass.ACCENT_RIM else 0)
        }
    }

    private fun actionCard(title: String, primary: Boolean, click: () -> Unit) {
        val view = label(title, 14f, if (primary) WatchGlass.ACCENT else WatchGlass.INK, bold = primary).apply {
            background = glassRipple(
                if (primary) WatchGlass.ACCENT_BG else WatchGlass.GLASS_CARD,
                16,
                if (primary) WatchGlass.ACCENT_RIM else WatchGlass.RIM_SUBTLE,
            )
            setOnClickListener { click() }
        }
        rows.addView(view, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(7) })
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        gravity = Gravity.CENTER
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        text = value
    }
}
