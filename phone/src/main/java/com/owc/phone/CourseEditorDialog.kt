package com.owc.phone

import android.app.Activity
import android.app.TimePickerDialog
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.owc.shared.CourseItem
import com.owc.shared.ScheduleEngine
import com.owc.shared.formatMin
import java.util.UUID
import kotlin.math.abs

internal fun Activity.form() = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
}

internal fun LinearLayout.caption(text: String) {
    addView(context.label(text, 14f, PhoneColors(context).muted, true).apply {
        setPadding(context.dp(2), context.dp(11), 0, context.dp(5))
    })
}

internal fun LinearLayout.field(label: String, initial: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText {
    val colors = PhoneColors(context)
    caption(label)
    return EditText(context).apply {
        setSingleLine(true)
        inputType = type
        textSize = 16f
        setText(initial)
        setTextColor(colors.ink)
        setHintTextColor(colors.muted)
        background = context.rounded(colors.glassAlt, 14, colors.border)
        setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
        contentDescription = label
        this@field.addView(this, LinearLayout.LayoutParams(-1, -2))
    }
}

internal fun Activity.showForm(
    title: String,
    body: LinearLayout,
    neutral: Pair<String, () -> Unit>? = null,
    save: () -> String?,
): android.app.Dialog {
    val colors = PhoneColors(this)
    val maxH = (resources.displayMetrics.heightPixels * 0.58f).toInt()
    return buildGlassSheet(title) { dialog, sheet ->
        val scroll = MaxHeightScrollView(this, maxH).apply {
            addView(body)
        }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        val bar = LinearLayout(this)
        if (neutral != null) {
            bar.addView(pillButton(neutral.first, colors, primary = false, danger = true) {
                dialog.dismiss()
                neutral.second()
            }, LinearLayout.LayoutParams(0, dp(48), 0.9f).apply { marginEnd = dp(8) })
        }
        bar.addView(tonalButton("取消", colors) { dialog.dismiss() },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
        bar.addView(pillButton("保存", colors, primary = true) {
            val error = save()
            if (error == null) dialog.dismiss() else Toast.makeText(this@showForm, error, Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, dp(48), 1.2f))
        sheet.addView(bar)
    }
}

object CourseEditorDialog {
    private fun findPeriodRange(periods: List<PeriodSlot>, startMin: Int, endMin: Int): Pair<Int, Int> {
        if (periods.isEmpty()) return 0 to 0
        val s = periods.indexOfFirst { it.startMin == startMin }
            .takeIf { it >= 0 }
            ?: periods.indices.minByOrNull { abs(periods[it].startMin - startMin) }
            ?: 0
        val e = periods.indexOfLast { it.endMin == endMin }
            .takeIf { it >= s }
            ?: periods.indices.minByOrNull { abs(periods[it].endMin - endMin) }?.coerceAtLeast(s)
            ?: s
        return s to e
    }

    fun show(
        activity: Activity,
        periods: List<PeriodSlot>,
        course: CourseItem? = null,
        initialWeekday: Int = 1,
        initialStartMin: Int? = null,
        initialEndMin: Int? = null,
        totalWeeks: Int = 18,
        defaultColor: Int = coursePalette.first().second,
        photoActionLabel: String? = null,
        onPhotoAction: (() -> Unit)? = null,
        onDelete: (() -> Unit)? = null,
        onSave: (CourseItem) -> Boolean,
    ) = with(activity) {
        val colors = PhoneColors(this)
        val body = form()
        val name = body.field("课程名称", course?.name.orEmpty())
        val room = body.field("教室 / 地点", course?.room.orEmpty())
        val teacher = body.field("教师", course?.teacher.orEmpty())
        val day = GlassSelector(this, "上课日", weekdayNames, (course?.weekday ?: initialWeekday) - 1)
        body.addView(day.view)

        var start = course?.startMin ?: initialStartMin ?: periods.first().startMin
        var end = course?.endMin ?: initialEndMin ?: periods.first().endMin

        body.caption("上课时间（优先选课表节次，支持自定义）")
        val timeRow = LinearLayout(this)
        body.addView(timeRow)
        lateinit var startButton: TextView
        lateinit var endButton: TextView
        fun startTag(): String {
            val matched = periods.firstOrNull { it.startMin == start }
            return if (matched != null) "开始 第${matched.index}节 ${formatMin(start)}" else "开始 ${formatMin(start)}"
        }
        fun endTag(): String {
            val matched = periods.firstOrNull { it.endMin == end }
            return if (matched != null) "结束 第${matched.index}节 ${formatMin(end)}" else "结束 ${formatMin(end)}"
        }
        fun refreshTimes() {
            startButton.text = startTag()
            endButton.text = endTag()
        }
        startButton = tonalButton(startTag(), colors) {
            val exactIdx = periods.indexOfFirst { it.startMin == start }
            val items = periods.map { "第${it.index}节 开始 · ${formatMin(it.startMin)}" } + "自行调整时间…"
            val preselect = if (exactIdx >= 0) exactIdx else items.lastIndex
            glassSingleChoiceSheet("选择开始时间", items, preselect) { which ->
                if (which < periods.size) {
                    val slot = periods[which]
                    start = slot.startMin
                    if (end <= start) end = slot.endMin
                    refreshTimes()
                } else {
                    TimePickerDialog(activity, { _, h, m ->
                        start = h * 60 + m
                        refreshTimes()
                    }, start / 60, start % 60, true).show()
                }
            }
        }.apply {
            textSize = 13.5f
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        endButton = tonalButton(endTag(), colors) {
            val exactIdx = periods.indexOfLast { it.endMin == end }
            val items = periods.map { "第${it.index}节 结束 · ${formatMin(it.endMin)}" } + "自行调整时间…"
            val preselect = if (exactIdx >= 0) exactIdx else items.lastIndex
            glassSingleChoiceSheet("选择结束时间", items, preselect) { which ->
                if (which < periods.size) {
                    val slot = periods[which]
                    end = slot.endMin
                    if (start >= end) start = slot.startMin
                    refreshTimes()
                } else {
                    TimePickerDialog(activity, { _, h, m ->
                        end = h * 60 + m
                        refreshTimes()
                    }, end / 60, end % 60, true).show()
                }
            }
        }.apply {
            textSize = 13.5f
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        timeRow.addView(startButton, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
        timeRow.addView(endButton, LinearLayout.LayoutParams(0, dp(46), 1f))
        body.addView(tonalButton("按节次快捷选择", colors) {
            val (curStart, curEnd) = findPeriodRange(periods, start, end)
            pickPeriods(activity, periods, curStart, curEnd) { first, last ->
                start = first.startMin
                end = last.endMin
                refreshTimes()
            }
        }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })

        val safeTotalWeeks = totalWeeks.coerceIn(1, 30)
        var weeks = course?.weeks ?: "1-$safeTotalWeeks"
        body.caption("上课周次（本学期共 ${safeTotalWeeks} 周）")
        lateinit var weekBtn: TextView
        weekBtn = tonalButton("周次 · 第 $weeks 周", colors) {
            pickWeeks(activity, weeks, safeTotalWeeks) {
                weeks = it
                weekBtn.text = "周次 · 第 $weeks 周"
            }
        }
        body.addView(weekBtn, LinearLayout.LayoutParams(-1, dp(46)))

        body.caption("卡片颜色")
        var selectedColor = course?.color?.takeIf { it != 0 } ?: defaultColor
        val swatchBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(6))
        }
        val swatches = mutableListOf<Pair<Int, TextView>>()
        fun refreshSwatches() {
            for ((swatchColor, view) in swatches) {
                val active = swatchColor == selectedColor
                view.text = if (active) "✓" else ""
                view.background = rounded(swatchColor, 18, if (active) colors.ink else 0, if (active) 2 else 0)
            }
        }
        coursePalette.chunked(6).forEach { chunk ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(8))
            }
            for ((_, swatchColor) in chunk) {
                val dot = TextView(this).apply {
                    gravity = Gravity.CENTER
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    attachSpringPress()
                    setOnClickListener {
                        selectedColor = swatchColor
                        refreshSwatches()
                    }
                }
                swatches += swatchColor to dot
                row.addView(dot, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(10) })
            }
            swatchBox.addView(row)
        }
        refreshSwatches()
        body.addView(swatchBox)

        var hostDialog: android.app.Dialog? = null
        if (!photoActionLabel.isNullOrBlank() && onPhotoAction != null) {
            body.caption("课程照片备注")
            body.addView(tonalButton(photoActionLabel, colors) {
                hostDialog?.dismiss()
                onPhotoAction()
            }, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(4) })
        }

        val delete = onDelete?.let { action ->
            "删除" to {
                glassConfirmSheet("删除课程", "确定删除这条上课安排？", confirmText = "删除", danger = true) { action() }
                Unit
            }
        }
        hostDialog = showForm(if (course == null) "添加课程" else "编辑课程", body, delete) {
            val title = name.text.toString().trim()
            when {
                title.isEmpty() -> "请输入课程名称"
                start >= end -> "结束时间必须晚于开始时间"
                ScheduleEngine.parseWeeks(weeks).isEmpty() -> "请至少选择一周"
                else -> {
                    val saved = onSave(CourseItem(
                        course?.id ?: UUID.randomUUID().toString(),
                        title,
                        room.text.toString().trim(),
                        teacher.text.toString().trim(),
                        day.selectedIndex + 1,
                        start,
                        end,
                        weeks,
                        selectedColor,
                    ))
                    if (saved) null else "未能保存课程"
                }
            }
        }
    }

    internal fun pickColor(activity: Activity, current: Int, onPick: (Int) -> Unit) {
        val names = coursePalette.map { it.first }
        val index = coursePalette.indexOfFirst { it.second == current }.coerceAtLeast(0)
        activity.glassSingleChoiceSheet("统一修改课程颜色", names, index) { which ->
            onPick(coursePalette[which].second)
        }
    }

    internal fun pickPeriods(
        activity: Activity,
        periods: List<PeriodSlot>,
        initialStartIdx: Int = 0,
        initialEndIdx: Int = initialStartIdx,
        onPick: (PeriodSlot, PeriodSlot) -> Unit,
    ) {
        val body = activity.form()
        val labels = periods.map(PeriodSlot::displayName)
        val safeStart = initialStartIdx.coerceIn(0, (periods.size - 1).coerceAtLeast(0))
        val safeEnd = initialEndIdx.coerceIn(safeStart, (periods.size - 1).coerceAtLeast(0))
        val first = GlassSelector(activity, "开始节次", labels, safeStart)
        val last = GlassSelector(activity, "结束节次", labels, safeEnd)
        body.addView(first.view)
        body.addView(last.view)
        activity.showForm("选择节次", body) {
            val from = first.selectedIndex
            val to = last.selectedIndex
            if (from > to) "结束节次不能早于开始节次" else {
                onPick(periods[from], periods[to])
                null
            }
        }
    }

    private fun pickWeeks(activity: Activity, initial: String, totalWeeks: Int, onPick: (String) -> Unit) {
        val selected = ScheduleEngine.parseWeeks(initial)
        val maxWeek = maxOf(totalWeeks, selected.maxOrNull() ?: totalWeeks)
        val weeks = (1..maxWeek).toList()
        val checked = BooleanArray(weeks.size) { weeks[it] in selected }
        val half = (totalWeeks / 2).coerceAtLeast(1)
        activity.glassMultiChoiceSheet(
            title = "选择上课周次",
            items = weeks.map { "第${it}周" },
            initialChecked = checked,
            quickLabel = "快捷选择：全选 / 单周 / 双周 / 前后半学期",
            onQuick = { current, refresh ->
                activity.glassActionSheet(
                    "快捷选择周次",
                    listOf(
                        "全选 1–${totalWeeks} 周",
                        "单周 (1–${totalWeeks})",
                        "双周 (1–${totalWeeks})",
                        "前半学期 (1–${half} 周)",
                        "后半学期 (${half + 1}–${totalWeeks} 周)",
                    ),
                ) { mode ->
                    for ((idx, wk) in weeks.withIndex()) {
                        current[idx] = when (mode) {
                            0 -> wk <= totalWeeks
                            1 -> wk <= totalWeeks && wk % 2 == 1
                            2 -> wk <= totalWeeks && wk % 2 == 0
                            3 -> wk in 1..half
                            else -> wk in (half + 1)..totalWeeks
                        }
                    }
                    refresh()
                }
            },
        ) { result ->
            val picked = weeks.filterIndexed { idx, _ -> result[idx] }
            if (picked.isEmpty()) "请至少选择一周" else {
                onPick(formatWeeksCompact(picked))
                null
            }
        }
    }

    internal fun formatWeeksCompact(weeks: List<Int>): String {
        val sorted = weeks.distinct().sorted()
        if (sorted.isEmpty()) return "1-18"
        if (sorted.size >= 3) {
            val diffs = sorted.zipWithNext { a, b -> b - a }.distinct()
            if (diffs == listOf(1)) return "${sorted.first()}-${sorted.last()}"
            if (diffs == listOf(2)) {
                val parity = if (sorted.first() % 2 == 1) "(单)" else "(双)"
                return "${sorted.first()}-${sorted.last()}$parity"
            }
        }
        return sorted.joinToString(",")
    }
}

internal fun PeriodSlot.displayName() = "第${index}节 · ${formatMin(startMin)}–${formatMin(endMin)}"
