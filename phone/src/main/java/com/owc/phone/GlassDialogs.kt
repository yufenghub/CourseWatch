package com.owc.phone

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** ScrollView that clamps its measured height on the first pass — prevents post-layout sheet jumps. */
internal class MaxHeightScrollView(
    context: Context,
    private val maxHeightPx: Int,
) : ScrollView(context) {
    init {
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val capped = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
        super.onMeasure(widthMeasureSpec, capped)
    }
}

internal class GlassProgressHandle(
    private val dialog: Dialog,
    private val labelView: TextView,
) {
    fun update(text: String) {
        labelView.text = text
    }

    fun dismiss() {
        runCatching { if (dialog.isShowing) dialog.dismiss() }
    }
}

internal fun Activity.buildGlassSheet(
    title: String,
    subtitle: String? = null,
    cancelable: Boolean = true,
    onDismiss: (() -> Unit)? = null,
    buildContent: (Dialog, LinearLayout) -> Unit,
): Dialog {
    val colors = PhoneColors(this)
    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.setCancelable(cancelable)
    dialog.setCanceledOnTouchOutside(cancelable)

    val sheet = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = glassDrawable(colors, 28, solid = true)
        setPadding(dp(20), dp(12), dp(20), dp(20))
        elevation = dp(12).toFloat()
        // Prevent initial EditText auto-focus from causing ScrollView/IME jumps on open.
        isFocusable = true
        isFocusableInTouchMode = true
        addView(View(context).apply {
            background = rounded(colors.border, 3)
        }, LinearLayout.LayoutParams(dp(42), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(14)
        })
        addView(label(title, 21f, colors.ink, bold = true).apply {
            setPadding(dp(2), 0, dp(2), dp(if (subtitle.isNullOrBlank()) 12 else 4))
        })
        if (!subtitle.isNullOrBlank()) {
            addView(label(subtitle, 14f, colors.muted).apply {
                setPadding(dp(2), 0, dp(2), dp(12))
            })
        }
    }

    buildContent(dialog, sheet)

    val wrapper = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.BOTTOM
        setPadding(dp(12), dp(36), dp(12), dp(14))
        addView(sheet, LinearLayout.LayoutParams(-1, -2))
    }
    // Prepare pre-animation state BEFORE show() so first frame never flashes at y=0 then drops down.
    sheet.alpha = 0f
    sheet.translationY = dp(36).toFloat()
    dialog.setContentView(wrapper)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setGravity(Gravity.BOTTOM)
        setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
        )
        addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setDimAmount(if (colors.night) 0.56f else 0.34f)
    }
    if (onDismiss != null) dialog.setOnDismissListener { onDismiss() }
    sheet.requestFocus()
    dialog.show()

    sheet.animate().alpha(1f).translationY(0f).setDuration(210L)
        .setInterpolator(DecelerateInterpolator()).start()
    return dialog
}

