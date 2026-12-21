package com.owc.phone

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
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
internal val weekdayShortNames = listOf("一", "二", "三", "四", "五", "六", "日")

internal val coursePalette = listOf(
    "蓝色" to 0xff2563eb.toInt(),
    "绿色" to 0xff059669.toInt(),
    "橙色" to 0xffea580c.toInt(),
    "紫色" to 0xff7c3aed.toInt(),
    "粉色" to 0xffdb2777.toInt(),
    "青色" to 0xff0891b2.toInt(),
    "黄色" to 0xffca8a04.toInt(),
    "深蓝" to 0xff4338ca.toInt(),
    "红色" to 0xffdc2626.toInt(),
    "草绿" to 0xff65a30d.toInt(),
    "湖蓝" to 0xff0d9488.toInt(),
    "棕色" to 0xffb45309.toInt(),
)

/** Blend [fg] over [bg] at [ratio] (0f..1f) into an opaque ARGB color. */
internal fun blendOpaque(bg: Int, fg: Int, ratio: Float): Int {
    val t = ratio.coerceIn(0f, 1f)
    val inv = 1f - t
    val r = (Color.red(bg) * inv + Color.red(fg) * t).roundToInt().coerceIn(0, 255)
    val g = (Color.green(bg) * inv + Color.green(fg) * t).roundToInt().coerceIn(0, 255)
    val b = (Color.blue(bg) * inv + Color.blue(fg) * t).roundToInt().coerceIn(0, 255)
    return Color.rgb(r, g, b)
}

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

    // Clean native HyperOS / iOS Calendar neutral canvas & surfaces
    val background = if (night) 0xff000000.toInt() else 0xfff5f6f8.toInt()
    val surface = if (night) 0xff14171e.toInt() else 0xffffffff.toInt()
    val surfaceSubtle = if (night) 0xff1e222b.toInt() else 0xffeef1f5.toInt()
    val barBackground = if (night) 0xff0c0e13.toInt() else 0xffffffff.toInt()
    val breakBandBg = if (night) 0xff0d1016.toInt() else 0xfff5f6f8.toInt()

    val border = if (night) 0xff222732.toInt() else 0xffe8ecf2.toInt()
    val gridLine = if (night) 0xff1c202a.toInt() else 0xffeaedf2.toInt()

    // Crisp typography & restrained single accent
    val ink = if (night) 0xfff3f4f6.toInt() else 0xff111827.toInt()
    val muted = if (night) 0xff8b94a5.toInt() else 0xff6b7280.toInt()
    val accent = if (night) 0xff3b82f6.toInt() else 0xff1677ff.toInt()
    val onAccent = Color.WHITE
    val accentSoft = if (night) 0x293b82f6 else 0x161677ff
    val danger = if (night) 0xfff87171.toInt() else 0xffdc2626.toInt()
    val dangerSoft = if (night) 0x26f87171 else 0x18dc2626
    val nowLine = if (night) 0xfff43f5e.toInt() else 0xffe11d48.toInt()
    val todayColumnBg = if (night) 0x0f3b82f6 else 0x0a1677ff

    fun courseAccent(color: Int) = if (color == 0) accent else color or 0xff000000.toInt()

    /** Solid soft-tinted course tile background (no muddy alpha glass). */
    fun courseTileBg(color: Int): Int {
        val tone = courseAccent(color)
        return if (night) blendOpaque(0xff14171e.toInt(), tone, 0.28f)
        else blendOpaque(Color.WHITE, tone, 0.14f)
    }

    /** Crisp readable title color harmonized with course tile background. */
    fun courseTileText(color: Int): Int {
        val tone = courseAccent(color)
        return if (night) blendOpaque(Color.WHITE, tone, 0.22f)
        else blendOpaque(0xff0f172a.toInt(), tone, 0.52f)
    }

    /** Room / secondary text color on course tile. */
    fun courseTileSub(color: Int): Int {
        val tone = courseAccent(color)
        return if (night) blendOpaque(0xffd1d5db.toInt(), tone, 0.38f)
        else blendOpaque(0xff334155.toInt(), tone, 0.65f)
    }

    fun courseMutedBg(): Int = if (night) 0xff161920.toInt() else 0xffeff1f5.toInt()
}

