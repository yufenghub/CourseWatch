package com.owc.phone

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

internal object PhoneTheme {
    @Volatile
    var mode: String = "system"
}

internal fun Context.isNightMode(): Boolean = when (PhoneTheme.mode) {
    "dark" -> true
    "light" -> false
    else -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
}

internal fun Context.dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

internal val weekdayNames = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

internal val coursePalette = listOf(
    "海蓝" to 0xff0a84ff.toInt(),
    "翠玉" to 0xff10b981.toInt(),
    "暖珊瑚" to 0xfff97316.toInt(),
    "星紫" to 0xff8b5cf6.toInt(),
    "粉霞" to 0xffec4899.toInt(),
    "冰青" to 0xff06b6d4.toInt(),
    "金珀" to 0xffeab308.toInt(),
    "靛青" to 0xff4f46e5.toInt(),
    "绯红" to 0xffef4444.toInt(),
    "青柠" to 0xff84cc16.toInt(),
    "湖青" to 0xff14b8a6.toInt(),
    "琥珀棕" to 0xffd97706.toInt(),
)

/** Pick a distinct default color for a new course: reuse same-name color if present, else pick least-used palette color. */
internal fun nextDistinctCourseColor(existing: List<com.owc.shared.CourseItem>, courseName: String = ""): Int {
    val trimmed = courseName.trim()
    if (trimmed.isNotEmpty()) {
        existing.firstOrNull { it.name.trim() == trimmed && it.color != 0 }?.let { return it.color }
    }
    val usedByName = existing.groupBy { it.name.trim() }
        .values.mapNotNull { list -> list.firstOrNull { it.color != 0 }?.color }
    val counts = usedByName.groupingBy { it }.eachCount()
    return coursePalette.minByOrNull { (_, color) -> counts[color] ?: 0 }?.second ?: coursePalette.first().second
}

/**
 * Auto-assign distinct palette colors by course name (same-name courses share one color).
 * When [recolorAll] is true, assigns fresh distinct palette colors regardless of source colors.
 * When [existing] is non-empty (merge import), reuses matching course colors and picks least-used colors for new names.
 */
internal fun assignDistinctCourseColors(
    courses: List<com.owc.shared.CourseItem>,
    recolorAll: Boolean = false,
    existing: List<com.owc.shared.CourseItem> = emptyList(),
): List<com.owc.shared.CourseItem> {
    if (courses.isEmpty()) return courses
    val nameToColor = linkedMapOf<String, Int>()
    val counts = linkedMapOf<Int, Int>()
    for (c in existing) {
        val key = c.name.trim()
        if (c.color != 0 && key !in nameToColor) {
            nameToColor[key] = c.color
            counts[c.color] = (counts[c.color] ?: 0) + 1
        }
    }
    if (!recolorAll) {
        for (c in courses) {
            val key = c.name.trim()
            if (c.color != 0 && key !in nameToColor) {
                nameToColor[key] = c.color
                counts[c.color] = (counts[c.color] ?: 0) + 1
            }
        }
    }
    return courses.map { c ->
        val key = c.name.trim()
        val chosen = if (!recolorAll && c.color != 0) {
            c.color
        } else {
            nameToColor.getOrPut(key) {
                val next = coursePalette.minByOrNull { (_, color) -> counts[color] ?: 0 }?.second
                    ?: coursePalette.first().second
                counts[next] = (counts[next] ?: 0) + 1
                next
            }
        }
        if (chosen == c.color) c else c.copy(color = chosen)
    }
}

internal class PhoneColors(context: Context) {
    val night = context.isNightMode()
    // HarmonyOS-inspired airy aurora backdrop
    val bgTop = if (night) 0xff060d17.toInt() else 0xffe7f2fc.toInt()
    val bgMid = if (night) 0xff0b1523.toInt() else 0xfff3f7fc.toInt()
    val bgBottom = if (night) 0xff080f1a.toInt() else 0xffedf0fa.toInt()
    val background = bgMid

