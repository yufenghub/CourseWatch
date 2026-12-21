package com.owc.phone

import android.app.Activity
import android.app.Dialog
import android.app.TimePickerDialog
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.owc.shared.CourseItem
import com.owc.shared.ScheduleEngine
import com.owc.shared.formatMin
import java.util.UUID

internal fun Activity.form() = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
}

internal fun LinearLayout.caption(text: String) {
    addView(context.label(text, 13f, PhoneColors(context).muted, true).apply {
        setPadding(context.dp(2), context.dp(10), 0, context.dp(5))
    })
}

internal fun LinearLayout.field(
    label: String,
    initial: String,
    type: Int = InputType.TYPE_CLASS_TEXT,
    hint: String? = null,
    imeAction: Int = EditorInfo.IME_ACTION_DONE,
): EditText {
    val colors = PhoneColors(context)
    if (hint == null) caption(label)
    return EditText(context).apply {
        setSingleLine(true)
        inputType = type
        imeOptions = imeAction
        textSize = 15.5f
        setText(initial)
        if (hint != null) this.hint = hint
        setTextColor(colors.ink)
        setHintTextColor(colors.muted)
        background = context.rounded(colors.surfaceSubtle, 12)
        setPadding(context.dp(14), context.dp(11), context.dp(14), context.dp(11))
        contentDescription = label
        this@field.addView(this, LinearLayout.LayoutParams(-1, -2))
    }
}

