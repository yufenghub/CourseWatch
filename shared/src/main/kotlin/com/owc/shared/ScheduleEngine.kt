package com.owc.shared

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit.DAYS

data class UpcomingClass(
    val course: CourseItem,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val date: LocalDate,
    val week: Int,
)

object ScheduleEngine {
    private val weekPart = Regex(
        """(?:(\d+)(?:-(\d+))?[周週]?)?(?:\(?([单双單雙]|odd|even)[周週]?\)?)?""",
        RegexOption.IGNORE_CASE,
    )
    private val weekSeparators = Regex("[,，、]")
    private val weekWhitespace = Regex("\\s+")

    fun parseWeeks(spec: String): Set<Int> = buildSet {
        val normalized = spec.replace(weekWhitespace, "")
            .replace('（', '(').replace('）', ')').replace('–', '-').replace('－', '-')
        for (part in normalized.split(weekSeparators)) {
            val (first, last, parity) = weekPart.matchEntire(part)?.destructured ?: continue
            if (first.isEmpty() && parity.isEmpty()) continue
            val start = first.ifEmpty { "1" }.toLongOrNull() ?: continue
            val end = last.ifEmpty { first.ifEmpty { "30" } }.toLongOrNull() ?: continue
            val remainder = when (parity.lowercase()) {
                "单", "單", "odd" -> 1
                "双", "雙", "even" -> 0
                else -> null
            }
            for (week in start.coerceAtLeast(1)..end.coerceAtMost(30)) {
                if (remainder == null || week.toInt() % 2 == remainder) add(week.toInt())
            }
        }
    }

    fun weekNumber(semesterStart: LocalDate, date: LocalDate): Int =
        (Math.floorDiv(DAYS.between(semesterStart, date), 7L) + 1)
            .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

    fun isOffDay(date: LocalDate, holidays: Set<String>, skipHolidays: Boolean): Boolean =
        skipHolidays && date.toString() in holidays

    fun findNextClass(
        payload: SchedulePayload,
        nowMs: Long,
        zone: ZoneId,
        skipHolidays: Boolean,
        switchAfterStartMin: Int = 10,
    ): UpcomingClass? = findOccurrence(payload, nowMs, zone, skipHolidays, horizonDays = 35) {
        it.startEpochMs + switchAfterStartMin * 60_000L > nowMs
    }

    fun findNextReminderTrigger(
        payload: SchedulePayload,
        nowMs: Long,
        zone: ZoneId,
        leadMinutes: Int,
        skipHolidays: Boolean,
        lastNotifiedKey: String? = null,
    ): UpcomingClass? = findOccurrence(payload, nowMs, zone, skipHolidays) {
        lastNotifiedKey != "${it.course.id}@${it.startEpochMs}" &&
            (triggerTimeMs(it, leadMinutes) > nowMs || nowMs < it.startEpochMs)
    }

    const val ZERO_LEAD_WINDOW_MINUTES = 5

    fun triggerTimeMs(upcoming: UpcomingClass, leadMinutes: Int): Long =
        upcoming.startEpochMs - leadMinutes * 60_000L

    fun reminderWindowEndMs(upcoming: UpcomingClass, leadMinutes: Int): Long =
        if (leadMinutes > 0) upcoming.startEpochMs
        else upcoming.startEpochMs + ZERO_LEAD_WINDOW_MINUTES * 60_000L

    fun findActiveReminderWindow(
        payload: SchedulePayload,
        nowMs: Long,
        zone: ZoneId,
        leadMinutes: Int,
        skipHolidays: Boolean,
    ): UpcomingClass? = findOccurrence(
        payload, nowMs, zone, skipHolidays, horizonDays = 2,
        lookBackMinutes = if (leadMinutes > 0) 0L else ZERO_LEAD_WINDOW_MINUTES.toLong(),
    ) {
        nowMs >= triggerTimeMs(it, leadMinutes) && nowMs < reminderWindowEndMs(it, leadMinutes)
    }

    private fun findOccurrence(
        payload: SchedulePayload,
        nowMs: Long,
        zone: ZoneId,
        skipHolidays: Boolean,
        horizonDays: Long? = null,
        lookBackMinutes: Long = 0,
        eligible: (UpcomingClass) -> Boolean,
    ): UpcomingClass? {
        val semesterStart = LocalDate.parse(payload.semesterStart)
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val firstDay = maxOf(now.minusMinutes(lookBackMinutes).toLocalDate(), semesterStart)
        val semesterEnd = semesterStart.plusWeeks(30).minusDays(1)
        val lastDay = horizonDays?.let { minOf(now.toLocalDate().plusDays(it), semesterEnd) } ?: semesterEnd
        val byDay = payload.courses.groupBy({ it.weekday }, { it to parseWeeks(it.weeks) })
        for (offset in 0L..DAYS.between(firstDay, lastDay)) {
            val date = firstDay.plusDays(offset)
            if (isOffDay(date, payload.holidays, skipHolidays) && date.toString() !in payload.workdays) continue
            val week = weekNumber(semesterStart, date)
            val next = byDay[date.dayOfWeek.value].orEmpty().asSequence()
                .filter { (_, weeks) -> week in weeks }
                .map { (course, _) ->
                    UpcomingClass(
                        course,
                        date.atMin(course.startMin, zone),
                        date.atMin(course.endMin, zone),
                        date,
                        week,
                    )
                }
                .filter(eligible)
                .minByOrNull { it.startEpochMs }
            if (next != null) return next
        }
        return null
    }

    private fun LocalDate.atMin(min: Int, zone: ZoneId): Long =
        atTime(min / 60, min % 60).atZone(zone).toInstant().toEpochMilli()
}