    // Translucent liquid-glass surfaces + specular rims
    val glass = if (night) 0x26d8ecff.toInt() else 0xd4ffffff.toInt()
    val glassSolid = if (night) 0xf0131e2c.toInt() else 0xf5ffffff.toInt()
    val glassAlt = if (night) 0x1fd8ecff.toInt() else 0xa6eef4fb.toInt()
    val glassDock = if (night) 0xd9101a28.toInt() else 0xe6ffffff.toInt()
    val rim = if (night) 0x389cd6ff.toInt() else 0xf2ffffff.toInt()
    val border = if (night) 0x269cd6ff.toInt() else 0x240f2b4d.toInt()
    val gridLine = if (night) 0x1c9cd6ff.toInt() else 0x1a0f2b4d.toInt()

    // Typography & accents
    val surface = glassSolid
    val ink = if (night) 0xfff1f7ff.toInt() else 0xff0f1d2e.toInt()
    val muted = if (night) 0xff8fa7bf.toInt() else 0xff5a6f87.toInt()
    val accent = if (night) 0xff38bdf8.toInt() else 0xff0a84ff.toInt()
    val accentEnd = if (night) 0xff22d3ee.toInt() else 0xff00b4d8.toInt()
    val onAccent = if (night) 0xff041e2e.toInt() else Color.WHITE
    val accentSoft = if (night) 0x3338bdf8.toInt() else 0x220a84ff.toInt()
    val warnSoft = if (night) 0x33fbbf24.toInt() else 0x29f59e0b.toInt()
    val warnInk = if (night) 0xfffbbf24.toInt() else 0xffb45309.toInt()
    val danger = if (night) 0xfff87171.toInt() else 0xffdc2626.toInt()
    val dangerSoft = if (night) 0x2ef87171.toInt() else 0x1fdc2626.toInt()
    val nowLine = if (night) 0xfffb7185.toInt() else 0xffe11d48.toInt()

    val heroStart = if (night) 0xff0d3c61.toInt() else 0xff0a84ff.toInt()
    val heroMid = if (night) 0xff0e4d69.toInt() else 0xff1697f3.toInt()
    val heroEnd = if (night) 0xff0d2c47.toInt() else 0xff00b4d8.toInt()

    fun courseAccent(color: Int) = if (color == 0) accent else color or 0xff000000.toInt()

    fun courseGlass(color: Int): Int {
        val tone = courseAccent(color)
        val alpha = if (night) 0x44 else 0x2a
        return (alpha shl 24) or (tone and 0x00ffffff)
    }

    fun courseBorder(color: Int): Int {
        val tone = courseAccent(color)
        val alpha = if (night) 0x70 else 0x52
        return (alpha shl 24) or (tone and 0x00ffffff)
    }

    fun courseMutedGlass(): Int = if (night) 0x1affffff else 0x160f1d2e
}

internal fun Context.ambientCanvas(colors: PhoneColors) = GradientDrawable(
    GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(colors.bgTop, colors.bgMid, colors.bgBottom),
)

internal fun Context.rounded(color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 1) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != 0) setStroke(dp(strokeDp).coerceAtLeast(1), strokeColor)
    }

internal fun Context.glassDrawable(colors: PhoneColors, radiusDp: Int, solid: Boolean = false) =
    GradientDrawable().apply {
        setColor(if (solid) colors.glassSolid else colors.glass)
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1).coerceAtLeast(1), colors.rim)
    }

internal fun Context.heroGlass(colors: PhoneColors, radiusDp: Int) = GradientDrawable(
    GradientDrawable.Orientation.TL_BR, intArrayOf(colors.heroStart, colors.heroMid, colors.heroEnd),
).apply {
    cornerRadius = dp(radiusDp).toFloat()
    setStroke(dp(1).coerceAtLeast(1), if (colors.night) 0x4580d8ff else 0x66ffffff)
}

internal fun Context.glassRipple(fill: Int, radiusDp: Int, strokeColor: Int = 0): RippleDrawable {
    val rippleColor = if (isNightMode()) 0x3367e8f9 else 0x200a84ff
    return RippleDrawable(
        ColorStateList.valueOf(rippleColor),
        rounded(fill, radiusDp, strokeColor),
        rounded(Color.WHITE, radiusDp),
    )
}