internal fun Activity.glassActionSheet(
    title: String,
    items: List<String>,
    subtitle: String? = null,
    onPick: (Int) -> Unit,
): Dialog {
    val colors = PhoneColors(this)
    val maxH = (resources.displayMetrics.heightPixels * 0.54f).toInt()
    return buildGlassSheet(title, subtitle) { dialog, sheet ->
        val scroll = MaxHeightScrollView(this, maxH)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.forEachIndexed { index, text ->
            list.addView(TextView(this).apply {
                this.text = text
                textSize = 16.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(colors.ink)
                gravity = Gravity.CENTER_VERTICAL
                background = glassRipple(colors.glassAlt, 16, colors.border)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                minHeight = dp(52)
                attachSpringPress()
                setOnClickListener {
                    dialog.dismiss()
                    onPick(index)
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        scroll.addView(list)
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        sheet.addView(tonalButton("取消", colors) { dialog.dismiss() }, LinearLayout.LayoutParams(-1, dp(48)))
    }
}

internal fun Activity.glassSingleChoiceSheet(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
): Dialog {
    val colors = PhoneColors(this)
    val maxH = (resources.displayMetrics.heightPixels * 0.52f).toInt()
    return buildGlassSheet(title) { dialog, sheet ->
        val scroll = MaxHeightScrollView(this, maxH)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.forEachIndexed { index, text ->
            val selected = index == selectedIndex
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = glassRipple(
                    if (selected) colors.accentSoft else colors.glassAlt,
                    16,
                    if (selected) colors.accent else colors.border,
                )
                setPadding(dp(16), dp(14), dp(16), dp(14))
                minimumHeight = dp(52)
                attachSpringPress()
                addView(label(text, 16f, if (selected) colors.accent else colors.ink, bold = selected),
                    LinearLayout.LayoutParams(0, -2, 1f))
                if (selected) addView(label("✓", 17f, colors.accent, bold = true))
                setOnClickListener {
                    dialog.dismiss()
                    onPick(index)
                }
            }
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }
        scroll.addView(list)
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        sheet.addView(tonalButton("取消", colors) { dialog.dismiss() }, LinearLayout.LayoutParams(-1, dp(48)))
    }
}

internal fun Activity.glassMultiChoiceSheet(
    title: String,
    items: List<String>,
    initialChecked: BooleanArray,
    quickLabel: String? = null,
    onQuick: ((BooleanArray, () -> Unit) -> Unit)? = null,
    onConfirm: (BooleanArray) -> String?,
): Dialog {
    val colors = PhoneColors(this)
    val state = initialChecked.copyOf()
    val maxH = (resources.displayMetrics.heightPixels * 0.48f).toInt()
    return buildGlassSheet(title) { dialog, sheet ->
        val scroll = MaxHeightScrollView(this, maxH)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val refreshers = mutableListOf<() -> Unit>()
        items.forEachIndexed { index, text ->
            val check = label("", 16f, colors.accent, bold = true).apply {
                gravity = Gravity.CENTER
            }
            val titleView = label(text, 16f, colors.ink, bold = true)
            lateinit var row: LinearLayout
            fun sync() {
                val on = state[index]
                row.background = glassRipple(
                    if (on) colors.accentSoft else colors.glassAlt,
                    16,
                    if (on) colors.accent else colors.border,
                )
                titleView.setTextColor(if (on) colors.accent else colors.ink)
                check.text = if (on) "✓" else ""
            }
            row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(13), dp(16), dp(13))
                minimumHeight = dp(50)
                addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))
                addView(check, LinearLayout.LayoutParams(dp(26), dp(26)))
                setOnClickListener {
                    state[index] = !state[index]
                    sync()
                }
            }
            sync()
            refreshers += ::sync
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        scroll.addView(list)
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        if (quickLabel != null && onQuick != null) {
            sheet.addView(tonalButton(quickLabel, colors) {
                onQuick(state) { refreshers.forEach { it() } }
            }, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(8) })
        }
        val bar = LinearLayout(this).apply {
            addView(tonalButton("取消", colors) { dialog.dismiss() },
                LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
            addView(pillButton("确定", colors, primary = true) {
                val err = onConfirm(state)
                if (err == null) dialog.dismiss() else Toast.makeText(this@glassMultiChoiceSheet, err, Toast.LENGTH_SHORT).show()
            }, LinearLayout.LayoutParams(0, dp(48), 1.3f))
        }
        sheet.addView(bar)
    }
}

internal fun Activity.glassConfirmSheet(
    title: String,
    message: String,
    confirmText: String = "确认",
    danger: Boolean = false,
    onConfirm: () -> Unit,
): Dialog {
    val colors = PhoneColors(this)
    return buildGlassSheet(title, message) { dialog, sheet ->
        val bar = LinearLayout(this).apply {
            setPadding(0, dp(4), 0, 0)
            addView(tonalButton("取消", colors) { dialog.dismiss() },
                LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
            addView(pillButton(confirmText, colors, primary = !danger, danger = danger) {
                dialog.dismiss()
                onConfirm()
            }, LinearLayout.LayoutParams(0, dp(48), 1.2f))
        }
        sheet.addView(bar)
    }
}

internal fun Activity.glassProgressSheet(
    initialMessage: String,
    onCancel: (() -> Unit)? = null,
): GlassProgressHandle {
    val colors = PhoneColors(this)
    lateinit var messageView: TextView
    val dialog = buildGlassSheet("请稍候", cancelable = onCancel != null) { d, sheet ->
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(12))
            addView(ProgressBar(context), LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(14) })
            messageView = label(initialMessage, 16f, colors.ink, bold = true)
            addView(messageView, LinearLayout.LayoutParams(0, -2, 1f))
        }
        sheet.addView(row)
        if (onCancel != null) {
            sheet.addView(tonalButton("取消", colors) {
                d.dismiss()
                onCancel()
            }, LinearLayout.LayoutParams(-1, dp(46)))
        }
    }
    return GlassProgressHandle(dialog, messageView)
}

internal class GlassSelector(
    activity: Activity,
    labelText: String,
    private val options: List<String>,
    initialIndex: Int,
) {
    var selectedIndex: Int = initialIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0))
        private set
    private val colors = PhoneColors(activity)
    private val valueView = activity.label(options.getOrElse(selectedIndex) { "" }, 16f, colors.ink, bold = true)

    val view: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(activity.label(labelText, 14f, colors.muted, true).apply {
            setPadding(0, activity.dp(10), 0, activity.dp(5))
        })
        val pill = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = activity.glassRipple(colors.glassAlt, 14, colors.border)
            setPadding(activity.dp(14), activity.dp(13), activity.dp(14), activity.dp(13))
            minimumHeight = activity.dp(50)
            addView(valueView, LinearLayout.LayoutParams(0, -2, 1f))
            addView(activity.label("▾", 16f, colors.muted))
            setOnClickListener {
                activity.glassSingleChoiceSheet(labelText, options, selectedIndex) { picked ->
                    selectedIndex = picked
                    valueView.text = options[picked]
                }
            }
        }
        addView(pill, LinearLayout.LayoutParams(-1, -2))
    }
}
