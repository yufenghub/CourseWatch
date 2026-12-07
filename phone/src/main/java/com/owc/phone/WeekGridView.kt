package com.owc.phone

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.owc.shared.CourseItem
import com.owc.shared.ScheduleEngine
import com.owc.shared.formatMin
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs

class WeekGridView(
    context: Context,
    semesterId: String,
    week: Int,
    weekMonday: LocalDate,
    today: LocalDate,
    private val periods: List<PeriodSlot>,
    visibleDays: Set<Int>,
    allCourses: List<CourseItem>,
    showNonCurrentWeek: Boolean,
    mergeSameNameCourses: Boolean,
    holidays: Set<String>,
    workdays: Set<String>,
    skipHolidays: Boolean,
    onPeriods: () -> Unit,
    onHeader: () -> Unit,
    onCamera: (List<CourseItem>) -> Unit,
    onOpenPhotos: (List<CourseItem>) -> Unit,
    onEdit: (List<CourseItem>) -> Unit,
    private val onDragCopy: (source: CourseItem, targetWeekday: Int, startMin: Int, endMin: Int) -> Unit,
    onEmptySlot: (weekday: Int, period: PeriodSlot) -> Unit,
    private val onSwipeWeek: (delta: Int) -> Unit,
) : FrameLayout(context) {
    private data class GridBlock(
        val items: List<CourseItem>,
        val activeThisWeek: Boolean,
        val startIdx: Int,
        val endIdx: Int,
    ) {
        val primary: CourseItem get() = items.first()
    }

    private data class DragState(
        val source: CourseItem,
        val spanPeriods: Int,
        val originDay: Int,
        val originStartIdx: Int,
        val ghostCard: LinearLayout,
        val ghostHint: TextView,
        val dropHighlight: View,
        var targetDay: Int = originDay,
        var targetStartIdx: Int = originStartIdx,
    )

    private val colors = PhoneColors(context)
    private val sortedDays = visibleDays.sorted()
    private val rowHeight = context.dp(66)
    private val dayColumnViews = mutableListOf<FrameLayout>()
    private val gridScroll: ScrollView
    private val dragOverlay: FrameLayout

    private var downX = 0f
    private var downY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var dragState: DragState? = null

    private fun mapPeriodRange(startMin: Int, endMin: Int): Pair<Int, Int> {
        if (periods.isEmpty()) return 0 to 0
        // Snap cleanly to the exact period indices covered by this course so cards fill 100% of their grid cells.
        val exactStart = periods.indexOfFirst { it.startMin == startMin }
        val s = if (exactStart >= 0) {
            exactStart
        } else {
            val overlapping = periods.indexOfFirst { it.endMin > startMin }
            if (overlapping >= 0) overlapping
            else periods.indices.minByOrNull { abs(periods[it].startMin - startMin) } ?: 0
        }
        val exactEnd = periods.indexOfLast { it.endMin == endMin }
        val e = if (exactEnd >= s) {
            exactEnd
        } else {
            val overlappingLast = periods.indexOfLast { it.startMin < endMin }
            if (overlappingLast >= s) overlappingLast else s
        }
        return s.coerceIn(0, periods.lastIndex) to e.coerceIn(s.coerceIn(0, periods.lastIndex), periods.lastIndex)
    }

    private fun minuteToGridY(minute: Int): Int {
        if (periods.isEmpty()) return 0
        for (i in periods.indices) {
            val p = periods[i]
            val top = i * rowHeight
            if (minute <= p.startMin) return top
            if (minute <= p.endMin) {
                val frac = (minute - p.startMin).toFloat() / (p.endMin - p.startMin).coerceAtLeast(1)
                return (top + frac * rowHeight).toInt()
            }
            if (i < periods.lastIndex && minute < periods[i + 1].startMin) {
                return (i + 1) * rowHeight
            }
        }
        return periods.size * rowHeight
    }

    private fun startDragCopy(course: CourseItem, startIdx: Int, endIdx: Int) {
        if (dragState != null || dayColumnViews.isEmpty() || periods.isEmpty()) return
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        parent?.requestDisallowInterceptTouchEvent(true)
        gridScroll.requestDisallowInterceptTouchEvent(true)

        val span = (endIdx - startIdx + 1).coerceIn(1, periods.size)
        val accent = colors.courseAccent(course.color)

        val highlight = View(context).apply {
            background = GradientDrawable().apply {
                setColor((0x38 shl 24) or (accent and 0x00ffffff))
                cornerRadius = context.dp(10).toFloat()
                setStroke(context.dp(2).coerceAtLeast(2), accent, context.dp(5).toFloat(), context.dp(3).toFloat())
            }
        }
        dragOverlay.addView(highlight, LayoutParams(context.dp(60), span * rowHeight))

        val hintView = context.label("拖动到目标格子松手复制", 11.5f, colors.onAccent, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val ghost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(accent)
                cornerRadius = context.dp(14).toFloat()
                setStroke(context.dp(2), Color.WHITE)
            }
            elevation = context.dp(14).toFloat()
            alpha = 0.94f
            scaleX = 1.04f
            scaleY = 1.04f
            setPadding(context.dp(12), context.dp(9), context.dp(12), context.dp(9))
            addView(context.label("复制 · ${course.name}", 14f, colors.onAccent, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(hintView, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(2) })
        }
        dragOverlay.addView(ghost, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        val state = DragState(course, span, course.weekday, startIdx, ghost, hintView, highlight)
        dragState = state
        updateDragPosition(lastTouchX, lastTouchY)
    }

    private fun updateDragPosition(x: Float, y: Float) {
        val st = dragState ?: return
        if (dayColumnViews.isEmpty()) return

        // Edge auto-scroll so user can drag smoothly to periods off-screen.
        val scrollTop = gridScroll.top
        val scrollBottom = gridScroll.bottom
        if (y < scrollTop + context.dp(44)) {
            gridScroll.scrollBy(0, -context.dp(8))
        } else if (y > scrollBottom - context.dp(84)) {
            gridScroll.scrollBy(0, context.dp(8))
        }

        val rootLoc = IntArray(2)
        getLocationInWindow(rootLoc)

        var bestColIdx = 0
        var bestDist = Float.MAX_VALUE
        val colLoc = IntArray(2)
        var targetColLeft = 0
        var targetColWidth = dayColumnViews.first().width.coerceAtLeast(context.dp(40))
        var gridOriginY = scrollTop

        for (i in dayColumnViews.indices) {
            val col = dayColumnViews[i]
            col.getLocationInWindow(colLoc)
            val left = (colLoc[0] - rootLoc[0]).toFloat()
            val center = left + col.width / 2f
            val dist = abs(x - center)
            if (dist < bestDist) {
                bestDist = dist
                bestColIdx = i
                targetColLeft = left.toInt()
                targetColWidth = col.width
                gridOriginY = colLoc[1] - rootLoc[1]
            }
        }

        val maxStartIdx = (periods.size - st.spanPeriods).coerceAtLeast(0)
        val rawPeriod = ((y - gridOriginY) / rowHeight).toInt()
        val targetStartIdx = rawPeriod.coerceIn(0, maxStartIdx)
        val targetEndIdx = (targetStartIdx + st.spanPeriods - 1).coerceAtMost(periods.lastIndex)
        val targetDay = sortedDays[bestColIdx]

        if (targetDay != st.targetDay || targetStartIdx != st.targetStartIdx) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            st.targetDay = targetDay
            st.targetStartIdx = targetStartIdx
        }

        val highlightTop = gridOriginY + targetStartIdx * rowHeight
        val highlightHeight = st.spanPeriods * rowHeight
        st.dropHighlight.layoutParams = (st.dropHighlight.layoutParams as LayoutParams).apply {
            width = targetColWidth
            height = highlightHeight
            leftMargin = targetColLeft
            topMargin = highlightTop
        }
        st.dropHighlight.visibility = if (highlightTop + highlightHeight > scrollTop && highlightTop < scrollBottom) {
            View.VISIBLE
        } else {
            View.INVISIBLE
        }

        val periodLabel = if (targetStartIdx == targetEndIdx) {
            "第${periods[targetStartIdx].index}节"
        } else {
            "第${periods[targetStartIdx].index}–${periods[targetEndIdx].index}节"
        }
        val sameOrigin = targetDay == st.originDay && targetStartIdx == st.originStartIdx
        st.ghostHint.text = if (sameOrigin) {
            "拖动到其他格子松手复制"
        } else {
            "松手复制到 · ${weekdayNames[targetDay - 1]} $periodLabel"
        }

        st.ghostCard.post {
            val w = st.ghostCard.width.takeIf { it > 0 } ?: context.dp(150)
            val h = st.ghostCard.height.takeIf { it > 0 } ?: context.dp(54)
            st.ghostCard.x = (x - w / 2f).coerceIn(context.dp(6).toFloat(), (width - w - context.dp(6)).coerceAtLeast(0).toFloat())
            st.ghostCard.y = (y - h - context.dp(24)).coerceIn(context.dp(4).toFloat(), (height - h - context.dp(4)).coerceAtLeast(0).toFloat())
        }
        if (st.ghostCard.width > 0) {
            val w = st.ghostCard.width
            val h = st.ghostCard.height
            st.ghostCard.x = (x - w / 2f).coerceIn(context.dp(6).toFloat(), (width - w - context.dp(6)).coerceAtLeast(0).toFloat())
            st.ghostCard.y = (y - h - context.dp(24)).coerceIn(context.dp(4).toFloat(), (height - h - context.dp(4)).coerceAtLeast(0).toFloat())
        }
    }

    private fun finishDragCopy(commitCopy: Boolean) {
        val st = dragState ?: return
        dragState = null
        dragOverlay.removeView(st.dropHighlight)
        dragOverlay.removeView(st.ghostCard)
        parent?.requestDisallowInterceptTouchEvent(false)
        gridScroll.requestDisallowInterceptTouchEvent(false)
        if (!commitCopy) return

        val sameOrigin = st.targetDay == st.originDay && st.targetStartIdx == st.originStartIdx
        if (sameOrigin) {
            Toast.makeText(context, "长按后拖动到其他格子即可复制课程", Toast.LENGTH_SHORT).show()
            return
        }
        val endIdx = (st.targetStartIdx + st.spanPeriods - 1).coerceAtMost(periods.lastIndex)
        onDragCopy(st.source, st.targetDay, periods[st.targetStartIdx].startMin, periods[endIdx].endMin)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastTouchX = ev.x
        lastTouchY = ev.y
        if (dragState != null) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    updateDragPosition(ev.x, ev.y)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    updateDragPosition(ev.x, ev.y)
                    finishDragCopy(commitCopy = true)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    finishDragCopy(commitCopy = false)
                    return true
                }
            }
            return true
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
            }
            MotionEvent.ACTION_UP -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (abs(dx) >= context.dp(60) && abs(dx) > abs(dy) * 1.7f) {
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    onSwipeWeek(if (dx < 0) 1 else -1)
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    init {
        setBackgroundColor(Color.TRANSPARENT)

        val mainLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        addView(mainLayout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val spaciousCols = sortedDays.size <= 5
        val dayBlocks = mutableMapOf<Int, List<GridBlock>>()
        for (day in sortedDays) {
            val date = weekMonday.plusDays(day - 1L)
            val isHoliday = ScheduleEngine.isOffDay(date, holidays, skipHolidays) && date.toString() !in workdays
            val raw = mutableListOf<Pair<CourseItem, Boolean>>()
            for (course in allCourses) {
                if (course.weekday != day) continue
                val inThisWeek = !isHoliday && week in ScheduleEngine.parseWeeks(course.weeks)
                if (inThisWeek || showNonCurrentWeek) raw.add(course to inThisWeek)
            }
            raw.sortWith(compareBy<Pair<CourseItem, Boolean>>({ mapPeriodRange(it.first.startMin, it.first.endMin).first }, { !it.second }))

            // Step 1: merge consecutive same-name slots if mergeSameNameCourses is enabled.
            val merged = mutableListOf<GridBlock>()
            for ((course, active) in raw) {
                val (sIdx, eIdx) = mapPeriodRange(course.startMin, course.endMin)
                val prev = merged.lastOrNull()
                if (mergeSameNameCourses && prev != null &&
                    prev.activeThisWeek == active &&
                    prev.primary.name == course.name &&
                    prev.primary.room == course.room &&
                    prev.primary.weeks == course.weeks &&
                    sIdx <= prev.endIdx + 1 && sIdx >= prev.startIdx
                ) {
                    merged[merged.lastIndex] = prev.copy(
                        items = prev.items + course,
                        endIdx = maxOf(prev.endIdx, eIdx),
                    )
                } else {
                    merged.add(GridBlock(listOf(course), active, sIdx, eIdx))
                }
            }

            // Step 2: if an active course overlaps an inactive (non-current-week) course, keep the active course full-width
            // and stack the inactive one underneath into its edit items so active cards NEVER shrink into a half-width corner!
            val finalized = mutableListOf<GridBlock>()
            val activeOnes = merged.filter { it.activeThisWeek }
            val inactiveOnes = merged.filter { !it.activeThisWeek }
            val stackedInactive = mutableSetOf<GridBlock>()
            for (act in activeOnes) {
                val hidden = inactiveOnes.filter { inact ->
                    inact !in stackedInactive && inact.startIdx <= act.endIdx && inact.endIdx >= act.startIdx
                }
                stackedInactive.addAll(hidden)
                finalized.add(if (hidden.isEmpty()) act else act.copy(items = act.items + hidden.flatMap { it.items }))
            }
            for (inact in inactiveOnes) {
                if (inact !in stackedInactive) finalized.add(inact)
            }
            finalized.sortWith(compareBy<GridBlock>({ it.startIdx }, { !it.activeThisWeek }))
            dayBlocks[day] = finalized
        }

        // Exact uniform grid height so every single period row fills 100% of its cell with zero dead break voids.
        val outerPad = context.dp(4)
        val timeWidth = context.dp(38)
        val gridHeight = periods.size * rowHeight + context.dp(2)
        val hairline = context.dp(1).coerceAtLeast(1)

        val header = LinearLayout(context).apply {
            background = context.glassDrawable(colors, 18)
            setPadding(outerPad, context.dp(6), outerPad, context.dp(6))
        }
        val table = LinearLayout(context).apply {
            setPadding(outerPad, context.dp(2), outerPad, context.dp(106))
        }
        mainLayout.addView(header, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = context.dp(4)
            marginEnd = context.dp(4)
            topMargin = context.dp(2)
            bottomMargin = context.dp(3)
        })
        gridScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(table)
        }
        mainLayout.addView(gridScroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
            marginStart = context.dp(4)
            marginEnd = context.dp(4)
        })

        header.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = context.glassRipple(Color.TRANSPARENT, 10)
            setPadding(0, context.dp(4), 0, context.dp(4))
            setOnClickListener { onPeriods() }
            addView(context.label("${weekMonday.monthValue}月", 12.5f, colors.accent, bold = true).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
            })
            addView(context.label("节次", 10f, colors.muted, bold = true).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(0, context.dp(2), 0, 0)
            })
        }, LinearLayout.LayoutParams(timeWidth, LayoutParams.WRAP_CONTENT))

        val times = FrameLayout(context)
        table.addView(times, LinearLayout.LayoutParams(timeWidth, gridHeight))
        for ((index, period) in periods.withIndex()) {
            val top = index * rowHeight
            times.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = context.glassRipple(Color.TRANSPARENT, 8)
                setOnClickListener { onPeriods() }
                addView(context.label("${period.index}", 14f, colors.ink, bold = true).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                })
                addView(context.label(formatMin(period.startMin), 9f, colors.muted).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    fontFeatureSettings = "tnum"
                    setPadding(0, context.dp(2), 0, 0)
                })
                addView(context.label(formatMin(period.endMin), 9f, colors.muted).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    fontFeatureSettings = "tnum"
                })
            }, LayoutParams(LayoutParams.MATCH_PARENT, rowHeight).apply { topMargin = top })
            times.addView(View(context).apply { setBackgroundColor(colors.gridLine) },
                LayoutParams(LayoutParams.MATCH_PARENT, hairline).apply { topMargin = top })
        }

        val nowMin = LocalTime.now().let { it.hour * 60 + it.minute }
        val firstMin = periods.first().startMin
        val lastMin = periods.last().endMin

        for (day in sortedDays) {
            val date = weekMonday.plusDays(day - 1L)
            val isToday = date == today

            header.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(context.dp(1), context.dp(5), context.dp(1), context.dp(5))
                background = if (isToday) context.gradientRipple(colors.accent, colors.accentEnd, 12)
                else context.glassRipple(Color.TRANSPARENT, 12)
                setOnClickListener { onHeader() }
                addView(context.label(weekdayNames[day - 1], if (spaciousCols) 14f else 12.5f,
                    if (isToday) colors.onAccent else colors.ink, bold = true).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                })
                addView(context.label("${date.monthValue}/${date.dayOfMonth}", if (spaciousCols) 11f else 10f,
                    if (isToday) colors.onAccent else colors.muted, bold = isToday).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    fontFeatureSettings = "tnum"
                    setPadding(0, context.dp(2), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(1)
                marginEnd = context.dp(1)
            })

            val column = FrameLayout(context).apply {
                if (isToday) background = context.rounded(if (colors.night) 0x1638bdf8 else 0x120a84ff, 8)
            }
            dayColumnViews.add(column)
            table.addView(column, LinearLayout.LayoutParams(0, gridHeight, 1f).apply {
                marginStart = context.dp(1)
                marginEnd = context.dp(1)
            })

            column.addView(View(context).apply { setBackgroundColor(colors.gridLine) },
                LayoutParams(hairline, LayoutParams.MATCH_PARENT))

            for ((index, period) in periods.withIndex()) {
                val top = index * rowHeight
                column.addView(View(context).apply {
                    background = context.glassRipple(Color.TRANSPARENT, 8)
                    setOnClickListener { onEmptySlot(day, period) }
                }, LayoutParams(LayoutParams.MATCH_PARENT, rowHeight).apply { topMargin = top })
                column.addView(View(context).apply { setBackgroundColor(colors.gridLine) },
                    LayoutParams(LayoutParams.MATCH_PARENT, hairline).apply { topMargin = top })
            }
            column.addView(View(context).apply { setBackgroundColor(colors.gridLine) },
                LayoutParams(LayoutParams.MATCH_PARENT, hairline).apply { topMargin = periods.size * rowHeight })

            val blocks = dayBlocks[day].orEmpty()
            val groups = mutableListOf<MutableList<GridBlock>>()
            var latestEndIdx = -1
            for (block in blocks) {
                if (block.startIdx > latestEndIdx) {
                    groups.add(mutableListOf())
                    latestEndIdx = -1
                }
                groups.last().add(block)
                latestEndIdx = maxOf(latestEndIdx, block.endIdx)
            }

            for (group in groups) {
                val lanes = mutableListOf<MutableList<GridBlock>>()
                group.forEach { block ->
                    val lane = lanes.firstOrNull { it.last().endIdx < block.startIdx }
                        ?: mutableListOf<GridBlock>().also { lanes.add(it) }
                    lane.add(block)
                }
                val groupTop = group.first().startIdx * rowHeight
                val groupBottom = (group.maxOf { it.endIdx } + 1) * rowHeight
                val laneRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                column.addView(laneRow, LayoutParams(LayoutParams.MATCH_PARENT, (groupBottom - groupTop).coerceAtLeast(1)).apply {
                    topMargin = groupTop
                })

                for (lane in lanes) {
                    val track = FrameLayout(context)
                    laneRow.addView(track, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
                    for (block in lane) {
                        val course = block.primary
                        val activeThisWeek = block.activeThisWeek
                        val blockTop = block.startIdx * rowHeight
                        val spanRows = block.endIdx - block.startIdx + 1
                        val cardInset = context.dp(1)
                        val cardHeight = (spanRows * rowHeight - cardInset * 2).coerceAtLeast(context.dp(34))
                        val accentColor = if (activeThisWeek) colors.courseAccent(course.color) else colors.muted
                        val bgFill = if (activeThisWeek) colors.courseGlass(course.color) else colors.courseMutedGlass()
                        val borderColor = if (activeThisWeek) colors.courseBorder(course.color) else colors.border
                        val hasRoom = course.room.isNotBlank()
                        val multiPeriod = spanRows >= 2

                        val cardBg = GradientDrawable().apply {
                            setColor(bgFill)
                            cornerRadius = context.dp(9).toFloat()
                            if (activeThisWeek) {
                                setStroke(hairline, borderColor)
                            } else {
                                setStroke(hairline, this@WeekGridView.colors.border, context.dp(3).toFloat(), context.dp(2).toFloat())
                            }
                        }

                        val blockPhotos = CoursePhotoStore.photosFor(
                            context, semesterId, block.items.map { it.id }, week,
                        )

                        val cardBody = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(View(context).apply {
                                setBackgroundColor(accentColor)
                            }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, context.dp(3)))

                            val textBox = LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.CENTER_HORIZONTAL
                                setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
                                if (!activeThisWeek) {
                                    addView(context.label("非本周", 8.5f, colors.muted, bold = true).apply {
                                        gravity = Gravity.CENTER_HORIZONTAL
                                        includeFontPadding = false
                                    })
                                }
                                val nameMaxLines = when {
                                    !hasRoom -> if (multiPeriod) 5 else 3
                                    multiPeriod -> 4
                                    else -> 2
                                }
                                val nameView = TextView(context).apply {
                                    text = course.name
                                    textSize = if (spaciousCols) 13f else 11.5f
                                    setTextColor(if (activeThisWeek) colors.ink else colors.muted)
                                    setTypeface(typeface, Typeface.BOLD)
                                    gravity = Gravity.CENTER
                                    includeFontPadding = false
                                    setLineSpacing(0f, 1.06f)
                                    maxLines = nameMaxLines
                                    ellipsize = TextUtils.TruncateAt.END
                                }
                                addView(
                                    nameView,
                                    LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f),
                                )
                                if (hasRoom) {
                                    addView(TextView(context).apply {
                                        text = "@${course.room}"
                                        textSize = if (spaciousCols) 11f else 10f
                                        setTextColor(if (activeThisWeek) accentColor else colors.muted)
                                        setTypeface(typeface, Typeface.BOLD)
                                        gravity = Gravity.CENTER_HORIZONTAL
                                        includeFontPadding = false
                                        setLineSpacing(0f, 1.02f)
                                        maxLines = if (multiPeriod) 2 else 1
                                        ellipsize = TextUtils.TruncateAt.END
                                        setPadding(0, context.dp(2), 0, 0)
                                    }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                                }
                            }
                            addView(textBox, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
                        }

                        val card = FrameLayout(context).apply {
                            background = cardBg
                            clipToOutline = true
                            alpha = if (activeThisWeek) 1f else 0.6f
                            isFocusable = true
                            addView(cardBody, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

                            val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
                                override fun onDown(e: MotionEvent): Boolean = true

                                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                                    onCamera(block.items)
                                    return true
                                }

                                override fun onDoubleTap(e: MotionEvent): Boolean {
                                    onEdit(block.items)
                                    return true
                                }

                                override fun onLongPress(e: MotionEvent) {
                                    startDragCopy(course, block.startIdx, block.endIdx)
                                }
                            })
                            @Suppress("ClickableViewAccessibility")
                            setOnTouchListener { v, event ->
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> v.isPressed = true
                                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.isPressed = false
                                }
                                detector.onTouchEvent(event)
                                true
                            }

                            if (blockPhotos.isNotEmpty()) {
                                val thumbSize = if (spaciousCols) 26 else 22
                                val thumb = context.buildPhotoThumbBadge(
                                    photos = blockPhotos,
                                    sizeDp = thumbSize,
                                    radiusDp = 6,
                                    borderColor = if (colors.night) 0xd8ffffff.toInt() else 0xeeffffff.toInt(),
                                    countBg = colors.accent,
                                ) {
                                    onOpenPhotos(block.items)
                                }
                                addView(thumb, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                                    marginEnd = context.dp(3)
                                    bottomMargin = context.dp(3)
                                })
                            }
                        }
                        track.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, cardHeight).apply {
                            topMargin = blockTop - groupTop + cardInset
                            marginStart = cardInset
                            marginEnd = cardInset
                        })
                    }
                }
            }

            if (isToday && nowMin in firstMin..lastMin) {
                val y = minuteToGridY(nowMin)
                val line = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(View(context).apply {
                        background = context.rounded(colors.nowLine, 4)
                    }, LinearLayout.LayoutParams(context.dp(6), context.dp(6)))
                    addView(View(context).apply {
                        setBackgroundColor(colors.nowLine)
                    }, LinearLayout.LayoutParams(0, context.dp(2).coerceAtLeast(2), 1f))
                }
                column.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(6)).apply {
                    topMargin = (y - context.dp(3)).coerceAtLeast(0)
                })
            }
        }

        // Transparent overlay on top for floating drag-to-copy preview & drop-zone highlight.
        dragOverlay = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }
        addView(dragOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }
}