internal fun Context.gradientRipple(start: Int, end: Int, radiusDp: Int, strokeColor: Int = 0x55ffffff): RippleDrawable {
    val bg = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(start, end)).apply {
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != 0) setStroke(dp(1).coerceAtLeast(1), strokeColor)
    }
    return RippleDrawable(ColorStateList.valueOf(0x38ffffff), bg, rounded(Color.WHITE, radiusDp))
}

internal fun Context.label(value: CharSequence, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    if (bold) setTypeface(typeface, Typeface.BOLD)
}

internal fun View.attachSpringPress() {
    setOnTouchListener { v, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(0.965f).scaleY(0.965f).setDuration(80L).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(170L)
                    .setInterpolator(OvershootInterpolator(1.6f)).start()
        }
        false
    }
}

internal fun View.animatePageEnter(directionX: Int = 0) {
    alpha = 0f
    if (directionX != 0) {
        translationX = context.dp(directionX * 26).toFloat()
        animate().alpha(1f).translationX(0f).setDuration(220L).setInterpolator(DecelerateInterpolator()).start()
    } else {
        translationY = context.dp(12).toFloat()
        animate().alpha(1f).translationY(0f).setDuration(220L).setInterpolator(DecelerateInterpolator()).start()
    }
}

internal fun View.animateStagger(index: Int) {
    val capped = index.coerceAtMost(5)
    alpha = 0f
    translationY = context.dp(14).toFloat()
    animate().alpha(1f).translationY(0f)
        .setStartDelay(capped * 32L)
        .setDuration(240L)
        .setInterpolator(DecelerateInterpolator())
        .start()
}

internal fun Context.pillButton(
    text: String, colors: PhoneColors, primary: Boolean = true, danger: Boolean = false, click: () -> Unit,
) = TextView(this).apply {
    this.text = text
    textSize = 16f
    setTypeface(typeface, Typeface.BOLD)
    gravity = Gravity.CENTER
    setTextColor(when {
        danger -> colors.danger
        primary -> colors.onAccent
        else -> colors.accent
    })
    background = when {
        danger -> glassRipple(colors.dangerSoft, 24, colors.border)
        primary -> gradientRipple(colors.accent, colors.accentEnd, 24)
        else -> glassRipple(colors.accentSoft, 24, colors.rim)
    }
    setPadding(dp(20), dp(12), dp(20), dp(12))
    minHeight = dp(50)
    isFocusable = true
    attachSpringPress()
    setOnClickListener { click() }
}

internal fun Context.tonalButton(text: String, colors: PhoneColors, click: () -> Unit) =
    pillButton(text, colors, primary = false, click = click)

internal fun Context.badgeChip(
    text: String, bg: Int, fg: Int, stroke: Int = 0, click: (() -> Unit)? = null,
) = TextView(this).apply {
    this.text = text
    textSize = 13.5f
    setTypeface(typeface, Typeface.BOLD)
    gravity = Gravity.CENTER
    setTextColor(fg)
    background = if (click != null) glassRipple(bg, 16, stroke) else rounded(bg, 16, stroke)
    setPadding(dp(12), dp(6), dp(12), dp(6))
    if (click != null) {
        isFocusable = true
        attachSpringPress()
        setOnClickListener { click() }
    }
}

