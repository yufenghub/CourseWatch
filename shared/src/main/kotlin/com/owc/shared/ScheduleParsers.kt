package com.owc.shared

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class ParseResult(val payload: SchedulePayload, val format: String)

object ScheduleParsers {
    private val icsDateTime = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss")
    private val icsDate = DateTimeFormatter.BASIC_ISO_DATE
    private val foldedLine = Regex("\n[ \t]")
    private val icsEscape = Regex("""\\([nN\\,;])""")
    private val markdownEscape = Regex("""\\[\\|n]|\|""")
    private val markdownDivider = Regex(""":?-{3,}:?""")

    fun parse(content: String, defaultSemesterStart: String, zone: ZoneId = ZoneId.systemDefault()): ParseResult {
        val source = content.trim().removePrefix("\uFEFF").trimStart()
        require(source.isNotBlank()) { "Empty schedule" }
        val lines = source.lines()
        return when {
            lines.size == 5 && lines.map { it.trimStart().firstOrNull() } == listOf('{', '[', '{', '[', '[') ->
                ParseResult(parseWakeUp(lines, defaultSemesterStart), "WakeUp")
            source.startsWith('{') -> ParseResult(
                ScheduleCodec.fromObject(JSONObject(source), defaultSemesterStart), "OWC",
            )
            source.startsWith('[') -> ParseResult(
                ScheduleCodec.fromObject(JSONObject().put("courses", JSONArray(source)), defaultSemesterStart), "OWC",
            )
            source.startsWith("BEGIN:VCALENDAR", ignoreCase = true) ||
                source.startsWith("BEGIN:VEVENT", ignoreCase = true) ->
                ParseResult(parseIcs(source, defaultSemesterStart, zone), "ICS")
            lines.first().trim() == "---" || lines.any(::isMarkdownDivider) ->
                ParseResult(parseMarkdown(lines, defaultSemesterStart), "Markdown")
            else -> ParseResult(SchedulePayload(defaultSemesterStart, tableCourses(csvRows(source))), "CSV")
        }
    }

    fun exportMarkdown(payload: SchedulePayload): String = buildString {
        appendLine("---")
        appendLine("semester_start: ${payload.semesterStart}")
        payload.config?.let { appendLine("reminder_minutes: ${it.leadMinutes}") }
        appendLine("---")
        appendLine()
        appendLine("| 课程 | 地点 | 老师 | 星期 | 开始 | 结束 | 周次 |")
        appendLine("| --- | --- | --- | --- | --- | --- | --- |")
        for (course in payload.courses) {
            appendLine(listOf(
                course.name, course.room, course.teacher, course.weekday.toString(),
                formatMin(course.startMin), formatMin(course.endMin), course.weeks,
            ).joinToString(" | ", "| ", " |", transform = ::escapeMarkdown))
        }
    }

    fun exportIcs(payload: SchedulePayload): String {
        val semesterStart = LocalDate.parse(payload.semesterStart)
        val stamp = icsDateTime.withZone(ZoneOffset.UTC).format(Instant.now()) + "Z"
        return buildList {
            add("BEGIN:VCALENDAR")
            add("VERSION:2.0")
            add("PRODID:-//OWC//Course Schedule//EN")
            for ((index, course) in payload.courses.withIndex()) {
                val weeks = ScheduleEngine.parseWeeks(course.weeks).sorted()
                if (weeks.isEmpty()) continue
                val date = semesterStart.plusWeeks(weeks.first() - 1L).plusDays(course.weekday - 1L)
                add("BEGIN:VEVENT")
                add("UID:${escapeIcs(course.id.ifEmpty { "course-${index + 1}@owc" })}")
                add("DTSTAMP:$stamp")
                add("SUMMARY:${escapeIcs(course.name)}")
                if (course.room.isNotEmpty()) add("LOCATION:${escapeIcs(course.room)}")
                if (course.teacher.isNotEmpty()) add("DESCRIPTION:${escapeIcs(course.teacher)}")
                add("DTSTART:${icsDateTime.format(date.atMin(course.startMin))}")
                add("DTEND:${icsDateTime.format(date.atMin(course.endMin))}")
                if (weeks.size > 1) {
                    val intervals = weeks.zipWithNext { first, next -> next - first }
                    val interval = intervals.first()
                    if (intervals.all { it == interval }) {
                        add("RRULE:FREQ=WEEKLY;COUNT=${weeks.size};INTERVAL=$interval")
                    } else {
                        add(weeks.drop(1).joinToString(",", "RDATE:") { week ->
                            icsDateTime.format(date.plusWeeks((week - weeks.first()).toLong()).atMin(course.startMin))
                        })
                    }
                }
                add("END:VEVENT")
            }
            add("END:VCALENDAR")
        }.joinToString("\r\n", postfix = "\r\n")
    }

