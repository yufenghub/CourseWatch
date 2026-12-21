package com.owc.phone

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
    private val quickCameraTap: Boolean,
    private val canSwipePrev: Boolean,
    private val canSwipeNext: Boolean,
    holidays: Set<String>,
    workdays: Set<String>,
    skipHolidays: Boolean,
    onPeriods: () -> Unit,
    onCourseTap: (primaryItems: List<CourseItem>, stackedItems: List<CourseItem>) -> Unit,
    onCamera: (primaryItems: List<CourseItem>) -> Unit,
    onOpenPhotos: (primaryItems: List<CourseItem>) -> Unit,
    onEdit: (allItems: List<CourseItem>) -> Unit,
    private val onDragCopy: (source: CourseItem, targetWeekday: Int, startMin: Int, endMin: Int) -> Unit,
    private val onEmptySlot: (weekday: Int, startPeriod: PeriodSlot, endPeriod: PeriodSlot) -> Unit,
    private val onSwipeWeek: (delta: Int) -> Unit,
) : FrameLayout(context) {

    private data class GridBlock(
        val primaryItems: List<CourseItem>,
        val stackedItems: List<CourseItem> = emptyList(),
        val activeThisWeek: Boolean,
        val startIdx: Int,
        val endIdx: Int,
    ) {
        val primary: CourseItem get() = primaryItems.first()
        val allItems: List<CourseItem> get() = if (stackedItems.isEmpty()) primaryItems else primaryItems + stackedItems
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
    private val rowHeight = context.dp(56)
    private val breakHeight = context.dp(14)
    private val rowTops: IntArray
    private val breakRows: Map<Int, String>
    private val totalGridHeight: Int
    private val containsToday: Boolean

    private val dayColumnViews = mutableListOf<FrameLayout>()
    private val mainLayout: LinearLayout
    private val gridScroll: ScrollView
    private val dropClipOverlay: FrameLayout
    private val dragOverlay: FrameLayout

    private var activeAddHighlight: View? = null
    private var activeAddParent: FrameLayout? = null
    private var activeAddKey: Pair<Int, Int>? = null

    private var downX = 0f
    private var downY = 0f
    private var swipeTracking = false
    private var ignoreEdgeSwipe = false
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var dragState: DragState? = null
    private var edgeScrollDir = 0

    private val edgeScrollRunnable: Runnable = object : Runnable {
        override fun run() {
            val dir = edgeScrollDir
            if (dragState == null || dir == 0) return
            gridScroll.scrollBy(0, dir * context.dp(8))
            updateDragPosition(lastTouchX, lastTouchY)
            postDelayed(this, 16L)
        }
    }

    fun currentScrollY(): Int = gridScroll.scrollY

    fun restoreScrollY(y: Int) {
        gridScroll.post { gridScroll.scrollTo(0, y.coerceAtLeast(0)) }
    }

    fun scrollToNowIfNeeded(force: Boolean = false) {
        if (periods.isEmpty()) return
        if (!containsToday && !force) return
        val nowMin = LocalTime.now().let { it.hour * 60 + it.minute }
        val firstMin = periods.first().startMin
        val lastMin = periods.last().endMin
        gridScroll.post {
            val viewH = gridScroll.height
            if (viewH <= 0) return@post
            if (nowMin <= firstMin) {
                if (force) gridScroll.smoothScrollTo(0, 0)
                return@post
            }
            val nowY = minuteToGridY(nowMin.coerceAtMost(lastMin))
            val targetY = (nowY - rowHeight * 2).coerceAtLeast(0)
            if (force || nowY > (viewH * 0.68f).toInt()) {
                gridScroll.scrollTo(0, targetY)
            }
        }
    }

    private fun clearEmptyHighlight() {
        val prev = activeAddHighlight
        val parent = activeAddParent
        if (prev != null && parent != null) parent.removeView(prev)
        activeAddHighlight = null
        activeAddParent = null
        activeAddKey = null
    }

    private fun periodTop(index: Int): Int = rowTops.getOrElse(index) { index * rowHeight }

    private fun periodSpanHeight(startIdx: Int, endIdx: Int): Int =
        (periodTop(endIdx) + rowHeight) - periodTop(startIdx)

    private fun yToPeriodIndex(yInGrid: Float): Int {
        if (periods.isEmpty()) return 0
        for (i in periods.indices) {
            val top = rowTops[i]
            val bottom = top + rowHeight
            if (yInGrid < bottom) return i
        }
        return periods.lastIndex
    }

    private fun mapPeriodRange(startMin: Int, endMin: Int): Pair<Int, Int> {
        if (periods.isEmpty()) return 0 to 0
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
            val top = rowTops[i]
            if (minute <= p.startMin) return top
            if (minute <= p.endMin) {
                val frac = (minute - p.startMin).toFloat() / (p.endMin - p.startMin).coerceAtLeast(1)
                return (top + frac * rowHeight).toInt()
            }
            if (i < periods.lastIndex && minute < periods[i + 1].startMin) {
                val gapStart = p.endMin
                val gapEnd = periods[i + 1].startMin
                val frac = (minute - gapStart).toFloat() / (gapEnd - gapStart).coerceAtLeast(1)
                val bandStart = top + rowHeight
                val bandEnd = rowTops[i + 1]
                return (bandStart + frac * (bandEnd - bandStart)).toInt()
            }
        }
        return totalGridHeight
    }

    /** Adjust multi-period drag start so it doesn't awkwardly straddle a lunch/dinner break band. */
    private fun avoidStraddlingBreak(rawStart: Int, span: Int): Int {
        val maxStart = (periods.size - span).coerceAtLeast(0)
        val clamped = rawStart.coerceIn(0, maxStart)
        if (span <= 1) return clamped
        val end = clamped + span - 1
        val crossedBreak = ((clamped + 1)..end).firstOrNull { it in breakRows } ?: return clamped
        val shiftedUp = (crossedBreak - span).coerceAtLeast(0)
        val shiftedDown = crossedBreak.coerceAtMost(maxStart)
        val upValid = ((shiftedUp + 1)..(shiftedUp + span - 1)).none { it in breakRows }
        val downValid = ((shiftedDown + 1)..(shiftedDown + span - 1)).none { it in breakRows }
        return when {
            upValid && downValid -> if (abs(clamped - shiftedUp) <= abs(clamped - shiftedDown)) shiftedUp else shiftedDown
            upValid -> shiftedUp
            downValid -> shiftedDown
            else -> clamped
        }
    }

    private fun startDragCopy(course: CourseItem, startIdx: Int, endIdx: Int) {
        if (dragState != null || dayColumnViews.isEmpty() || periods.isEmpty()) return
        clearEmptyHighlight()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        parent?.requestDisallowInterceptTouchEvent(true)
        gridScroll.requestDisallowInterceptTouchEvent(true)

        val span = (endIdx - startIdx + 1).coerceIn(1, periods.size)
        val accent = colors.courseAccent(course.color)

        val highlight = View(context).apply {
            background = GradientDrawable().apply {
                setColor((0x2e shl 24) or (accent and 0x00ffffff))
                cornerRadius = context.dp(8).toFloat()
                setStroke(context.dp(2).coerceAtLeast(2), accent, context.dp(5).toFloat(), context.dp(3).toFloat())
            }
        }
        val initW = dayColumnViews.first().width.coerceAtLeast(context.dp(44))
        val initH = periodSpanHeight(startIdx, (startIdx + span - 1).coerceAtMost(periods.lastIndex))
        dropClipOverlay.addView(highlight, LayoutParams(initW, initH))

        val hintView = context.label("拖到目标格松手", 11.5f, colors.onAccent).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val ghost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = context.rounded(accent, 12)
            elevation = context.dp(8).toFloat()
            alpha = 0.95f
            setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
            addView(context.label("复制 · ${course.name}", 13.5f, colors.onAccent, bold = true).apply {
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

        val scrollTop = gridScroll.top
        val scrollBottom = gridScroll.bottom
        val newEdgeDir = when {
            y < scrollTop + context.dp(38) -> -1
            y > scrollBottom - context.dp(56) -> 1
            else -> 0
        }
        if (newEdgeDir != edgeScrollDir) {
            edgeScrollDir = newEdgeDir
            removeCallbacks(edgeScrollRunnable)
            if (edgeScrollDir != 0) postDelayed(edgeScrollRunnable, 16L)
        }

        val rootLoc = IntArray(2)
        getLocationInWindow(rootLoc)
        val clipLoc = IntArray(2)
        dropClipOverlay.getLocationInWindow(clipLoc)

        var bestColIdx = 0
        var bestDist = Float.MAX_VALUE
        val colLoc = IntArray(2)
        var targetColLeftInClip = 0f
        var targetColWidth = dayColumnViews.first().width.coerceAtLeast(context.dp(40))
        var gridOriginYInRoot = scrollTop
        var gridOriginYInClip = 0

        for (i in dayColumnViews.indices) {
            val col = dayColumnViews[i]
            col.getLocationInWindow(colLoc)
            val leftInRoot = (colLoc[0] - rootLoc[0]).toFloat()
            val center = leftInRoot + col.width / 2f
            val dist = abs(x - center)
            if (dist < bestDist) {
                bestDist = dist
                bestColIdx = i
                targetColLeftInClip = (colLoc[0] - clipLoc[0]).toFloat()
                targetColWidth = col.width
                gridOriginYInRoot = colLoc[1] - rootLoc[1]
                gridOriginYInClip = colLoc[1] - clipLoc[1]
            }
        }

        val rawPeriod = yToPeriodIndex(y - gridOriginYInRoot)
        val targetStartIdx = avoidStraddlingBreak(rawPeriod, st.spanPeriods)
        val targetEndIdx = (targetStartIdx + st.spanPeriods - 1).coerceAtMost(periods.lastIndex)
        val targetDay = sortedDays[bestColIdx]

        if (targetDay != st.targetDay || targetStartIdx != st.targetStartIdx) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            st.targetDay = targetDay
            st.targetStartIdx = targetStartIdx
        }

        val highlightTop = gridOriginYInClip + periodTop(targetStartIdx)
        val highlightHeight = periodSpanHeight(targetStartIdx, targetEndIdx)
        val lp = st.dropHighlight.layoutParams
        if (lp.width != targetColWidth || lp.height != highlightHeight) {
            lp.width = targetColWidth
            lp.height = highlightHeight
            st.dropHighlight.layoutParams = lp
        }
        st.dropHighlight.translationX = targetColLeftInClip
        st.dropHighlight.translationY = highlightTop.toFloat()

        val periodLabel = if (targetStartIdx == targetEndIdx) {
            "第${periods[targetStartIdx].index}节"
        } else {
            "第${periods[targetStartIdx].index}–${periods[targetEndIdx].index}节"
        }
        val sameOrigin = targetDay == st.originDay && targetStartIdx == st.originStartIdx
        st.ghostHint.text = if (sameOrigin) {
            "拖到其他格松手"
        } else {
            "复制到 ${weekdayNames[targetDay - 1]} $periodLabel"
        }

        val w = st.ghostCard.width.takeIf { it > 0 } ?: context.dp(144)
        val h = st.ghostCard.height.takeIf { it > 0 } ?: context.dp(50)
        st.ghostCard.translationX = (x - w / 2f).coerceIn(context.dp(6).toFloat(), (width - w - context.dp(6)).coerceAtLeast(0).toFloat())
        st.ghostCard.translationY = (y - h - context.dp(24)).coerceIn(context.dp(4).toFloat(), (height - h - context.dp(4)).coerceAtLeast(0).toFloat())
    }

    private fun finishDragCopy(commitCopy: Boolean) {
        edgeScrollDir = 0
        removeCallbacks(edgeScrollRunnable)
        val st = dragState ?: return
        dragState = null
        dropClipOverlay.removeView(st.dropHighlight)
        dragOverlay.removeView(st.ghostCard)
        parent?.requestDisallowInterceptTouchEvent(false)
        gridScroll.requestDisallowInterceptTouchEvent(false)
        if (!commitCopy) return

        val sameOrigin = st.targetDay == st.originDay && st.targetStartIdx == st.originStartIdx
        if (sameOrigin) {
            Toast.makeText(context, "拖到其他格子即可复制", Toast.LENGTH_SHORT).show()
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
        val edgeGuard = context.dp(20)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                swipeTracking = false
                ignoreEdgeSwipe = ev.x < edgeGuard || ev.x > (width - edgeGuard)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!ignoreEdgeSwipe) {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (!swipeTracking && abs(dx) > context.dp(18) && abs(dx) > abs(dy) * 1.6f) {
                        swipeTracking = true
                        clearEmptyHighlight()
                        val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                    }
                    if (swipeTracking) {
                        val resistance = if ((dx > 0 && !canSwipePrev) || (dx < 0 && !canSwipeNext)) 0.14f else 0.35f
                        mainLayout.translationX = (dx * resistance).coerceIn(-context.dp(56).toFloat(), context.dp(56).toFloat())
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (swipeTracking) {
                    val dx = ev.x - downX
                    swipeTracking = false
                    val delta = if (dx < 0) 1 else -1
                    val allowed = if (delta < 0) canSwipePrev else canSwipeNext
                    if (ev.actionMasked == MotionEvent.ACTION_UP && abs(dx) >= context.dp(52) && allowed) {
                        mainLayout.translationX = 0f
                        onSwipeWeek(delta)
                    } else {
                        mainLayout.animate().translationX(0f).setDuration(150L).start()
                    }
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    init {
        setBackgroundColor(colors.surface)
        containsToday = sortedDays.any { weekMonday.plusDays(it - 1L) == today }

        val breaks = linkedMapOf<Int, String>()
        val tops = IntArray(periods.size)
        var cursorY = 0
        for (i in periods.indices) {
            if (i > 0) {
                val gap = periods[i].startMin - periods[i - 1].endMin
                if (gap >= 60) {
                    breaks[i] = if (periods[i].startMin >= 1080) "晚间" else "午休"
                    cursorY += breakHeight
                }
            }
            tops[i] = cursorY
            cursorY += rowHeight
        }
        rowTops = tops
        breakRows = breaks
        totalGridHeight = cursorY + context.dp(2)

        mainLayout = LinearLayout(context).apply {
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

            // Merge only genuinely consecutive slots (never across lunch/dinner break or > 30 min gap)
            val merged = mutableListOf<GridBlock>()
            for ((course, active) in raw) {
                val (sIdx, eIdx) = mapPeriodRange(course.startMin, course.endMin)
                val prev = merged.lastOrNull()
                val gapOk = prev != null &&
                    sIdx !in breakRows &&
                    (course.startMin - prev.primaryItems.last().endMin) <= ScheduleEngine.MAX_CONSECUTIVE_GAP_MIN
                if (mergeSameNameCourses && prev != null && gapOk &&
                    prev.activeThisWeek == active &&
                    prev.primary.name == course.name &&
                    prev.primary.room == course.room &&
                    prev.primary.teacher == course.teacher &&
                    prev.primary.weeks == course.weeks &&
                    sIdx <= prev.endIdx + 1 && sIdx >= prev.startIdx
                ) {
                    merged[merged.lastIndex] = prev.copy(
                        primaryItems = prev.primaryItems + course,
                        endIdx = maxOf(prev.endIdx, eIdx),
                    )
                } else {
                    merged.add(GridBlock(primaryItems = listOf(course), activeThisWeek = active, startIdx = sIdx, endIdx = eIdx))
                }
            }

            // Keep active courses full-width; keep underlying inactive courses separated in stackedItems!
            val finalized = mutableListOf<GridBlock>()
            val activeOnes = merged.filter { it.activeThisWeek }
            val inactiveOnes = merged.filter { !it.activeThisWeek }
            val stackedInactive = mutableSetOf<GridBlock>()
            for (act in activeOnes) {
                val hidden = inactiveOnes.filter { inact ->
                    inact !in stackedInactive && inact.startIdx <= act.endIdx && inact.endIdx >= act.startIdx
                }
                stackedInactive.addAll(hidden)
                finalized.add(if (hidden.isEmpty()) act else act.copy(stackedItems = hidden.flatMap { it.primaryItems }))
            }
            for (inact in inactiveOnes) {
                if (inact !in stackedInactive) finalized.add(inact)
            }
            finalized.sortWith(compareBy<GridBlock>({ it.startIdx }, { !it.activeThisWeek }))
            dayBlocks[day] = finalized
        }

        val timeWidth = context.dp(36)
        val hairline = 1

        val header = LinearLayout(context).apply {
            setBackgroundColor(colors.surface)
            setPadding(context.dp(2), context.dp(6), context.dp(2), context.dp(6))
        }
        val table = LinearLayout(context).apply {
            setPadding(context.dp(2), 0, context.dp(2), context.dp(12))
        }
        mainLayout.addView(header, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        mainLayout.addView(View(context).apply { setBackgroundColor(colors.border) },
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, hairline))

        gridScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(table)
        }
        dropClipOverlay = FrameLayout(context).apply {
            clipChildren = true
            clipToPadding = true
        }
        val gridBodyContainer = FrameLayout(context).apply {
            addView(gridScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(dropClipOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        mainLayout.addView(gridBodyContainer, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        header.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = context.glassRipple(Color.TRANSPARENT, 8)
            setPadding(0, context.dp(2), 0, context.dp(2))
            setOnClickListener { onPeriods() }
            addView(context.label("${weekMonday.monthValue}月", 12f, colors.muted, bold = true).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
                fontFeatureSettings = "tnum"
            })
        }, LinearLayout.LayoutParams(timeWidth, LayoutParams.MATCH_PARENT))

        val times = FrameLayout(context)
        table.addView(times, LinearLayout.LayoutParams(timeWidth, totalGridHeight))
        for ((index, period) in periods.withIndex()) {
            val top = rowTops[index]
            breakRows[index]?.let { labelText ->
                val bandTop = top - breakHeight
                times.addView(context.label(labelText, 8.5f, colors.muted).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setBackgroundColor(colors.breakBandBg)
                }, LayoutParams(LayoutParams.MATCH_PARENT, breakHeight).apply { topMargin = bandTop })
            }
            times.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = context.glassRipple(Color.TRANSPARENT, 6)
                setOnClickListener {
                    clearEmptyHighlight()
                    onPeriods()
                }
                addView(context.label("${period.index}", 13f, colors.ink, bold = true).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    fontFeatureSettings = "tnum"
                })
                addView(context.label(formatMin(period.startMin), 8.5f, colors.muted).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    fontFeatureSettings = "tnum"
                    setPadding(0, context.dp(2), 0, 0)
                })
                addView(context.label(formatMin(period.endMin), 8.5f, colors.muted).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    fontFeatureSettings = "tnum"
                })
            }, LayoutParams(LayoutParams.MATCH_PARENT, rowHeight).apply { topMargin = top })
            if (index > 0 && index !in breakRows) {
                times.addView(View(context).apply { setBackgroundColor(colors.gridLine) },
                    LayoutParams(LayoutParams.MATCH_PARENT, hairline).apply { topMargin = top })
            }
        }

        val nowMin = LocalTime.now().let { it.hour * 60 + it.minute }
        val firstMin = periods.firstOrNull()?.startMin ?: 0
        val lastMin = periods.lastOrNull()?.endMin ?: 0

        for (day in sortedDays) {
            val date = weekMonday.plusDays(day - 1L)
            val isToday = date == today
            val blocks = dayBlocks[day].orEmpty()

            header.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(context.dp(1), context.dp(2), context.dp(1), context.dp(2))
                addView(context.label(weekdayShortNames[day - 1], if (spaciousCols) 12.5f else 11.5f,
                    if (isToday) colors.accent else colors.muted, bold = isToday).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                })
                val dateStr = if (date.dayOfMonth == 1) "${date.monthValue}/1" else "${date.dayOfMonth}"
                val dateBadge = context.label(
                    dateStr,
                    if (spaciousCols) 12.5f else 11.5f,
                    if (isToday) colors.onAccent else colors.ink,
                    bold = isToday,
                ).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    fontFeatureSettings = "tnum"
                    minWidth = context.dp(22)
                    if (isToday) {
                        background = context.rounded(colors.accent, 11)
                        val hPad = if (dateStr.length > 2) context.dp(5) else context.dp(2)
                        setPadding(hPad, 0, hPad, 0)
                    }
                }
                addView(dateBadge, LinearLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT,
                    context.dp(22),
                ).apply { topMargin = context.dp(3) })
            }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val column = FrameLayout(context).apply {
                if (isToday) setBackgroundColor(colors.todayColumnBg)
            }
            dayColumnViews.add(column)
            table.addView(column, LinearLayout.LayoutParams(0, totalGridHeight, 1f))

            column.addView(View(context).apply { setBackgroundColor(colors.gridLine) },
                LayoutParams(hairline, LayoutParams.MATCH_PARENT))

            for ((index, period) in periods.withIndex()) {
                val top = rowTops[index]
                if (index in breakRows) {
                    column.addView(View(context).apply {
                        setBackgroundColor(colors.breakBandBg)
                    }, LayoutParams(LayoutParams.MATCH_PARENT, breakHeight).apply { topMargin = top - breakHeight })
                } else if (index > 0) {
                    column.addView(View(context).apply { setBackgroundColor(colors.gridLine) },
                        LayoutParams(LayoutParams.MATCH_PARENT, hairline).apply { topMargin = top })
                }

                column.addView(View(context).apply {
                    setOnClickListener {
                        val key = day to index
                        if (activeAddKey == key) {
                            clearEmptyHighlight()
                            val nextIdx = if (index + 1 < periods.size &&
                                (index + 1) !in breakRows &&
                                blocks.none { it.startIdx <= index + 1 && it.endIdx >= index + 1 }
                            ) index + 1 else index
                            onEmptySlot(day, period, periods[nextIdx])
                        } else {
                            clearEmptyHighlight()
                            val spanEnd = if (index + 1 < periods.size &&
                                (index + 1) !in breakRows &&
                                blocks.none { it.startIdx <= index + 1 && it.endIdx >= index + 1 }
                            ) index + 1 else index
                            val previewH = periodSpanHeight(index, spanEnd) - context.dp(4)
                            val preview = TextView(context).apply {
                                text = "+"
                                textSize = 20f
                                setTextColor(colors.accent)
                                gravity = Gravity.CENTER
                                background = GradientDrawable().apply {
                                    setColor(this@WeekGridView.colors.accentSoft)
                                    cornerRadius = context.dp(8).toFloat()
                                    setStroke(context.dp(1).coerceAtLeast(1), this@WeekGridView.colors.accent, context.dp(4).toFloat(), context.dp(3).toFloat())
                                }
                                setOnClickListener {
                                    clearEmptyHighlight()
                                    onEmptySlot(day, period, periods[spanEnd])
                                }
                            }
                            column.addView(preview, LayoutParams(LayoutParams.MATCH_PARENT, previewH).apply {
                                topMargin = top + context.dp(2)
                                marginStart = context.dp(2)
                                marginEnd = context.dp(2)
                            })
                            activeAddHighlight = preview
                            activeAddParent = column
                            activeAddKey = key
                        }
                    }
                }, LayoutParams(LayoutParams.MATCH_PARENT, rowHeight).apply { topMargin = top })
            }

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
                val groupTop = periodTop(group.first().startIdx)
                val groupBottom = periodTop(group.maxOf { it.endIdx }) + rowHeight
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
                        val blockTop = periodTop(block.startIdx)
                        val spanHeight = periodSpanHeight(block.startIdx, block.endIdx)
                        val spanRows = block.endIdx - block.startIdx + 1
                        val cardInset = context.dp(1)
                        val cardHeight = (spanHeight - cardInset * 2).coerceAtLeast(context.dp(32))
                        val bgFill = if (activeThisWeek) colors.courseTileBg(course.color) else colors.courseMutedBg()
                        val titleColor = if (activeThisWeek) colors.courseTileText(course.color) else colors.muted
                        val subColor = if (activeThisWeek) colors.courseTileSub(course.color) else colors.muted
                        val hasRoom = course.room.isNotBlank()
                        val multiPeriod = spanRows >= 2

                        val cardShape = GradientDrawable().apply {
                            setColor(bgFill)
                            cornerRadius = context.dp(8).toFloat()
                            if (!activeThisWeek) {
                                setStroke(hairline, this@WeekGridView.colors.border, context.dp(3).toFloat(), context.dp(2).toFloat())
                            }
                        }
                        val tileRipple = RippleDrawable(
                            ColorStateList.valueOf(if (colors.night) 0x26ffffff else 0x18000000),
                            cardShape,
                            context.rounded(Color.WHITE, 8),
                        )

                        // Query photos ONLY for primaryItems (never polluted by stacked non-current-week courses!)
                        val blockPhotos = CoursePhotoStore.photosFor(
                            context, semesterId, block.primaryItems.map { it.id }, week,
                        )
                        val hasPhotos = blockPhotos.isNotEmpty()
                        val showThumbBelow = hasPhotos && multiPeriod && spaciousCols

                        val textBox = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                            val bottomClearance = if (showThumbBelow) context.dp(26) else context.dp(4)
                            setPadding(context.dp(4), context.dp(5), context.dp(4), bottomClearance)
                            if (!activeThisWeek) {
                                addView(context.label("非本周", 8.5f, colors.muted, bold = true).apply {
                                    gravity = Gravity.CENTER_HORIZONTAL
                                    includeFontPadding = false
                                    setPadding(0, 0, 0, context.dp(2))
                                })
                            }
                            val nameMaxLines = when {
                                !hasRoom -> if (multiPeriod) 5 else 3
                                multiPeriod -> 4
                                else -> 2
                            }
                            addView(TextView(context).apply {
                                text = course.name
                                textSize = if (spaciousCols) 12.5f else 11f
                                setTextColor(titleColor)
                                setTypeface(typeface, Typeface.BOLD)
                                gravity = Gravity.CENTER_HORIZONTAL
                                includeFontPadding = false
                                setLineSpacing(0f, 1.08f)
                                maxLines = nameMaxLines
                                ellipsize = TextUtils.TruncateAt.END
                            }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                            if (hasRoom) {
                                addView(TextView(context).apply {
                                    text = "@${course.room}"
                                    textSize = if (spaciousCols) 10.5f else 9.5f
                                    setTextColor(subColor)
                                    gravity = Gravity.CENTER_HORIZONTAL
                                    includeFontPadding = false
                                    setLineSpacing(0f, 1.04f)
                                    maxLines = if (multiPeriod) 2 else 1
                                    ellipsize = TextUtils.TruncateAt.END
                                    setPadding(0, context.dp(3), 0, 0)
                                }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                            }
                        }

                        val card = FrameLayout(context).apply {
                            background = tileRipple
                            clipToOutline = true
                            alpha = if (activeThisWeek) 1f else 0.62f
                            isFocusable = true
                            addView(textBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

                            if (quickCameraTap) {
                                val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
                                    override fun onDown(e: MotionEvent): Boolean = true
                                    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                                        clearEmptyHighlight()
                                        if (activeThisWeek) onCamera(block.primaryItems)
                                        else onCourseTap(block.primaryItems, block.stackedItems)
                                        return true
                                    }
                                    override fun onDoubleTap(e: MotionEvent): Boolean {
                                        clearEmptyHighlight()
                                        onEdit(block.allItems)
                                        return true
                                    }
                                    override fun onLongPress(e: MotionEvent) {
                                        startDragCopy(course, block.startIdx, block.endIdx)
                                    }
                                })
                                @Suppress("ClickableViewAccessibility")
                                setOnTouchListener { v, event ->
                                    when (event.actionMasked) {
                                        MotionEvent.ACTION_DOWN -> {
                                            v.drawableHotspotChanged(event.x, event.y)
                                            v.isPressed = true
                                        }
                                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.isPressed = false
                                    }
                                    detector.onTouchEvent(event)
                                    true
                                }
                            } else {
                                setOnClickListener {
                                    clearEmptyHighlight()
                                    onCourseTap(block.primaryItems, block.stackedItems)
                                }
                                setOnLongClickListener {
                                    startDragCopy(course, block.startIdx, block.endIdx)
                                    true
                                }
                            }

                            if (hasPhotos) {
                                if (showThumbBelow) {
                                    val thumb = context.buildPhotoThumbBadge(
                                        photos = blockPhotos,
                                        sizeDp = 22,
                                        radiusDp = 5,
                                        borderColor = if (colors.night) 0xccffffff.toInt() else 0xeeffffff.toInt(),
                                        countBg = colors.accent,
                                    ) {
                                        clearEmptyHighlight()
                                        onOpenPhotos(block.primaryItems)
                                    }
                                    addView(thumb, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                                        marginEnd = context.dp(3)
                                        bottomMargin = context.dp(3)
                                    })
                                } else {
                                    val dotText = if (blockPhotos.size > 9) "9+" else "${blockPhotos.size}"
                                    val pill = TextView(context).apply {
                                        text = dotText
                                        textSize = 8.5f
                                        setTextColor(Color.WHITE)
                                        setTypeface(typeface, Typeface.BOLD)
                                        gravity = Gravity.CENTER
                                        includeFontPadding = false
                                        background = context.rounded(colors.courseAccent(course.color), 7)
                                        setPadding(context.dp(4), context.dp(1), context.dp(4), context.dp(1))
                                        setOnClickListener {
                                            clearEmptyHighlight()
                                            onOpenPhotos(block.primaryItems)
                                        }
                                    }
                                    addView(pill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                                        topMargin = context.dp(2)
                                        marginEnd = context.dp(2)
                                    })
                                }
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

            if (isToday && periods.isNotEmpty() && nowMin in firstMin..lastMin) {
                val y = minuteToGridY(nowMin)
                val line = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(View(context).apply {
                        background = context.rounded(colors.nowLine, 3)
                    }, LinearLayout.LayoutParams(context.dp(5), context.dp(5)))
                    addView(View(context).apply {
                        setBackgroundColor(colors.nowLine)
                    }, LinearLayout.LayoutParams(0, context.dp(2).coerceAtLeast(2), 1f))
                }
                column.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(6)).apply {
                    topMargin = (y - context.dp(3)).coerceAtLeast(0)
                })
            }
        }

        dragOverlay = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }
        addView(dragOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }
}