internal class GlassSwitch(
    context: Context,
    private val colors: PhoneColors,
    initial: Boolean,
    private val onToggle: (Boolean) -> Boolean,
) : FrameLayout(context) {
    var isChecked: Boolean = initial
        private set
    private val thumb = View(context)
    private val travel = context.dp(20).toFloat()

    init {
        layoutParams = LinearLayout.LayoutParams(context.dp(48), context.dp(28))
        addView(thumb, LayoutParams(context.dp(22), context.dp(22), Gravity.CENTER_VERTICAL).apply {
            marginStart = context.dp(3)
        })
        thumb.background = context.rounded(Color.WHITE, 12)
        thumb.elevation = context.dp(2).toFloat()
        syncVisual(animate = false)
        setOnClickListener { toggle() }
    }

    fun toggle() {
        val next = !isChecked
        if (onToggle(next)) {
            isChecked = next
            syncVisual(animate = true)
        }
    }

    private fun syncVisual(animate: Boolean) {
        background = if (isChecked) {
            GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(colors.accent, colors.accentEnd)).apply {
                cornerRadius = context.dp(14).toFloat()
            }
        } else {
            context.rounded(colors.glassAlt, 14, colors.border)
        }
        val targetX = if (isChecked) travel else 0f
        if (animate) {
            thumb.animate().translationX(targetX).setDuration(180L)
                .setInterpolator(DecelerateInterpolator()).start()
        } else {
            thumb.translationX = targetX
        }
    }
}

internal fun LinearLayout.sectionTitle(title: String, colors: PhoneColors) {
    addView(context.label(title, 15f, colors.muted, bold = true).apply {
        setPadding(context.dp(8), context.dp(22), context.dp(8), context.dp(9))
        letterSpacing = 0.03f
    })
}

internal fun LinearLayout.cardGroup(colors: PhoneColors, build: LinearLayout.() -> Unit): LinearLayout {
    val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = context.glassDrawable(colors, 24)
        elevation = context.dp(if (colors.night) 0 else 2).toFloat()
        clipToOutline = true
        build()
    }
    addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(6) })
    return card
}

internal fun LinearLayout.addDividerIfNeeded(colors: PhoneColors) {
    if (childCount > 0) {
        addView(View(context).apply { setBackgroundColor(colors.border) },
            LinearLayout.LayoutParams(-1, context.dp(1).coerceAtLeast(1)).apply {
                marginStart = context.dp(18)
                marginEnd = context.dp(18)
            })
    }
}

internal fun LinearLayout.settingRow(
    title: String,
    colors: PhoneColors,
    subtitle: String? = null,
    trailing: String? = null,
    danger: Boolean = false,
    click: () -> Unit,
) {
    addDividerIfNeeded(colors)
    val row = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = context.glassRipple(Color.TRANSPARENT, 0)
        setPadding(context.dp(18), context.dp(16), context.dp(16), context.dp(16))
        minimumHeight = context.dp(60)
        isFocusable = true
        setOnClickListener { click() }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.label(title, 16.5f, if (danger) colors.danger else colors.ink, bold = true))
            if (!subtitle.isNullOrBlank()) {
                addView(context.label(subtitle, 13.5f, colors.muted).apply {
                    setPadding(0, context.dp(4), 0, 0)
                })
            }
        }
        addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
        if (!trailing.isNullOrBlank()) {
            addView(context.badgeChip(trailing, colors.glassAlt, colors.ink, colors.border),
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(10) })
        }
        addView(context.label("›", 21f, colors.muted, bold = true).apply {
            setPadding(context.dp(8), 0, 0, 0)
        })
    }
    addView(row, LinearLayout.LayoutParams(-1, -2))
}

internal fun LinearLayout.settingToggle(
    title: String,
    colors: PhoneColors,
    checked: Boolean,
    subtitle: String? = null,
    change: (Boolean) -> Boolean,
) {
    addDividerIfNeeded(colors)
    val sw = GlassSwitch(context, colors, checked, change)
    val row = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = context.glassRipple(Color.TRANSPARENT, 0)
        setPadding(context.dp(18), context.dp(14), context.dp(16), context.dp(14))
        minimumHeight = context.dp(60)
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.label(title, 16.5f, colors.ink, bold = true))
            if (!subtitle.isNullOrBlank()) {
                addView(context.label(subtitle, 13.5f, colors.muted).apply {
                    setPadding(0, context.dp(4), 0, 0)
                })
            }
        }
        addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
        addView(sw, LinearLayout.LayoutParams(context.dp(48), context.dp(28)).apply { marginStart = context.dp(10) })
        setOnClickListener { sw.toggle() }
    }
    addView(row, LinearLayout.LayoutParams(-1, -2))
}