internal fun Context.ambientCanvas(colors: PhoneColors) = ColorDrawable(colors.background)

internal fun Context.rounded(color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 1) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != 0) setStroke(dp(strokeDp).coerceAtLeast(1), strokeColor)
    }

internal fun Context.topRounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
    setColor(color)
    val r = dp(radiusDp).toFloat()
    cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
}

internal fun Context.surfaceCardBg(colors: PhoneColors, radiusDp: Int = 16) =
    rounded(colors.surface, radiusDp, colors.border)

internal fun Context.glassRipple(fill: Int, radiusDp: Int, strokeColor: Int = 0): RippleDrawable {
    val rippleColor = if (isNightMode()) 0x26ffffff else 0x16000000
    return RippleDrawable(
        ColorStateList.valueOf(rippleColor),
        rounded(fill, radiusDp, strokeColor),
        rounded(Color.WHITE, radiusDp),
    )
}

internal fun Context.label(value: CharSequence, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    if (bold) setTypeface(typeface, Typeface.BOLD)
}

internal fun View.animatePageSlide(directionX: Int) {
    if (directionX == 0) return
    alpha = 0.72f
    translationX = context.dp(directionX * 22).toFloat()
    animate().alpha(1f).translationX(0f).setDuration(150L).setInterpolator(DecelerateInterpolator()).start()
}

internal fun Context.pillButton(
    text: String,
    colors: PhoneColors,
    primary: Boolean = true,
    danger: Boolean = false,
    compact: Boolean = false,
    click: () -> Unit,
) = TextView(this).apply {
    this.text = text
    textSize = if (compact) 13.5f else 15.5f
    setTypeface(typeface, Typeface.BOLD)
    gravity = Gravity.CENTER
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    setTextColor(when {
        danger -> colors.danger
        primary -> colors.onAccent
        else -> colors.accent
    })
    background = when {
        danger -> glassRipple(colors.dangerSoft, if (compact) 10 else 12)
        primary -> glassRipple(colors.accent, if (compact) 10 else 12)
        else -> glassRipple(colors.accentSoft, if (compact) 10 else 12)
    }
    setPadding(dp(if (compact) 10 else 16), dp(if (compact) 6 else 10), dp(if (compact) 10 else 16), dp(if (compact) 6 else 10))
    minHeight = dp(if (compact) 40 else 46)
    isFocusable = true
    setOnClickListener { click() }
}

internal fun Context.tonalButton(
    text: String,
    colors: PhoneColors,
    compact: Boolean = false,
    click: () -> Unit,
) = pillButton(text, colors, primary = false, compact = compact, click = click)

internal fun Context.neutralButton(
    text: String,
    colors: PhoneColors,
    compact: Boolean = false,
    click: () -> Unit,
) = TextView(this).apply {
    this.text = text
    textSize = if (compact) 13.5f else 15.5f
    setTypeface(typeface, Typeface.BOLD)
    gravity = Gravity.CENTER
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    setTextColor(colors.ink)
    background = glassRipple(colors.surfaceSubtle, if (compact) 10 else 12)
    setPadding(dp(if (compact) 10 else 16), dp(if (compact) 6 else 10), dp(if (compact) 10 else 16), dp(if (compact) 6 else 10))
    minHeight = dp(if (compact) 40 else 46)
    isFocusable = true
    setOnClickListener { click() }
}

