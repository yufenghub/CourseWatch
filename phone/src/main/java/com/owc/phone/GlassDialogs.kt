package com.owc.phone

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** ScrollView that respects both parent IME constraints and a maximum fraction of screen height. */
internal class MaxHeightScrollView(
    context: Context,
    private val maxHeightPx: Int,
) : ScrollView(context) {
    init {
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val available = if (mode == MeasureSpec.UNSPECIFIED) maxHeightPx else minOf(maxHeightPx, MeasureSpec.getSize(heightMeasureSpec))
        val capped = MeasureSpec.makeMeasureSpec(available.coerceAtLeast(0), MeasureSpec.AT_MOST)
        super.onMeasure(widthMeasureSpec, capped)
    }
}

internal class GlassProgressHandle(
    private val dialog: Dialog,
    private val labelView: TextView,
    private val bar: ProgressBar?,
) {
    fun update(text: String, percent: Int? = null) {
        labelView.text = text
        if (bar != null && percent != null) {
            bar.isIndeterminate = false
            bar.progress = percent.coerceIn(0, 100)
        }
    }

    fun dismiss() {
        runCatching { if (dialog.isShowing) dialog.dismiss() }
    }
}

internal fun Activity.buildGlassSheet(
    title: String,
    subtitle: String? = null,
    cancelable: Boolean = true,
    showClose: Boolean = cancelable,
    headerAction: Pair<String, (Dialog) -> Unit>? = null,
    headerActionDanger: Boolean = false,
    onHeaderReady: ((subtitleView: TextView, actionView: TextView?) -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    buildContent: (Dialog, LinearLayout) -> Unit,
): Dialog {
    val colors = PhoneColors(this)
    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.setCancelable(cancelable)
    dialog.setCanceledOnTouchOutside(cancelable)

    val baseBottomPad = dp(18)
    var actionViewRef: TextView? = null
    lateinit var subtitleViewRef: TextView

    val sheet = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = topRounded(colors.surface, 22)
        setPadding(dp(18), dp(14), dp(18), baseBottomPad)
        isFocusable = true
        isFocusableInTouchMode = true

        val headerRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), 0, dp(if (subtitle.isNullOrBlank()) 10 else 4))
            addView(label(title, 18.5f, colors.ink, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            if (headerAction != null) {
                actionViewRef = TextView(context).apply {
                    text = headerAction.first
                    textSize = 14.5f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(if (headerActionDanger) colors.danger else colors.accent)
                    background = context.glassRipple(Color.TRANSPARENT, 8)
                    setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
                    setOnClickListener { headerAction.second(dialog) }
                }
                addView(actionViewRef, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
            }
            if (showClose && headerAction == null) {
                addView(TextView(context).apply {
                    text = "✕"
                    textSize = 15f
                    gravity = Gravity.CENTER
                    setTextColor(colors.muted)
                    background = context.glassRipple(colors.surfaceSubtle, 14)
                    setOnClickListener { dialog.dismiss() }
                }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(8) })
            }
        }
        addView(headerRow)

        subtitleViewRef = label(subtitle.orEmpty(), 13f, colors.muted).apply {
            setPadding(dp(2), 0, dp(2), dp(10))
            visibility = if (subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
        }
        addView(subtitleViewRef)

        setOnApplyWindowInsetsListener { view, insets ->
            val bottomInset = if (Build.VERSION.SDK_INT >= 30) {
                val nav = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
                maxOf(nav, ime)
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            view.setPadding(dp(18), dp(14), dp(18), baseBottomPad + bottomInset)
            insets
        }
    }

    onHeaderReady?.invoke(subtitleViewRef, actionViewRef)
    buildContent(dialog, sheet)

    sheet.alpha = 0f
    sheet.translationY = dp(28).toFloat()
    dialog.setContentView(sheet)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setGravity(Gravity.BOTTOM)
        setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
        )
        addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setDimAmount(if (colors.night) 0.56f else 0.36f)
        if (Build.VERSION.SDK_INT >= 30) {
            setDecorFitsSystemWindows(false)
        }
    }
    if (onDismiss != null) dialog.setOnDismissListener { onDismiss() }
    sheet.requestFocus()
    dialog.show()
    sheet.requestApplyInsets()

    sheet.animate().alpha(1f).translationY(0f).setDuration(180L)
        .setInterpolator(DecelerateInterpolator()).start()
    return dialog
}