    private fun parseWakeUp(lines: List<String>, defaultSemesterStart: String): SchedulePayload {
        val slots = JSONArray(lines[1]).objects().associateBy { it.getInt("node") }
        val definitions = JSONArray(lines[3]).objects().associateBy { it.get("id").toString() }
        val courses = JSONArray(lines[4]).objects().mapIndexed { index, instance ->
            val id = instance.get("id").toString()
            val definition = definitions.getValue(id)
            val start = instance.getInt("startNode")
            val end = start + instance.getInt("step") - 1
            val weeks = "${instance.getInt("startWeek")}-${instance.getInt("endWeek")}"
            CourseItem(
                id = "$id-${index + 1}",
                name = definition.getString("courseName"),
                room = instance.optString("room", ""),
                teacher = instance.optString("teacher", ""),
                weekday = weekday(instance.getInt("day").toString()),
                startMin = minutes(slots.getValue(start).getString("startTime")),
                endMin = minutes(slots.getValue(end).getString("endTime")),
                weeks = weeks + when (instance.optInt("type", 0)) {
                    1 -> "(单)"
                    2 -> "(双)"
                    else -> ""
                },
                color = parseCourseColor(definition.optString("color")),
            )
        }
        return SchedulePayload(JSONObject(lines[2]).optString("startDate", defaultSemesterStart), courses)
    }

    private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

    private fun parseIcs(source: String, defaultSemesterStart: String, zone: ZoneId): SchedulePayload {
        val events = buildList {
            var event: MutableList<String>? = null
            for (line in source.replace("\r\n", "\n").replace(foldedLine, "").lineSequence()) {
                when (line.uppercase()) {
                    "BEGIN:VEVENT" -> event = mutableListOf()
                    "END:VEVENT" -> {
                        event?.let { add(it) }
                        event = null
                    }
                    else -> event?.add(line)
                }
            }
        }
        val timed = events.mapNotNull { event ->
            val start = event.field("DTSTART") ?: return@mapNotNull null
            val end = event.field("DTEND") ?: return@mapNotNull null
            if ('T' !in start.value() || 'T' !in end.value()) return@mapNotNull null
            Triple(event, parseIcsTime(start.value(), zone), parseIcsTime(end.value(), zone))
        }
        val semesterStart = if (defaultSemesterStart.isNotBlank()) LocalDate.parse(defaultSemesterStart)
        else timed.minOfOrNull { it.second.toLocalDate() }?.let { it.minusDays(it.dayOfWeek.value - 1L) }
            ?: throw IllegalArgumentException("Missing semester start")

        val merged = linkedMapOf<List<Any>, Pair<String, MutableSet<Int>>>()
        for ((index, entry) in timed.withIndex()) {
            val (event, start, end) = entry
            val weeks = icsWeeks(event, start, semesterStart, zone)
            if (weeks.isEmpty()) continue
            val name = unescapeIcs(event.field("SUMMARY")?.value().orEmpty())
            val room = unescapeIcs(event.field("LOCATION")?.value().orEmpty())
            val teacher = unescapeIcs(event.field("DESCRIPTION")?.value().orEmpty())
            val key = listOf(name, room, teacher, start.dayOfWeek.value, start.hour * 60 + start.minute, end.hour * 60 + end.minute)
            val id = event.field("UID")?.value()?.let(::unescapeIcs) ?: "course-${index + 1}"
            merged.getOrPut(key) { id to sortedSetOf() }.second.addAll(weeks)
        }
        val courses = merged.entries.map { (key, value) ->
            CourseItem(
                id = value.first,
                name = key[0] as String,
                room = key[1] as String,
                teacher = key[2] as String,
                weekday = key[3] as Int,
                startMin = key[4] as Int,
                endMin = key[5] as Int,
                weeks = value.second.joinToString(","),
            )
        }
        return SchedulePayload(semesterStart.toString(), courses)
    }

