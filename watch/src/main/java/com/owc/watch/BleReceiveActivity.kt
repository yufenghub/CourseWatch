package com.owc.watch

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

class BleReceiveActivity : Activity() {
    private val edgeSwipeBack = EdgeSwipeBack(this, ::finish)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var host: WatchBluetoothHost
    private lateinit var status: TextView
    private var pulse: ObjectAnimator? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        edgeSwipeBack.handle(event) { super.dispatchTouchEvent(it) } || super.dispatchTouchEvent(event)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val dot = View(this).apply {
            background = glassBadge(WatchGlass.ACCENT, 6)
        }
        pulse = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.25f).apply {
            duration = 900L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
        val titleRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(6) })
            addView(TextView(context).apply {
                textSize = 15f
                setTextColor(WatchGlass.ACCENT)
                setTypeface(typeface, Typeface.BOLD)
                text = "蓝牙接收课表"
            })
        }
        status = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(WatchGlass.INK)
            setTypeface(typeface, Typeface.BOLD)
            text = "正在启动蓝牙…"
        }
        val hint = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 11.5f
            setTextColor(WatchGlass.MUTED)
            text = "手机 App 选择已配对手表\n或蓝牙网页直连即可"
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = glassSurface(WatchGlass.GLASS_TOP, WatchGlass.GLASS_BOTTOM, 22, WatchGlass.RIM)
            setPadding(dp(12), dp(14), dp(12), dp(14))
            addView(titleRow)
            addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(8) })
            addView(hint, LinearLayout.LayoutParams(-1, -2))
        }
        val close = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(WatchGlass.MUTED)
            background = glassRipple(WatchGlass.GLASS_PILL, 18, WatchGlass.RIM_SUBTLE)
            text = "取消"
            setOnClickListener { finish() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(WatchGlass.BG)
            setPadding(dp(6), dp(8), dp(6), dp(6))
            addView(card, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(6) })
            addView(close, LinearLayout.LayoutParams(-1, dp(36)))
        })
        card.animateGlassEnter()

        host = WatchBluetoothHost(
            context = this,
            onStatus = { text -> if (!isDestroyed && !isFinishing) status.text = text },
            onImported = { count ->
                if (!isDestroyed && !isFinishing) {
                    status.text = "已导入 $count 门课"
                    handler.postDelayed({ finish() }, 1500L)
                }
            },
            onTestReminder = {
                if (!isDestroyed && !isFinishing) {
                    status.text = "收到测试提醒"
                    WatchAlarm.triggerTest(this)
                }
            },
        )
        host.start()
    }

    override fun onDestroy() {
        pulse?.cancel()
        handler.removeCallbacksAndMessages(null)
        host.stop()
        super.onDestroy()
    }
}