internal fun Activity.glassActionSheet(
    title: String,
    items: List<String>,
    subtitle: String? = null,
    dangerIndices: Set<Int> = emptySet(),
    onPick: (Int) -> Unit,
): Dialog {
    val colors = PhoneColors(this)
    val maxH = (resources.displayMetrics.heightPixels * 0.56f).toInt()
    return buildGlassSheet(title, subtitle) { dialog, sheet ->
        val scroll = MaxHeightScrollView(this, maxH)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.forEachIndexed { index, text ->
            if (index > 0) {
                list.addView(View(this).apply { setBackgroundColor(colors.border) },
                    LinearLayout.LayoutParams(-1, 1))
            }
            val isDanger = index in dangerIndices
            list.addView(TextView(this).apply {
                this.text = text
                textSize = 15.5f
                setTextColor(if (isDanger) colors.danger else colors.ink)
                gravity = Gravity.CENTER_VERTICAL
                background = glassRipple(Color.TRANSPARENT, 8)
                setPadding(dp(4), dp(14), dp(4), dp(14))
                minHeight = dp(48)
                setOnClickListener {
                    dialog.dismiss()
                    onPick(index)
                }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        scroll.addView(list)
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2))
    }
}

internal fun Activity.glassSingleChoiceSheet(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
): Dialog {
    val colors = PhoneColors(this)
    val maxH = (resources.displayMetrics.heightPixels * 0.54f).toInt()
    return buildGlassSheet(title) { dialog, sheet ->
        val scroll = MaxHeightScrollView(this, maxH)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.forEachIndexed { index, text ->
            if (index > 0) {
                list.addView(View(this).apply { setBackgroundColor(colors.border) },
                    LinearLayout.LayoutParams(-1, 1))
            }
            val selected = index == selectedIndex
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = glassRipple(Color.TRANSPARENT, 8)
                setPadding(dp(4), dp(13), dp(4), dp(13))
                minimumHeight = dp(48)
                addView(label(text, 15.5f, if (selected) colors.accent else colors.ink, bold = selected),
                    LinearLayout.LayoutParams(0, -2, 1f))
                if (selected) addView(label("✓", 16f, colors.accent, bold = true))
                setOnClickListener {
                    dialog.dismiss()
                    onPick(index)
                }
            }
            list.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        scroll.addView(list)
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2))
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
    return buildGlassSheet(title, showClose = false) { dialog, sheet ->
        val scroll = MaxHeightScrollView(this, maxH)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val refreshers = mutableListOf<() -> Unit>()
        items.forEachIndexed { index, text ->
            if (index > 0) {
                list.addView(View(this).apply { setBackgroundColor(colors.border) },
                    LinearLayout.LayoutParams(-1, 1))
            }
            val check = label("", 16f, colors.accent, bold = true).apply { gravity = Gravity.CENTER }
            val titleView = label(text, 15.5f, colors.ink)
            lateinit var row: LinearLayout
            fun sync() {
                val on = state[index]
                titleView.setTextColor(if (on) colors.accent else colors.ink)
                titleView.setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                check.text = if (on) "✓" else ""
            }
            row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = glassRipple(Color.TRANSPARENT, 8)
                setPadding(dp(4), dp(12), dp(4), dp(12))
                minimumHeight = dp(46)
                addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))
                addView(check, LinearLayout.LayoutParams(dp(24), dp(24)))
                setOnClickListener {
                    state[index] = !state[index]
                    sync()
                }
            }
            sync()
            refreshers += ::sync
            list.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        scroll.addView(list)
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        if (quickLabel != null && onQuick != null) {
            sheet.addView(tonalButton(quickLabel, colors, compact = true) {
                onQuick(state) { refreshers.forEach { it() } }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        val bar = LinearLayout(this).apply {
            addView(neutralButton("取消", colors) { dialog.dismiss() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(pillButton("确定", colors, primary = true) {
                val err = onConfirm(state)
                if (err == null) dialog.dismiss() else Toast.makeText(this@glassMultiChoiceSheet, err, Toast.LENGTH_SHORT).show()
            }, LinearLayout.LayoutParams(0, -2, 1.3f))
        }
        sheet.addView(bar)
    }
}

/** Compact 5-column numeric week picker (single-select mode for jump/calibrate week). */
internal fun Activity.singleWeekGridSheet(
    title: String,
    totalWeeks: Int,
    selectedWeek: Int,
    currentWeek: Int = -1,
    headerAction: Pair<String, (Dialog) -> Unit>? = null,
    onPick: (Int) -> Unit,
): Dialog {
    val colors = PhoneColors(this)
    val safeTotal = totalWeeks.coerceIn(1, 30)
    return buildGlassSheet(title, headerAction = headerAction) { dialog, sheet ->
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val cols = 5
        val rows = (safeTotal + cols - 1) / cols
        for (r in 0 until rows) {
            val row = LinearLayout(this).apply {
                setPadding(0, 0, 0, dp(8))
            }
            for (c in 0 until cols) {
                val wk = r * cols + c + 1
                if (wk <= safeTotal) {
                    val isSel = wk == selectedWeek
                    val isNow = wk == currentWeek
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        background = when {
                            isSel -> glassRipple(colors.accent, 10)
                            isNow -> glassRipple(colors.accentSoft, 10, colors.accent)
                            else -> glassRipple(colors.surfaceSubtle, 10)
                        }
                        setPadding(0, dp(8), 0, dp(8))
                        addView(label("$wk", 15.5f, when {
                            isSel -> colors.onAccent
                            isNow -> colors.accent
                            else -> colors.ink
                        }, bold = isSel || isNow).apply {
                            fontFeatureSettings = "tnum"
                            includeFontPadding = false
                        })
                        if (isNow) {
                            addView(label("本周", 9.5f, if (isSel) 0xe6ffffff.toInt() else colors.accent, bold = true).apply {
                                includeFontPadding = false
                                setPadding(0, dp(1), 0, 0)
                            })
                        }
                        setOnClickListener {
                            dialog.dismiss()
                            onPick(wk)
                        }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                        if (c < cols - 1) marginEnd = dp(8)
                    })
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                        if (c < cols - 1) marginEnd = dp(8)
                    })
                }
            }
            grid.addView(row)
        }
        val maxH = (resources.displayMetrics.heightPixels * 0.52f).toInt()
        sheet.addView(MaxHeightScrollView(this, maxH).apply { addView(grid) })
    }
}