    private fun icsWeeks(event: List<String>, start: LocalDateTime, semester: LocalDate, targetZone: ZoneId): Set<Int> {
        val startWeek = ScheduleEngine.weekNumber(semester, start.toLocalDate())
        val rule = event.field("RRULE")?.value().orEmpty().split(';').associate {
            it.substringBefore('=').uppercase() to it.substringAfter('=', "")
        }
        val until = rule["UNTIL"]?.let { value ->
            if (value.length == 8) LocalDate.parse(value, icsDate).atTime(LocalTime.MAX) else parseIcsTime(value, targetZone)
        }
        val interval = (rule["INTERVAL"]?.toIntOrNull() ?: 1).coerceAtLeast(1)
        val count = rule["COUNT"]?.toIntOrNull() ?: Int.MAX_VALUE
        val weekly = rule["FREQ"].equals("WEEKLY", ignoreCase = true)
        val weeks = (1..30).filterTo(sortedSetOf()) { week ->
            val offset = week.toLong() - startWeek
            offset == 0L || (weekly && offset > 0 && offset % interval == 0L && offset / interval < count &&
                (until == null || start.plusWeeks(offset) <= until))
        }
        event.filter { it.property() == "RDATE" }.forEach { field ->
            for (value in field.value().split(',')) {
                val date = parseIcsTime(value, targetZone)
                val week = ScheduleEngine.weekNumber(semester, date.toLocalDate())
                if (week in 1..30 && date.dayOfWeek == start.dayOfWeek && date.toLocalTime() == start.toLocalTime()) {
                    weeks.add(week)
                }
            }
        }
        return weeks
    }