internal fun Context.compactChip(
    text: String,
    bg: Int,
    fg: Int,
    stroke: Int = 0,
    click: (() -> Unit)? = null,
) = TextView(this).apply {
    this.text = text
    textSize = 13f
    setTypeface(typeface, Typeface.BOLD)
    gravity = Gravity.CENTER
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    setTextColor(fg)
    background = if (click != null) glassRipple(bg, 10, stroke) else rounded(bg, 10, stroke)
    setPadding(dp(10), dp(5), dp(10), dp(5))
    if (click != null) {
        isFocusable = true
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
        layoutParams = LinearLayout.LayoutParams(context.dp(46), context.dp(26))
        addView(thumb, LayoutParams(context.dp(20), context.dp(20), Gravity.CENTER_VERTICAL).apply {
            marginStart = context.dp(3)
        })
        thumb.background = context.rounded(Color.WHITE, 10)
        thumb.elevation = context.dp(1).toFloat()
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
            context.rounded(colors.accent, 13)
        } else {
            context.rounded(if (colors.night) 0xff2d3340.toInt() else 0xffd1d5db.toInt(), 13)
        }
        val targetX = if (isChecked) travel else 0f
        if (animate) {
            thumb.animate().translationX(targetX).setDuration(150L)
                .setInterpolator(DecelerateInterpolator()).start()
        } else {
            thumb.translationX = targetX
        }
    }
}

internal fun LinearLayout.sectionTitle(title: String, colors: PhoneColors) {
    addView(context.label(title, 13f, colors.muted, bold = true).apply {
        setPadding(context.dp(6), context.dp(18), context.dp(6), context.dp(7))
    })
}

internal fun LinearLayout.cardGroup(colors: PhoneColors, build: LinearLayout.() -> Unit): LinearLayout {
    val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = context.surfaceCardBg(colors, 16)
        clipToOutline = true
        build()
    }
    addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(4) })
    return card
}

internal fun LinearLayout.addDividerIfNeeded(colors: PhoneColors, insetDp: Int = 16) {
    if (childCount > 0) {
        addView(View(context).apply { setBackgroundColor(colors.border) },
            LinearLayout.LayoutParams(-1, 1).apply {
                marginStart = context.dp(insetDp)
                marginEnd = context.dp(insetDp)
            })
    }
}

internal fun LinearLayout.settingRow(
    title: String,
    colors: PhoneColors,
    subtitle: String? = null,
    trailing: String? = null,
    trailingAccent: Boolean = false,
    danger: Boolean = false,
    click: () -> Unit,
) {
    addDividerIfNeeded(colors)
    val row = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = context.glassRipple(Color.TRANSPARENT, 0)
        setPadding(context.dp(16), context.dp(14), context.dp(14), context.dp(14))
        minimumHeight = context.dp(52)
        isFocusable = true
        setOnClickListener { click() }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.label(title, 15.5f, if (danger) colors.danger else colors.ink))
            if (!subtitle.isNullOrBlank()) {
                addView(context.label(subtitle, 12.5f, colors.muted).apply {
                    setPadding(0, context.dp(3), 0, 0)
                })
            }
        }
        addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
        if (!trailing.isNullOrBlank()) {
            addView(context.label(
                trailing,
                14f,
                if (trailingAccent) colors.accent else colors.muted,
                bold = trailingAccent,
            ).apply {
                fontFeatureSettings = "tnum"
                setPadding(context.dp(10), 0, 0, 0)
            })
        }
        addView(context.label("›", 19f, colors.muted).apply {
            includeFontPadding = false
            setPadding(context.dp(6), 0, 0, 0)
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
        setPadding(context.dp(16), context.dp(12), context.dp(14), context.dp(12))
        minimumHeight = context.dp(52)
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.label(title, 15.5f, colors.ink))
            if (!subtitle.isNullOrBlank()) {
                addView(context.label(subtitle, 12.5f, colors.muted).apply {
                    setPadding(0, context.dp(3), 0, 0)
                })
            }
        }
        addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
        addView(sw, LinearLayout.LayoutParams(context.dp(46), context.dp(26)).apply { marginStart = context.dp(10) })
        setOnClickListener { sw.toggle() }
    }
    addView(row, LinearLayout.LayoutParams(-1, -2))
}