/** Compact 5-column numeric week multi-selector with inline 1-tap presets (zero nested dialogs). */
internal fun Activity.multiWeekGridSheet(
    title: String,
    totalWeeks: Int,
    initialSelected: Set<Int>,
    highlightWeeks: Set<Int> = emptySet(),
    highlightLabel: String? = null,
    onConfirm: (List<Int>) -> String?,
): Dialog {
    val colors = PhoneColors(this)
    val maxWeek = maxOf(totalWeeks.coerceIn(1, 30), initialSelected.maxOrNull() ?: totalWeeks)
    val selected = initialSelected.toMutableSet()
    val half = (totalWeeks / 2).coerceAtLeast(1)

    return buildGlassSheet(title, showClose = false) { dialog, sheet ->
        val cellViews = mutableMapOf<Int, Pair<LinearLayout, TextView>>()
        fun refreshGrid() {
            for ((wk, pair) in cellViews) {
                val (box, txt) = pair
                val on = wk in selected
                val marked = wk in highlightWeeks
                box.background = when {
                    on -> glassRipple(colors.accent, 10)
                    marked -> glassRipple(colors.accentSoft, 10)
                    else -> glassRipple(colors.surfaceSubtle, 10)
                }
                txt.setTextColor(when {
                    on -> colors.onAccent
                    marked -> colors.accent
                    else -> colors.ink
                })
                txt.setTypeface(null, if (on || marked) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            }
        }

        val presetRow = LinearLayout(this).apply {
            setPadding(0, 0, 0, dp(10))
        }
        fun addPreset(labelText: String, action: () -> Unit) {
            presetRow.addView(compactChip(labelText, colors.surfaceSubtle, colors.ink) {
                action()
                refreshGrid()
            }, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) })
        }
        if (highlightLabel != null && highlightWeeks.isNotEmpty()) {
            addPreset(highlightLabel) {
                val valid = highlightWeeks.filter { it in 1..maxWeek }
                val allOn = valid.all { it in selected }
                selected.clear()
                if (!allOn) selected.addAll(valid)
            }
            addPreset("全选") {
                selected.clear()
                selected.addAll(1..totalWeeks)
            }
            addPreset("清空") { selected.clear() }
        } else {
            addPreset("全选") {
                selected.clear()
                selected.addAll(1..totalWeeks)
            }
            addPreset("单周") {
                selected.clear()
                selected.addAll((1..totalWeeks).filter { it % 2 == 1 })
            }
            addPreset("双周") {
                selected.clear()
                selected.addAll((1..totalWeeks).filter { it % 2 == 0 })
            }
            addPreset("前半") {
                selected.clear()
                selected.addAll(1..half)
            }
            addPreset("后半") {
                selected.clear()
                selected.addAll((half + 1)..totalWeeks)
            }
        }
        if (presetRow.childCount > 0) {
            (presetRow.getChildAt(presetRow.childCount - 1).layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        }
        sheet.addView(presetRow)

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val cols = 5
        val rows = (maxWeek + cols - 1) / cols
        for (r in 0 until rows) {
            val row = LinearLayout(this).apply { setPadding(0, 0, 0, dp(7)) }
            for (c in 0 until cols) {
                val wk = r * cols + c + 1
                if (wk <= maxWeek) {
                    val txt = label("$wk", 15f, colors.ink).apply {
                        fontFeatureSettings = "tnum"
                        includeFontPadding = false
                    }
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        addView(txt)
                        setOnClickListener {
                            if (wk in selected) selected.remove(wk) else selected.add(wk)
                            refreshGrid()
                        }
                    }
                    cellViews[wk] = cell to txt
                    row.addView(cell, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                        if (c < cols - 1) marginEnd = dp(7)
                    })
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                        if (c < cols - 1) marginEnd = dp(7)
                    })
                }
            }
            grid.addView(row)
        }
        refreshGrid()
        val maxH = (resources.displayMetrics.heightPixels * 0.42f).toInt()
        sheet.addView(MaxHeightScrollView(this, maxH).apply { addView(grid) },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val bar = LinearLayout(this).apply {
            addView(neutralButton("取消", colors) { dialog.dismiss() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(pillButton("确定", colors, primary = true) {
                val err = onConfirm(selected.sorted())
                if (err == null) dialog.dismiss() else Toast.makeText(this@multiWeekGridSheet, err, Toast.LENGTH_SHORT).show()
            }, LinearLayout.LayoutParams(0, -2, 1.3f))
        }
        sheet.addView(bar)
    }
}

internal fun Activity.glassConfirmSheet(
    title: String,
    message: String? = null,
    confirmText: String = "确定",
    danger: Boolean = false,
    onConfirm: () -> Unit,
): Dialog {
    val colors = PhoneColors(this)
    return buildGlassSheet(title, message, showClose = false) { dialog, sheet ->
        val bar = LinearLayout(this).apply {
            setPadding(0, dp(4), 0, 0)
            addView(neutralButton("取消", colors) { dialog.dismiss() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(pillButton(confirmText, colors, primary = !danger, danger = danger) {
                dialog.dismiss()
                onConfirm()
            }, LinearLayout.LayoutParams(0, -2, 1.2f))
        }
        sheet.addView(bar)
    }
}

internal fun Activity.glassProgressSheet(
    initialMessage: String,
    title: String = "请稍候",
    horizontal: Boolean = false,
    onCancel: (() -> Unit)? = null,
): GlassProgressHandle {
    val colors = PhoneColors(this)
    lateinit var messageView: TextView
    var horizontalBar: ProgressBar? = null
    val dialog = buildGlassSheet(title, cancelable = onCancel != null, showClose = false) { d, sheet ->
        if (horizontal) {
            messageView = label(initialMessage, 14.5f, colors.ink).apply {
                setPadding(dp(2), 0, dp(2), dp(10))
                fontFeatureSettings = "tnum"
            }
            sheet.addView(messageView)
            horizontalBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                isIndeterminate = true
            }
            sheet.addView(horizontalBar, LinearLayout.LayoutParams(-1, dp(10)).apply { bottomMargin = dp(14) })
        } else {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(4), dp(2), dp(12))
                addView(ProgressBar(context), LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(12) })
                messageView = label(initialMessage, 15f, colors.ink)
                addView(messageView, LinearLayout.LayoutParams(0, -2, 1f))
            }
            sheet.addView(row)
        }
        if (onCancel != null) {
            sheet.addView(neutralButton("取消", colors, compact = true) {
                d.cancel()
            }, LinearLayout.LayoutParams(-1, -2))
        }
    }
    if (onCancel != null) {
        dialog.setOnCancelListener { onCancel() }
    }
    return GlassProgressHandle(dialog, messageView, horizontalBar)
}