internal fun Activity.showForm(
    title: String,
    body: LinearLayout,
    headerAction: Pair<String, (Dialog) -> Unit>? = null,
    headerActionDanger: Boolean = false,
    save: () -> String?,
): Dialog {
    val colors = PhoneColors(this)
    val maxH = (resources.displayMetrics.heightPixels * 0.62f).toInt()
    return buildGlassSheet(
        title = title,
        showClose = false,
        headerAction = headerAction,
        headerActionDanger = headerActionDanger,
    ) { dialog, sheet ->
        val scroll = MaxHeightScrollView(this, maxH).apply {
            addView(body)
        }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        val bar = LinearLayout(this).apply {
            addView(neutralButton("取消", colors) { dialog.dismiss() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(pillButton("保存", colors, primary = true) {
                val error = save()
                if (error == null) dialog.dismiss() else Toast.makeText(this@showForm, error, Toast.LENGTH_SHORT).show()
            }, LinearLayout.LayoutParams(0, -2, 1.3f))
        }
        sheet.addView(bar)
    }
}

object CourseEditorDialog {
    fun show(
        activity: Activity,
        periods: List<PeriodSlot>,
        course: CourseItem? = null,
        initialWeekday: Int = 1,
        initialStartMin: Int? = null,
        initialEndMin: Int? = null,
        presetName: String = "",
        presetTeacher: String = "",
        totalWeeks: Int = 18,
        defaultColor: Int = coursePalette.first().second,
        onDelete: (() -> Unit)? = null,
        onSave: (CourseItem) -> Boolean,
    ) = with(activity) {
        val colors = PhoneColors(this)
        val body = form()

        val name = body.field(
            label = "课程名称",
            initial = course?.name ?: presetName,
            hint = "课程名称",
            imeAction = EditorInfo.IME_ACTION_NEXT,
        )

        val metaRow = LinearLayout(this).apply {
            setPadding(0, dp(8), 0, 0)
        }
        val roomHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val room = roomHost.field(
            label = "教室",
            initial = course?.room.orEmpty(),
            hint = "教室（选填）",
            imeAction = EditorInfo.IME_ACTION_NEXT,
        )
        val teacherHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val teacher = teacherHost.field(
            label = "教师",
            initial = course?.teacher ?: presetTeacher,
            hint = "教师（选填）",
            imeAction = EditorInfo.IME_ACTION_DONE,
        )
        metaRow.addView(roomHost, LinearLayout.LayoutParams(0, -2, 1.15f).apply { marginEnd = dp(8) })
        metaRow.addView(teacherHost, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(metaRow)

        // Inline 7-day selector bar
        body.caption("星期")
        var selectedWeekday = (course?.weekday ?: initialWeekday).coerceIn(1, 7)
        val dayViews = mutableListOf<TextView>()
        fun refreshDays() {
            dayViews.forEachIndexed { idx, tv ->
                val active = (idx + 1) == selectedWeekday
                tv.setTextColor(if (active) colors.onAccent else colors.ink)
                tv.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                tv.background = glassRipple(if (active) colors.accent else colors.surfaceSubtle, 10)
            }
        }
        val dayRow = LinearLayout(this)
        weekdayShortNames.forEachIndexed { idx, shortName ->
            val tv = TextView(this).apply {
                text = shortName
                textSize = 14f
                gravity = Gravity.CENTER
                setOnClickListener {
                    selectedWeekday = idx + 1
                    refreshDays()
                }
            }
            dayViews += tv
            dayRow.addView(tv, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                if (idx < 6) marginEnd = dp(5)
            })
        }
        refreshDays()
        body.addView(dayRow)

        val firstPeriod = periods.firstOrNull()
        val defaultStart = firstPeriod?.startMin ?: 480
        val defaultEnd = periods.getOrNull(1)?.takeIf { firstPeriod != null && it.startMin - firstPeriod.endMin < 60 }?.endMin
            ?: firstPeriod?.endMin ?: 570
        var start = course?.startMin ?: initialStartMin ?: defaultStart
        var end = course?.endMin ?: initialEndMin ?: defaultEnd

        body.caption("时间")
        val timeRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        lateinit var startButton: TextView
        lateinit var endButton: TextView
        fun startTag(): String {
            val matched = periods.firstOrNull { it.startMin == start }
            return if (matched != null) "第${matched.index}节 ${formatMin(start)}" else formatMin(start)
        }
        fun endTag(): String {
            val matched = periods.firstOrNull { it.endMin == end }
            return if (matched != null) "第${matched.index}节 ${formatMin(end)}" else formatMin(end)
        }
        fun refreshTimes() {
            startButton.text = "${startTag()} ▾"
            endButton.text = "${endTag()} ▾"
        }
        startButton = neutralButton("", colors, compact = true) {
            val exactIdx = periods.indexOfFirst { it.startMin == start }
            val items = periods.map { "第${it.index}节  ${formatMin(it.startMin)}" } + "自定义时间"
            val preselect = if (exactIdx >= 0) exactIdx else items.lastIndex
            glassSingleChoiceSheet("开始时间", items, preselect) { which ->
                if (which < periods.size) {
                    val slot = periods[which]
                    start = slot.startMin
                    if (end <= start) {
                        val nextSlot = periods.getOrNull(which + 1)
                        end = if (nextSlot != null && nextSlot.startMin - slot.endMin < 60) nextSlot.endMin else slot.endMin
                    }
                    refreshTimes()
                } else {
                    TimePickerDialog(activity, { _, h, m ->
                        start = h * 60 + m
                        refreshTimes()
                    }, start / 60, start % 60, true).show()
                }
            }
        }.apply {
            fontFeatureSettings = "tnum"
        }
        endButton = neutralButton("", colors, compact = true) {
            val exactIdx = periods.indexOfLast { it.endMin == end }
            val items = periods.map { "第${it.index}节  ${formatMin(it.endMin)}" } + "自定义时间"
            val preselect = if (exactIdx >= 0) exactIdx else items.lastIndex
            glassSingleChoiceSheet("结束时间", items, preselect) { which ->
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
            fontFeatureSettings = "tnum"
        }
        refreshTimes()
        timeRow.addView(startButton, LinearLayout.LayoutParams(0, -2, 1f))
        timeRow.addView(label("—", 14f, colors.muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), 0)
        })
        timeRow.addView(endButton, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(timeRow)

        val safeTotalWeeks = totalWeeks.coerceIn(1, 30)
        var weeks = course?.weeks ?: "1-$safeTotalWeeks"
        body.caption("周次")
        lateinit var weekBtn: TextView
        weekBtn = neutralButton("第 $weeks 周 ▾", colors, compact = true) {
            multiWeekGridSheet(
                title = "选择周次",
                totalWeeks = safeTotalWeeks,
                initialSelected = ScheduleEngine.parseWeeks(weeks),
            ) { picked ->
                if (picked.isEmpty()) "请至少选择一周" else {
                    weeks = formatWeeksCompact(picked)
                    weekBtn.text = "第 $weeks 周 ▾"
                    null
                }
            }
        }.apply {
            fontFeatureSettings = "tnum"
        }
        body.addView(weekBtn, LinearLayout.LayoutParams(-1, -2))

        // Evenly spaced 2x6 color dots aligned with the 7-day bar
        body.caption("颜色")
        var selectedColor = course?.color?.takeIf { it != 0 } ?: defaultColor
        val swatchBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }
        val swatches = mutableListOf<Pair<Int, TextView>>()
        fun refreshSwatches() {
            for ((swatchColor, view) in swatches) {
                val active = swatchColor == selectedColor
                view.text = if (active) "✓" else ""
                view.background = glassRipple(swatchColor, 16, if (active) colors.ink else 0)
            }
        }
        coursePalette.chunked(6).forEach { chunk ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(8))
            }
            for ((_, swatchColor) in chunk) {
                val cell = LinearLayout(this).apply { gravity = Gravity.CENTER }
                val dot = TextView(this).apply {
                    gravity = Gravity.CENTER
                    textSize = 14f
                    setTextColor(Color.WHITE)
                    setTypeface(typeface, Typeface.BOLD)
                    setOnClickListener {
                        selectedColor = swatchColor
                        refreshSwatches()
                    }
                }
                swatches += swatchColor to dot
                cell.addView(dot, LinearLayout.LayoutParams(dp(32), dp(32)))
                row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
            }
            swatchBox.addView(row)
        }
        refreshSwatches()
        body.addView(swatchBox)

        // Delete confirms FIRST before dismissing editor so cancel never loses unsaved edits!
        val deleteAction: Pair<String, (Dialog) -> Unit>? = onDelete?.let { action ->
            "删除" to { editorDialog ->
                glassConfirmSheet("删除课程", "确定删除这节课？", confirmText = "删除", danger = true) {
                    editorDialog.dismiss()
                    action()
                }
                Unit
            }
        }
        showForm(
            title = if (course == null) "添加课程" else "编辑课程",
            body = body,
            headerAction = deleteAction,
            headerActionDanger = deleteAction != null,
        ) {
            val title = name.text.toString().trim()
            when {
                title.isEmpty() -> "请输入课程名称"
                start >= end -> "结束时间需晚于开始时间"
                ScheduleEngine.parseWeeks(weeks).isEmpty() -> "请至少选择一周"
                else -> {
                    val saved = onSave(CourseItem(
                        course?.id ?: UUID.randomUUID().toString(),
                        title,
                        room.text.toString().trim(),
                        teacher.text.toString().trim(),
                        selectedWeekday,
                        start,
                        end,
                        weeks,
                        selectedColor,
                    ))
                    if (saved) null else "保存失败"
                }
            }
        }
    }

    internal fun pickColor(activity: Activity, current: Int, onPick: (Int) -> Unit) = with(activity) {
        val colors = PhoneColors(this)
        buildGlassSheet("课程颜色") { dialog, sheet ->
            val grid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(4), 0, dp(6))
            }
            coursePalette.chunked(4).forEach { chunk ->
                val row = LinearLayout(this).apply { setPadding(0, 0, 0, dp(10)) }
                for ((labelName, colorVal) in chunk) {
                    val active = colorVal == current
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        background = glassRipple(if (active) colors.surfaceSubtle else Color.TRANSPARENT, 12)
                        setPadding(dp(4), dp(8), dp(4), dp(8))
                        addView(TextView(context).apply {
                            text = if (active) "✓" else ""
                            textSize = 14f
                            setTextColor(Color.WHITE)
                            setTypeface(typeface, Typeface.BOLD)
                            gravity = Gravity.CENTER
                            background = context.rounded(colorVal, 16, if (active) colors.ink else 0, if (active) 2 else 0)
                        }, LinearLayout.LayoutParams(dp(32), dp(32)))
                        addView(label(labelName, 12f, if (active) colors.ink else colors.muted, bold = active).apply {
                            setPadding(0, dp(5), 0, 0)
                        })
                        setOnClickListener {
                            dialog.dismiss()
                            onPick(colorVal)
                        }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
                }
                grid.addView(row)
            }
            sheet.addView(grid)
        }
    }

    /** Compress arbitrary week sets cleanly (e.g., 1-16, 1-15(单), 1-4,9-12). */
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
        val runs = mutableListOf<String>()
        var runStart = sorted.first()
        var runPrev = runStart
        fun flush() {
            runs += when {
                runPrev == runStart -> "$runStart"
                runPrev == runStart + 1 -> "$runStart,$runPrev"
                else -> "$runStart-$runPrev"
            }
        }
        for (i in 1 until sorted.size) {
            val w = sorted[i]
            if (w == runPrev + 1) {
                runPrev = w
            } else {
                flush()
                runStart = w
                runPrev = w
            }
        }
        flush()
        return runs.joinToString(",")
    }
}