    private fun List<String>.field(name: String): String? = firstOrNull { it.property() == name }
    private fun String.property(): String = substringBefore(':').substringBefore(';').uppercase()
    private fun String.value(): String = substringAfter(':', "")
    private fun parseIcsTime(value: String, zone: ZoneId): LocalDateTime {
        val raw = LocalDateTime.parse(value.removeSuffix("Z"), icsDateTime)
        return if (value.endsWith("Z")) raw.atZone(ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDateTime() else raw
    }
    private fun LocalDate.atMin(min: Int): LocalDateTime = atTime(min / 60, min % 60)

    private fun escapeIcs(value: String): String =
        value.replace("\\", "\\\\").replace("\r\n", "\n").replace("\r", "\n").replace("\n", "\\n")
            .replace(",", "\\,").replace(";", "\\;")

    private fun unescapeIcs(value: String): String = icsEscape.replace(value) {
        if (it.value[1].equals('n', ignoreCase = true)) "\n" else it.value.substring(1)
    }

    private fun parseMarkdown(lines: List<String>, defaultSemesterStart: String): SchedulePayload {
        val frontEnd = if (lines.first().trim() == "---") {
            lines.indices.drop(1).firstOrNull { lines[it].trim() == "---" }
                ?: throw IllegalArgumentException("Unclosed Markdown frontmatter")
        } else {
            0
        }
        val metadata = lines.subList(if (frontEnd > 0) 1 else 0, frontEnd).associate { line ->
            line.substringBefore(':').trim() to line.substringAfter(':', "").trim().trim('"', '\'')
        }
        val divider = (frontEnd + 1 until lines.size).firstOrNull { isMarkdownDivider(lines[it]) }
            ?: throw IllegalArgumentException("Missing Markdown table")
        val rows = listOf(markdownCells(lines[divider - 1])) +
            lines.drop(divider + 1).takeWhile { '|' in it }.map(::markdownCells)
        return SchedulePayload(
            semesterStart = metadata["semester_start"] ?: defaultSemesterStart,
            courses = tableCourses(rows),
            config = metadata["reminder_minutes"]?.toIntOrNull()?.let { WatchConfig(leadMinutes = it) },
        )
    }

    private fun isMarkdownDivider(line: String): Boolean =
        '|' in line && markdownCells(line).all(markdownDivider::matches)

    private fun markdownCells(line: String): List<String> {
        val row = line.trim().removePrefix("|")
        val cells = mutableListOf<String>()
        val cell = StringBuilder()
        var offset = 0
        var trailingPipe = false
        for (match in markdownEscape.findAll(row)) {
            cell.append(row, offset, match.range.first)
            offset = match.range.last + 1
            trailingPipe = match.value == "|" && offset == row.length
            if (match.value == "|") {
                cells.add(cell.toString().trim())
                cell.clear()
            } else {
                cell.append(if (match.value == "\\n") '\n' else match.value[1])
            }
        }
        if (!trailingPipe) cells.add(cell.append(row, offset, row.length).toString().trim())
        return cells
    }

    private fun escapeMarkdown(value: String): String =
        value.replace("\\", "\\\\").replace("|", "\\|").replace("\r\n", "\n").replace("\r", "\n").replace("\n", "\\n")

    private fun csvRows(source: String): List<List<String>> = buildList {
        val row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var index = 0
        while (index < source.length) {
            val ch = source[index++]
            when {
                quoted && ch == '"' -> if (source.getOrNull(index) == '"') {
                    cell.append('"')
                    index++
                } else {
                    quoted = false
                }
                quoted -> cell.append(ch)
                ch == '"' && cell.isEmpty() -> quoted = true
                ch == ',' || ch == '\r' || ch == '\n' -> {
                    row.add(cell.toString())
                    cell.clear()
                    if (ch != ',') {
                        add(row.toList())
                        row.clear()
                        if (ch == '\r' && source.getOrNull(index) == '\n') index++
                    }
                }
                else -> cell.append(ch)
            }
        }
        require(!quoted) { "Unclosed CSV field" }
        if (row.isNotEmpty() || cell.isNotEmpty()) add(row + cell.toString())
    }

    private fun tableCourses(rows: List<List<String>>): List<CourseItem> {
        val headers = rows.first().map { it.trim().lowercase().replace("_", "").replace(" ", "") }
        fun column(vararg labels: String): Int = headers.indexOfFirst { it in labels }
        val name = column("课程", "课程名称", "name", "course", "coursename")
        val day = column("星期", "周几", "weekday", "day")
        val start = column("开始", "开始时间", "start", "starttime")
        val end = column("结束", "结束时间", "end", "endtime")
        require(listOf(name, day, start, end).all { it >= 0 }) { "Missing schedule columns" }
        val room = column("地点", "教室", "room", "location")
        val teacher = column("老师", "教师", "teacher")
        val weeks = column("周次", "周数", "weeks")
        return rows.drop(1).filter { row -> row.any(String::isNotBlank) }.mapIndexed { index, row ->
            fun cell(column: Int): String = row.getOrNull(column).orEmpty().trim()
            CourseItem(
                id = "course-${index + 1}",
                name = cell(name),
                room = cell(room),
                teacher = cell(teacher),
                weekday = weekday(cell(day)),
                startMin = minutes(cell(start)),
                endMin = minutes(cell(end)),
                weeks = cell(weeks).ifBlank { "1-20" },
            )
        }
    }

    private fun weekday(value: String): Int {
        val day = value.trim().lowercase().removePrefix("星期").removePrefix("礼拜").removePrefix("周").removePrefix("週")
        return when (day) {
            "1", "一", "mon", "monday" -> 1
            "2", "二", "tue", "tues", "tuesday" -> 2
            "3", "三", "wed", "wednesday" -> 3
            "4", "四", "thu", "thur", "thurs", "thursday" -> 4
            "5", "五", "fri", "friday" -> 5
            "6", "六", "sat", "saturday" -> 6
            "7", "日", "天", "sun", "sunday" -> 7
            else -> throw IllegalArgumentException("Invalid weekday: $value")
        }
    }

    private fun minutes(value: String): Int = requireNotNull(parseMin(value)) { "Invalid course time: $value" }
}
