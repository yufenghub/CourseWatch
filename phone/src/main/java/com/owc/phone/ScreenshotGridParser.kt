package com.owc.phone

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.owc.shared.CourseItem
import com.owc.shared.parseMin
import java.text.Normalizer
import java.util.UUID
import java.util.concurrent.ExecutionException
import kotlin.math.abs
import kotlin.math.roundToInt

data class ScreenshotResult(
    val courses: List<CourseItem>,
    val recognizedBoxes: Int,
    val suggestedPeriods: List<PeriodSlot>? = null,
)

object ScreenshotGridParser {
    private data class OcrLine(val text: String, val box: Rect)
    private data class Header(val day: Int, val box: Rect)
    private data class Grid(val edges: List<Int>, val score: Double)
    private data class AxisRow(val y: Int, val number: Int?, val times: List<Int>)
    private data class CourseBox(
        val weekday: Int, val startRow: Int, val endRow: Int, val rect: Rect, val color: Int,
    )
    private data class Reading(
        val name: String,
        val room: String,
        val teacher: String,
        val weeks: String,
        val span: IntRange?,
    )
    private data class PositionedCourse(val course: CourseItem, val first: Int, val last: Int)

    private val chineseDay = Regex("""(?:星期|周)([一二三四五六日天1-7])""")
    private val englishDays = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
    private val clock = Regex("""(?<!\d)\d{1,2}:\d{2}(?!\d)""")
    private val clockLine = Regex("""\d{1,2}:\d{2}(?:\s*[-,]\s*\d{1,2}:\d{2})?""")
    private val periodNumber = Regex("""(?:第)?(1[0-4]|[1-9])(?:节)?""")
    private val section = Regex("""(?:(?:星期|周)\s*[一二三四五六日天1-7]\s*)?第\s*(\d{1,2}(?:\s*[-,]\s*\d{1,2})*)\s*节""")
    private val roomField = Regex(
        """(?:@|(?:上课地点|教室|地点)\s*:)\s*([^@;|\n]+)|(?:[教数]\s*\d{1,2}\s*-\s*\d{2,4}|[A-Z]\d{0,2}-?\d{3,4})(?!\d)|(?:[\p{IsHan}A-Za-z0-9]{0,12}?(?:教学楼|实验楼|实验室|机房|体育馆|礼堂)[A-Za-z0-9 -]*(?![\p{IsHan}A-Za-z0-9]))""",
        RegexOption.IGNORE_CASE,
    )
    private val teacherField = Regex("""(?:任课教师|教师|老师)(?:\s*:\s*|\s+)([\p{IsHan}·]{2,12}|[A-Za-z][A-Za-z. ]{1,35})""")
    private val teacherLine = Regex("""[\p{IsHan}]{2,4}""")
    private val titleField = Regex("""^(?:课程名称|课程|科目)\s*:\s*""")
    private val ignored = Regex("""(?:午休|午间休息|早上|上午|中午|下午|晚上|时间|节次|课程名称|课程表|第\s*\d+\s*周)""")
    private val weekField = Regex("""(?:第\s*)?(\d{1,3}(?:\s*-\s*\d{1,3})?(?:\s*周?(?:\s*\(?[单双]周?\)?)?\s*,\s*\d{1,3}(?:\s*-\s*\d{1,3})?)*)(?:\s*周\s*(?:\(?([单双])周?\)?)?|\s*\(?([单双])周?\)?)|([单双])周""")
    private val weekPart = Regex("""(\d{1,3})(?:-(\d{1,3}))?(?:周)?(?:\(?([单双])周?\)?)?""")
    private val whitespace = Regex("""\s+""")
    private val numericRangeWord = Regex("""(?<=\d)\s*至\s*(?=\d)""")

    /** Performs synchronous OCR and must be called from a worker thread. */
    fun parseBitmap(
        bitmap: Bitmap,
        periods: List<PeriodSlot>,
        onProgress: ((String) -> Unit)? = null,
    ): ScreenshotResult {
        if (bitmap.isRecycled || bitmap.width < 50 || bitmap.height < 50) {
            return ScreenshotResult(emptyList(), 0)
        }
        if (bitmap.config == Bitmap.Config.HARDWARE) {
            val readable = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: return ScreenshotResult(emptyList(), 0)
            try {
                return parseBitmap(readable, periods, onProgress)
            } finally {
                readable.recycle()
            }
        }

        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        try {
            val text = recognize(recognizer, bitmap)
            val raster = Raster(bitmap)
            val lines = ocrLines(text, raster::toRaster)
            val elements = text?.textBlocks.orEmpty().flatMap { it.lines }.flatMap { line ->
                line.elements.mapNotNull { element ->
                    element.boundingBox?.let { OcrLine(element.text, raster.toRaster(it)) }
                }
            }
            val headers = dominantHeaders(elements, lines)
            val columns = columns(raster, headers) ?: return ScreenshotResult(emptyList(), 0)
            val axis = axisRows(
                lines, elements, columns.first(), headers.maxOfOrNull { it.box.bottom } ?: 0,
                raster.height, periods,
            )
            val numbered = axis.mapNotNull { it.number }.distinct().sorted()
            val detectedCount = numbered.lastOrNull()?.takeIf { last ->
                numbered.size >= 4 && numbered.first() == 1 && numbered.size >= last - 1
            }
            val pairs = axis.mapNotNull { row ->
                val number = row.number ?: return@mapNotNull null
                val (start, end) = row.times.takeIf { it.size == 2 } ?: return@mapNotNull null
                PeriodSlot(number, start, end)
            }.distinctBy { it.index }
            val count = detectedCount ?: periods.size.takeIf { it > 0 } ?: pairs.maxOfOrNull { it.index }
                ?: return ScreenshotResult(emptyList(), 0)
            if (count > 30) return ScreenshotResult(emptyList(), 0)

            val suggested = suggestedPeriods(periods, count, pairs)
            val active = suggested ?: periods
            if (active.isEmpty()) return ScreenshotResult(emptyList(), 0, suggested)
            val projection = raster.horizontal(columns.first(), columns.last())
            val rows = rowEdges(projection, count, axis, headers, columns.last() - columns.first())
                ?: return ScreenshotResult(emptyList(), 0, suggested)
            val boxes = courseBoxes(raster, columns, rows, lines, projection)
            val courses = mutableListOf<PositionedCourse>()
            for ((index, box) in boxes.withIndex()) {
                onProgress?.invoke("正在精细识别 ${index + 1}/${boxes.size}…")
                val overview = parseReadings(lines.filter { inside(box.rect, it.box) }, box)
                val detailed = parseReadings(cropLines(recognizer, bitmap, raster.toOriginal(box.rect)), box)
                val readings = verifyReadings(detailed, overview).ifEmpty {
                    if (box.color == 0) emptyList()
                    else listOf(Reading("识别课程 ${index + 1}", "", "", "", null))
                }
                for (reading in readings) {
                    val span = reading.span ?: (box.startRow..box.endRow)
                    val start = active.getOrNull(span.first)?.startMin ?: continue
                    val end = active.getOrNull(span.last)?.endMin ?: continue
                    if (end <= start) continue
                    courses += PositionedCourse(
                        CourseItem(
                            id = UUID.randomUUID().toString(),
                            name = reading.name,
                            room = reading.room,
                            teacher = reading.teacher,
                            weekday = box.weekday,
                            startMin = start,
                            endMin = end,
                            weeks = reading.weeks.ifEmpty { "1-16" },
                            color = box.color,
                        ),
                        span.first, span.last,
                    )
                }
            }
            return ScreenshotResult(mergeAdjacent(courses), boxes.size, suggested)
        } finally {
            recognizer.close()
        }
    }

    private fun recognize(recognizer: TextRecognizer, bitmap: Bitmap): Text? = try {
        Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)))
    } catch (error: InterruptedException) {
        Thread.currentThread().interrupt()
        throw error
    } catch (_: ExecutionException) {
        null
    }

    private fun ocrLines(text: Text?, transform: (Rect) -> Rect): List<OcrLine> =
        text?.textBlocks.orEmpty().flatMap { block ->
            block.lines.mapNotNull { line ->
                line.boundingBox?.let { OcrLine(line.text, transform(it)) }
            }
        }

    private fun cropLines(recognizer: TextRecognizer, bitmap: Bitmap, rect: Rect): List<OcrLine> {
        rect.inset((rect.width() * 0.03).roundToInt(), (rect.height() * 0.03).roundToInt())
        if (rect.width() < 2 || rect.height() < 2) return emptyList()
        val scale = minOf(3.0, 640.0 / rect.width(), 1024.0 / rect.height())
        val width = (rect.width() * scale).roundToInt().coerceAtLeast(1)
        val height = (rect.height() * scale).roundToInt().coerceAtLeast(1)
        // Render the original crop directly into the bounded OCR bitmap.
        val crop = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            android.graphics.Canvas(crop).drawBitmap(
                bitmap, rect, Rect(0, 0, width, height),
                android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
            )
            return ocrLines(recognize(recognizer, crop)) { it }
        } finally {
            crop.recycle()
        }
    }

    private fun dominantHeaders(elements: List<OcrLine>, lines: List<OcrLine>): List<Header> {
        val elementHeaders = elements.mapNotNull { line ->
            dayNumber(line.text)?.let { Header(it, line.box) }
        }
        val candidates = elementHeaders + lines.mapNotNull { line ->
            val day = dayNumber(line.text) ?: return@mapNotNull null
            if (elementHeaders.any { it.day == day && inside(line.box, it.box) }) null
            else Header(day, line.box)
        }
        return candidates.map { seed ->
            var lastDay = 0
            candidates.filter {
                abs(it.box.centerY() - seed.box.centerY()) <= maxOf(4, seed.box.height() / 2)
            }.sortedBy { it.box.centerX() }.filter {
                (it.day > lastDay).also { accepted -> if (accepted) lastDay = it.day }
            }
        }.maxWithOrNull(compareBy<List<Header>> { it.size }.thenBy { -it.first().box.top }).orEmpty()
    }

    private fun dayNumber(text: String): Int? {
        val value = normalize(text).replace(whitespace, "")
        val day = chineseDay.matchEntire(value)?.groupValues?.get(1)?.first()
        if (day != null) return day.digitToIntOrNull()
            ?: ("一二三四五六日天".indexOf(day) + 1).coerceAtMost(7)
        return (englishDays.indexOf(value.lowercase()) + 1).takeIf { it > 0 }
    }

    private fun columns(raster: Raster, headers: List<Header>): List<Int>? {
        val top = headers.maxOfOrNull { it.box.bottom } ?: 0
        val projection = raster.vertical(top)
        val threshold = maxOf(5, (raster.height - top) / 12)
        if (headers.size >= 3) {
            var best: Grid? = null
            for ((i, first) in headers.withIndex()) for (last in headers.drop(i + 1)) {
                val pitch = (last.box.centerX() - first.box.centerX()).toDouble() / (last.day - first.day)
                val left = first.box.centerX() - (first.day - 0.5) * pitch
                if (pitch < 12 || left < -pitch * 0.22) continue
                val inliers = headers.filter {
                    abs(it.box.centerX() - (left + (it.day - 0.5) * pitch)) <= pitch * 0.22
                }
                if (inliers.size < 3) continue
                for (count in listOf(5, 7)) {
                    val right = left + count * pitch
                    if (count < inliers.maxOf { it.day } || right > raster.width + pitch * 0.22) continue
                    if (count * pitch < raster.width * 0.47) continue
                    val predicted = (0..count).map { (left + it * pitch).roundToInt().coerceIn(0, raster.width) }
                    val snapped = snap(predicted, projection, threshold, maxOf(2, (pitch * 0.15).roundToInt()))
                    val support = snapped.count { it < projection.size && projection[it] >= threshold }
                    // A pair of card edges can look like grid lines in the projection.
                    val edges = if (support * 2 >= snapped.size) snapped else predicted
                    val error = inliers.sumOf {
                        abs(it.box.centerX() - (left + (it.day - 0.5) * pitch)) / pitch
                    }
                    val score = inliers.size * 3.0 - error + support.toDouble() / edges.size -
                        abs(raster.width - right) / (pitch * 3)
                    if (best == null || score > best.score) best = Grid(edges, score)
                }
            }
            if (best != null) return best.edges
        }
        return listOfNotNull(fitGrid(projection, 5, threshold), fitGrid(projection, 7, threshold))
            .maxByOrNull { it.score }?.edges
    }

    private fun axisRows(
        lines: List<OcrLine>,
        elements: List<OcrLine>,
        columnLeft: Int,
        headerBottom: Int,
        height: Int,
        periods: List<PeriodSlot>,
    ): List<AxisRow> {
        data class Mark(val y: Int, val x: Int, val value: Int)
        val numbers = mutableListOf<Mark>()
        val times = mutableListOf<Mark>()
        for (line in lines + elements) {
            val box = line.box
            if (box.centerX() >= columnLeft || box.right > columnLeft + 2 || box.centerY() <= headerBottom) continue
            val value = normalize(line.text).replace(whitespace, "")
            periodNumber.matchEntire(value)?.let { numbers += Mark(box.centerY(), box.centerX(), it.groupValues[1].toInt()) }
            for (match in clock.findAll(value)) {
                parseMin(match.value)?.let { times += Mark(box.centerY(), box.centerX() + match.range.first, it) }
            }
        }

        // Keep the longest increasing sequence in one left-axis text column.
        val numbered = numbers.map { seed ->
            var previous = 0
            numbers.filter { abs(it.x - seed.x) <= maxOf(6, columnLeft / 4) }
                .sortedBy { it.y }.filter { mark ->
                    (mark.value > previous && (previous == 0 || mark.value <= previous + 3)).also {
                        if (it) previous = mark.value
                    }
                }
        }.maxWithOrNull(compareBy<List<Mark>> { it.size }.thenBy { -it.first().value }).orEmpty()

        val distinctTimes = times.sortedWith(compareBy<Mark> { it.y }.thenBy { it.x }).distinctBy { it.value }
        val numberedPitch = median(numbered.zipWithNext().map { (a, b) -> (b.y - a.y) / (b.value - a.value) })
        if (numbered.size >= 4 && numberedPitch > 0) {
            val byNumber = numbered.associateBy { it.value }
            val assigned = distinctTimes.groupBy { time ->
                val near = numbered.minBy { abs(it.y - time.y) }
                (near.value + ((time.y - near.y).toDouble() / numberedPitch).roundToInt()).coerceIn(1, 30)
            }
            return (byNumber.keys + assigned.keys).sorted().mapNotNull { index ->
                val number = byNumber[index]
                val marks = assigned[index].orEmpty()
                    .filter { number == null || abs(it.y - number.y) <= numberedPitch * 0.55 }
                val pair = marks.map { it.value }.sorted().takeIf { it.size == 2 && validDuration(it[0], it[1]) }
                when {
                    number != null -> AxisRow(number.y, index, pair.orEmpty())
                    pair != null -> AxisRow(marks.map { it.y }.average().roundToInt(), index, pair)
                    else -> null
                }
            }
        }

        // Pair chronological times on one line or on two nearby stacked lines.
        val anchors = mutableListOf<AxisRow>()
        var cursor = 0
        while (cursor < distinctTimes.size) {
            val start = distinctTimes[cursor]
            val end = distinctTimes.getOrNull(cursor + 1)
            val following = distinctTimes.getOrNull(cursor + 2)
            val close = end != null && end.y - start.y <= maxOf(5, height / 27)
            val boundary = end != null && (following == null || following.y > end.y ||
                following.value - end.value < end.value - start.value)
            if (end != null && close && boundary && validDuration(start.value, end.value)) {
                anchors += AxisRow((start.y + end.y) / 2, null, listOf(start.value, end.value))
                cursor += 2
            } else {
                anchors += AxisRow(start.y, null, listOf(start.value))
                cursor++
            }
        }
        val paired = anchors.filter { it.times.size == 2 }
        val source = paired.takeIf { it.size >= 4 } ?: anchors
        val pitch = median(source.zipWithNext().map { (a, b) -> b.y - a.y }.filter { it > 0 })
        var index = 0
        return source.mapIndexed { position, row ->
            val byClock = periods.indexOfFirst { abs(it.startMin - row.times.first()) <= 5 } + 1
            val byLabel = numbered.minByOrNull { abs(it.y - row.y) }
                ?.takeIf { abs(it.y - row.y) <= maxOf(4, pitch / 3) }?.value ?: 0
            val next = if (position == 0 || pitch == 0) 1 else
                ((row.y - source[position - 1].y).toDouble() / pitch).roundToInt().coerceIn(1, 3)
            index = when {
                byLabel > index -> byLabel
                byClock > index && byClock <= index + next + 1 -> byClock
                else -> index + next
            }
            row.copy(number = index)
        }
    }

    private fun validDuration(start: Int, end: Int) = end - start in 15..180

    private fun suggestedPeriods(
        existing: List<PeriodSlot>, count: Int, pairs: List<PeriodSlot>,
    ): List<PeriodSlot>? {
        val recognized = pairs.filter { it.index in 1..count }.associateBy { it.index }
        if (recognized.size < 4) return null
        // The preview applies this as a replacement schedule, so every row needs a valid slot.
        val slots = (1..count).map { index ->
            recognized[index] ?: existing.getOrNull(index - 1)?.copy(index = index) ?: return null
        }
        return slots.takeIf { it.zipWithNext().all { (a, b) -> a.endMin <= b.startMin } }
    }

    private fun rowEdges(
        projection: IntArray, count: Int, axis: List<AxisRow>, headers: List<Header>, width: Int,
    ): List<Int>? {
        val headerBottom = headers.maxOfOrNull { it.box.bottom } ?: 0
        val threshold = maxOf(5, width / 9)
        val anchors = axis.mapNotNull { row -> row.number?.minus(1)?.let { it to row.y } }
            .filter { it.first in 0 until count }.distinctBy { it.first }.sortedBy { it.first }
        val bordered = fitGrid(projection, count, threshold, headerBottom)
        if (anchors.size < 4) return bordered?.edges

        val pitch = median(anchors.zipWithNext().map { (a, b) -> (b.second - a.second) / (b.first - a.first) }
            .filter { it > 0 })
        if (pitch < 6) return bordered?.edges
        val gridFits = bordered?.edges?.let { edges ->
            anchors.count { (index, y) -> y in edges[index] until edges[index + 1] } >= anchors.size - 1
        } == true
        if (gridFits) return bordered?.edges

        val centers = (0 until count).map { index ->
            val before = anchors.lastOrNull { it.first <= index }
            val after = anchors.firstOrNull { it.first >= index }
            when {
                before == null -> anchors.first().let { it.second + (index - it.first) * pitch }
                after == null -> before.second + (index - before.first) * pitch
                before.first == after.first -> before.second
                else -> before.second + (after.second - before.second) * (index - before.first) / (after.first - before.first)
            }
        }
        val predicted = listOf(maxOf(headerBottom, centers.first() - pitch / 2)) +
            centers.zipWithNext().map { (a, b) -> (a + b) / 2 } + (centers.last() + pitch / 2)
        val edges = snap(predicted, projection, threshold, maxOf(2, pitch / 5))
        return edges.takeIf { it.zipWithNext().all { (a, b) -> b - a >= 4 } } ?: bordered?.edges
    }

    private fun fitGrid(projection: IntArray, count: Int, threshold: Int, minimum: Int = 0): Grid? {
        val peaks = mutableListOf(minimum.coerceIn(0, projection.lastIndex), projection.size)
        var index = maxOf(1, minimum)
        while (index < projection.size) {
            if (projection[index] < threshold) {
                index++
                continue
            }
            var best = index
            while (index < projection.size && projection[index] >= threshold) {
                if (projection[index] > projection[best]) best = index
                index++
            }
            peaks += best
        }
        val candidates = peaks.distinct().sortedByDescending { projection.getOrElse(it) { 0 } }.take(64)
        var best: Grid? = null
        for (left in candidates) for (right in candidates) {
            val span = right - left
            if (span < projection.size * 0.39 || span < count * 7) continue
            val pitch = span.toDouble() / count
            val predicted = (0..count).map { (left + it * pitch).roundToInt() }
            val edges = snap(predicted, projection, threshold, maxOf(2, (pitch * 0.13).roundToInt()))
            val strengths = edges.map { projection.getOrElse(it) { 0 } }.filter { it >= threshold }
            if (strengths.size * 4 < (count + 1) * 3) continue
            val score = strengths.size.toDouble() / edges.size +
                strengths.sumOf { minOf(it.toDouble() / threshold, 5.0) } / edges.size * 0.06 +
                span.toDouble() / projection.size * 0.22
            if (best == null || score > best.score) best = Grid(edges, score)
        }
        return best
    }

    private fun snap(predicted: List<Int>, projection: IntArray, threshold: Int, radius: Int): List<Int> =
        predicted.map { raw ->
            val edge = raw.coerceIn(0, projection.size)
            if (edge == 0 || edge == projection.size) edge else {
                ((edge - radius).coerceAtLeast(1)..(edge + radius).coerceAtMost(projection.lastIndex))
                    .filter { projection[it] >= threshold }
                    .maxByOrNull { projection[it] - abs(it - edge) * 2 } ?: edge
            }
        }

    private fun courseBoxes(
        raster: Raster, x: List<Int>, y: List<Int>, lines: List<OcrLine>, horizontal: IntArray,
    ): List<CourseBox> {
        val cells = List(x.lastIndex) { day ->
            List(y.lastIndex) { row -> raster.cellColor(x[day], y[row], x[day + 1], y[row + 1]) }
        }
        val palette = cells.flatten() + y.zipWithNext().map { (top, bottom) ->
            raster.pixel((x.first() - 3).coerceAtLeast(0), (top + bottom) / 2)
        }
        val backgrounds = palette.groupingBy(::bucket).eachCount()
        val background = palette.maxBy { (backgrounds[bucket(it)] ?: 0) + if (chroma(it) < 12) 2 else 0 }
        val rowBackgrounds = (0 until y.lastIndex).map { row ->
            val shades = cells.map { it[row] }
            shades.firstOrNull { shade -> shades.count { distance(it, shade) <= 12 } >= x.lastIndex - 1 }
                ?.takeIf { chroma(it) < 18 || distance(it, background) < 26 } ?: background
        }
        val lineThreshold = maxOf(5, (x.last() - x.first()) / 7)
        return buildList {
            for (day in 0 until x.lastIndex) {
                val columnLines = lines.filter {
                    it.box.centerX() in x[day] until x[day + 1] &&
                        it.box.centerY() in y.first() until y.last() && isCourseText(it.text)
                }
                val textRows = columnLines.groupBy { line -> y.indexOfLast { it <= line.box.centerY() } }
                val painted = cells[day].mapIndexed { row, color ->
                    distance(color, rowBackgrounds[row]) >= 13 &&
                        (chroma(color) >= 12 || distance(color, rowBackgrounds[row]) >= 22)
                }

                fun joins(boundary: Int): Boolean {
                    val edge = y[boundary]
                    val cut = raster.horizontalStrength(edge, x[day], x[day + 1])
                    val cellWidth = x[day + 1] - x[day]
                    if (cut >= cellWidth * 0.48) return false
                    if (horizontal.getOrElse(edge) { 0 } >= lineThreshold ||
                        columnLines.any { it.box.top + 2 < edge && it.box.bottom - 2 > edge }
                    ) return true
                    val above = textRows[boundary - 1]?.maxByOrNull { it.box.bottom } ?: return false
                    val below = textRows[boundary]?.minByOrNull { it.box.top } ?: return false
                    val text = normalize(below.text)
                    return below.box.top - above.box.bottom <= maxOf(3, above.box.height()) &&
                        (roomField.matches(text) || weekField.matches(text) || teacherField.matches(text))
                }

                var row = 0
                while (row < y.lastIndex) {
                    val color = cells[day][row]
                    val filled = painted[row]
                    var end = row
                    if (filled) {
                        while (end + 1 < y.lastIndex && painted[end + 1] &&
                            distance(cells[day][end + 1], color) <= 18 &&
                            !raster.hasGutter(y[end + 1], x[day], x[day + 1], color, rowBackgrounds[end])
                        ) end++
                    } else {
                        while (end + 1 < y.lastIndex && !painted[end + 1] && joins(end + 1)) end++
                    }
                    if (filled || (row..end).any { it in textRows }) {
                        add(CourseBox(day + 1, row, end, Rect(x[day], y[row], x[day + 1], y[end + 1]),
                            if (filled) color else 0))
                    }
                    row = end + 1
                }
            }
        }
    }

    private fun isCourseText(raw: String): Boolean {
        val text = normalize(raw)
        return text.any { it.isLetterOrDigit() } && !ignored.matches(text) &&
            dayNumber(text) == null && !clockLine.matches(text) && !periodNumber.matches(text)
    }

    private fun parseReadings(lines: List<OcrLine>, box: CourseBox): List<Reading> = buildList {
        var name = ""
        var room = ""
        var teacher = ""
        var weeks = ""
        var span: IntRange? = null
        var hasScheduleAnchor = false
        fun finish() {
            if (name.isNotEmpty() || room.isNotEmpty() || teacher.isNotEmpty() || weeks.isNotEmpty()) {
                add(Reading(name, room, teacher, weeks, span))
            }
            name = ""
            room = ""
            teacher = ""
            weeks = ""
            span = null
            hasScheduleAnchor = false
        }
        fun read(fragment: String) {
            var value = fragment
            val teacherMatch = teacherField.find(value)
            if (teacherMatch != null) {
                if (teacher.isEmpty()) teacher = teacherMatch.groupValues[1].trim()
                value = value.replaceRange(teacherMatch.range, " ")
            }
            val weekMatch = weekField.find(value)
            if (weekMatch != null) {
                if (weeks.isEmpty()) weeks = parseWeeks(weekMatch)
                value = value.replaceRange(weekMatch.range, " ")
            }
            val roomMatch = roomField.find(value)
            if (roomMatch != null) {
                if (room.isEmpty()) {
                    room = trimField(roomMatch.groupValues[1].ifEmpty { roomMatch.value })
                        .replace(Regex("""^数(?=\s*\d)"""), "教")
                }
                value = value.replaceRange(roomMatch.range, " ")
            }
            value = trimField(value.replace(titleField, ""))
            if (!isCourseText(value)) return
            when {
                name.isEmpty() -> name = value
                teacher.isEmpty() && (room.isNotEmpty() || weeks.isNotEmpty()) && teacherLine.matches(value) ->
                    teacher = value
                room.isEmpty() && teacher.isEmpty() && weeks.isEmpty() && !name.endsWith(value) ->
                    name += if (name.last().code < 128 && value.first().code < 128) " $value" else value
            }
        }
        val sorted = lines.sortedWith(compareBy<OcrLine> { it.box.centerY() }.thenBy { it.box.left })
        for (line in sorted) {
            val value = normalize(line.text)
            var offset = 0
            for (match in section.findAll(value)) {
                read(value.substring(offset, match.range.first))
                val indices = match.groupValues[1].split('-', ',').mapNotNull { it.trim().toIntOrNull()?.minus(1) }
                val range = indices.takeIf { it.isNotEmpty() }?.let { it.min()..it.max() }
                val explicitDay = chineseDay.find(match.value.replace(whitespace, ""))?.let { dayNumber(it.value) }
                val refined = range?.takeIf {
                    it.first >= box.startRow && it.last <= box.endRow && (explicitDay == null || explicitDay == box.weekday)
                }
                if (explicitDay != null) {
                    if (hasScheduleAnchor) finish()
                    hasScheduleAnchor = true
                }
                span = refined ?: span
                offset = match.range.last + 1
            }
            read(value.substring(offset))
        }
        finish()
    }

    private fun parseWeeks(match: MatchResult): String {
        val parity = match.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty()
        val parts = match.groupValues[1].replace(whitespace, "").split(',')
        if (match.groupValues[1].isEmpty()) return if (parity.isEmpty()) "" else parity + "周"
        return parts.mapNotNull { part ->
            val component = weekPart.matchEntire(part) ?: return@mapNotNull null
            val first = component.groupValues[1].toInt().coerceIn(1, 30)
            val last = component.groupValues[2].toIntOrNull()?.coerceIn(1, 30)
            val mode = component.groupValues[3].ifEmpty { parity }
            if (last != null && last < first) return@mapNotNull null
            val range = if (last == null || first == last) "$first" else "$first-$last"
            if (mode.isEmpty()) range else "$range($mode)"
        }.joinToString(",")
    }

    private fun verifyReadings(detailed: List<Reading>, overview: List<Reading>): List<Reading> {
        val main = detailed.ifEmpty { overview }
        val unused = overview.toMutableList()
        return main.mapIndexedNotNull { index, reading ->
            val same = unused.firstOrNull { other ->
                (reading.span == null || other.span == null || reading.span == other.span) &&
                    (reading.name.isNotEmpty() && other.name.isNotEmpty() &&
                        (reading.name.contains(other.name) || other.name.contains(reading.name)) ||
                        reading.span != null && reading.span == other.span)
            } ?: overview.getOrNull(index)?.takeIf {
                main.size == overview.size && it in unused &&
                    (reading.span == null || it.span == null || reading.span == it.span)
            }
            if (same != null) unused.remove(same)
            val verified = if (same == null) reading else Reading(
                cleaner(reading.name, same.name),
                cleaner(reading.room, same.room),
                cleaner(reading.teacher, same.teacher),
                reading.weeks.ifEmpty { same.weeks },
                reading.span ?: same.span,
            )
            verified.takeIf { it.name.isNotEmpty() }
        }.let { verified ->
            // An explicit extra schedule in the full image can survive a missed crop reading.
            verified + unused.filter { other ->
                other.name.isNotEmpty() && other.span != null &&
                    verified.none { it.span == null || it.span == other.span }
            }
        }.distinct()
    }

    private fun cleaner(primary: String, secondary: String): String {
        if (primary.isEmpty()) return secondary
        if (secondary.isEmpty() || primary == secondary) return primary
        val noise = "�□|"
        return if (primary.count { it in noise } > secondary.count { it in noise } ||
            (secondary.startsWith(primary) && primary.length >= 2 && secondary.length - primary.length <= 4)
        ) secondary else primary
    }

    private fun mergeAdjacent(courses: List<PositionedCourse>): List<CourseItem> =
        courses.groupBy {
            with(it.course) { listOf(weekday.toString(), name, room, teacher, weeks) }
        }.values.flatMap { group ->
            buildList<PositionedCourse> {
                for (next in group.sortedBy { it.first }) {
                    val previous = lastOrNull()
                    if (previous != null && next.first <= previous.last + 1) {
                        val end = maxOf(previous.last, next.last)
                        this[lastIndex] = previous.copy(
                            course = previous.course.copy(
                                endMin = maxOf(previous.course.endMin, next.course.endMin),
                                color = previous.course.color.takeIf { it != 0 } ?: next.course.color,
                            ),
                            last = end,
                        )
                    } else add(next)
                }
            }
        }.map { it.course }.sortedWith(compareBy<CourseItem> { it.weekday }.thenBy { it.startMin })

    private fun normalize(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC).trim()
        .replace('數', '数').replace('礎', '础').replace('論', '论').replace('場', '场')
        .replace('處', '处').replace("杜会", "社会").replace('週', '周').replace('節', '节')
        .replace('單', '单').replace('雙', '双').replace('師', '师').replace('樓', '楼')
        .replace('課', '课').replace('–', '-').replace('—', '-').replace('~', '-')
        .replace('～', '-').replace('、', ',')
        .replace(numericRangeWord, "-")

    private fun trimField(text: String) = text.trim { it.isWhitespace() || it in ":;,@|()[]【】" }
    private fun inside(outer: Rect, inner: Rect) = outer.contains(inner.centerX(), inner.centerY())
    private fun median(values: List<Int>) = values.sorted().getOrElse(values.size / 2) { 0 }
    private fun bucket(color: Int) = color and 0x00f0f0f0
    private fun chroma(color: Int): Int {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return maxOf(r, g, b) - minOf(r, g, b)
    }

    private fun distance(a: Int, b: Int) = maxOf(
        abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)),
    )

    private class Raster(bitmap: Bitmap) {
        private val originalWidth = bitmap.width
        private val originalHeight = bitmap.height
        private val scale = minOf(1.0, 640.0 / originalWidth, 1600.0 / originalHeight)
        val width = (originalWidth * scale).roundToInt().coerceAtLeast(1)
        val height = (originalHeight * scale).roundToInt().coerceAtLeast(1)
        private val pixels = IntArray(width * height)
        private val luminance: ByteArray

        init {
            val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
            try {
                scaled.getPixels(pixels, 0, width, 0, 0, width, height)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
            luminance = ByteArray(pixels.size) { i ->
                val color = pixels[i]
                ((77 * Color.red(color) + 150 * Color.green(color) + 29 * Color.blue(color)) shr 8).toByte()
            }
        }

        fun toRaster(rect: Rect) = resize(rect, width.toDouble() / originalWidth, height.toDouble() / originalHeight, width, height)
        fun toOriginal(rect: Rect) = resize(rect, originalWidth.toDouble() / width, originalHeight.toDouble() / height, originalWidth, originalHeight)
        private fun resize(rect: Rect, sx: Double, sy: Double, maxX: Int, maxY: Int) = Rect(
            (rect.left * sx).roundToInt().coerceIn(0, maxX),
            (rect.top * sy).roundToInt().coerceIn(0, maxY),
            (rect.right * sx).roundToInt().coerceIn(0, maxX),
            (rect.bottom * sy).roundToInt().coerceIn(0, maxY),
        )

        fun pixel(x: Int, y: Int) = pixels[y * width + x]

        private fun edge(i: Int, j: Int): Boolean =
            abs((luminance[i].toInt() and 255) - (luminance[j].toInt() and 255)) >= 9

        fun vertical(top: Int) = IntArray(width).also { projection ->
            for (y in top.coerceIn(0, height) until height) {
                val offset = y * width
                for (x in 1 until width) if (edge(offset + x, offset + x - 1)) projection[x]++
            }
        }

        fun horizontal(left: Int, right: Int) = IntArray(height) { horizontalStrength(it, left, right) }

        fun horizontalStrength(y: Int, left: Int, right: Int): Int {
            if (y !in 1 until height) return 0
            var strength = 0
            for (x in left until right) if (edge(y * width + x, (y - 1) * width + x)) strength++
            return strength
        }

        fun cellColor(left: Int, top: Int, right: Int, bottom: Int): Int {
            val samples = IntArray(49)
            var index = 0
            for (dy in 2..8) for (dx in 2..8) {
                samples[index++] = pixel(left + (right - left) * dx / 10, top + (bottom - top) * dy / 10)
            }
            // Quantized mode suppresses glyphs while preserving the actual sampled card color.
            val counts = samples.asIterable().groupingBy(::bucket).eachCount()
            return samples.maxBy { counts.getValue(bucket(it)) }
        }

        fun hasGutter(y: Int, left: Int, right: Int, fill: Int, background: Int): Boolean {
            for (row in maxOf(0, y - 2)..minOf(height - 1, y + 2)) {
                val samples = (2..8).count { index ->
                    val color = pixel(left + (right - left) * index / 10, row)
                    distance(color, background) < distance(color, fill) && distance(color, fill) >= 12
                }
                if (samples >= 5) return true
            }
            return false
        }
    }
}
