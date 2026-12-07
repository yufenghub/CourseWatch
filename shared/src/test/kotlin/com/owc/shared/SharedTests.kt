package com.owc.shared

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class SharedTests {
    private val semester = "2026-09-07"
    private val monday = LocalDate.parse(semester)
    private val course = CourseItem("course-1", "Math", "A, 101", "Li", 1, 480, 540, "1,3,6")
    private val payload = SchedulePayload(semester, listOf(course))

    @Test
    fun codecRoundTrip() {
        val schedule = payload.copy(
            courses = listOf(
                course.copy(color = 0xff843399.toInt()),
                course.copy(id = "defaults", room = "", teacher = "", weeks = "1-20"),
            ),
            holidays = setOf("2026-09-14"),
            workdays = setOf("2026-09-20"),
            config = WatchConfig(15, false, false, true, false),
        )
        assertEquals(schedule, ScheduleCodec.fromJson(ScheduleCodec.toJson(schedule)))
        assertEquals(
            WatchConfig(leadMinutes = 15),
            ScheduleCodec.fromJson("""{"semesterStart":"$semester","courses":[],"cfg":{"leadMinutes":15,"keepScreenMinutes":5,"showCountdown":true}}""").config,
        )
        assertEquals(payload, ScheduleCodec.fromJson(ScheduleCodec.toJson(payload)))
        assertEquals("08:00", formatMin(480))
        assertEquals(1439, parseMin("23:59"))
        assertNull(parseMin("08:60"))
    }

    @Test
    fun weekSpecsAndCalendar() {
        assertEquals((1..16).toSet(), ScheduleEngine.parseWeeks("1-16"))
        assertEquals((1..16 step 2).toSet(), ScheduleEngine.parseWeeks("1-16(单)"))
        assertEquals((2..16 step 2).toSet(), ScheduleEngine.parseWeeks("1-16双"))
        assertEquals(setOf(1, 2, 3, 5, 6, 8, 29, 30), ScheduleEngine.parseWeeks("1-3,5-6,8,29-35,40"))
        assertEquals((1..30 step 2).toSet(), ScheduleEngine.parseWeeks("odd"))
        assertEquals((2..30 step 2).toSet(), ScheduleEngine.parseWeeks("even"))
        assertEquals(0, ScheduleEngine.weekNumber(monday, monday.minusDays(1)))
        assertEquals(1, ScheduleEngine.weekNumber(monday, monday.plusDays(6)))
        assertEquals(2, ScheduleEngine.weekNumber(monday, monday.plusDays(7)))
    }

    @Test
    fun nextClassSwitchesAtBoundaryAndHonorsHolidays() {
        val later = course.copy(id = "later", startMin = 600, endMin = 660)
        val schedule = payload.copy(courses = listOf(later, course), holidays = setOf(semester))
        val switchTime = epoch("2026-09-07T08:10:00Z")
        fun next(time: Long, skipHolidays: Boolean, source: SchedulePayload = schedule) =
            ScheduleEngine.findNextClass(source, time, ZoneOffset.UTC, skipHolidays)

        assertEquals(course, next(switchTime - 1, false)?.course)
        assertEquals(later, next(switchTime, false)?.course)
        assertEquals(monday.plusWeeks(2), next(switchTime, true)?.date)
        assertTrue(ScheduleEngine.isOffDay(monday, schedule.holidays, true))
        assertFalse(ScheduleEngine.isOffDay(monday, schedule.holidays, false))
        assertEquals(later, next(switchTime, true, schedule.copy(workdays = setOf(semester)))?.course)
    }

    @Test
    fun mergesConsecutiveIdenticalClassesIntoSingleClassAndSingleReminder() {
        val part1 = CourseItem("p1", "高数", "教A-302", "王老师", 1, 480, 525, "1-18")
        val part2 = CourseItem("p2", "高数", "教A-302", "王老师", 1, 535, 580, "1-18")
        val diffRoom = CourseItem("p3", "高数", "实验楼101", "王老师", 1, 590, 635, "1-18")
        val afternoon = CourseItem("p4", "高数", "教A-302", "王老师", 1, 840, 885, "1-18")
        val schedule = SchedulePayload(semester, listOf(part2, part1, diffRoom, afternoon))

        val merged = ScheduleEngine.mergeConsecutiveSameCourses(schedule.courses)
        assertEquals(3, merged.size)
        assertEquals(480, merged[0].startMin)
        assertEquals(580, merged[0].endMin)
        assertEquals("p1", merged[0].id)
        assertEquals("p3", merged[1].id)
        assertEquals("p4", merged[2].id)

        // After reminding for part1 (08:00), the next reminder skips part2 (08:55) and goes straight to diffRoom (09:50).
        val at0805 = epoch("2026-09-07T08:05:00Z")
        val nextReminder = ScheduleEngine.findNextReminderTrigger(
            schedule, at0805, ZoneOffset.UTC, leadMinutes = 10, skipHolidays = true,
            lastNotifiedKey = "p1@${epoch("2026-09-07T08:00:00Z")}",
        )
        assertEquals("p3", nextReminder?.course?.id)
    }

    @Test
    fun remindersUseTheLeadWindowAndNotificationKey() {
        val trigger = epoch("2026-09-07T07:50:00Z")
        val start = epoch("2026-09-07T08:00:00Z")
        fun next(time: Long, key: String? = null) =
            ScheduleEngine.findNextReminderTrigger(payload, time, ZoneOffset.UTC, 10, true, key)
        val upcoming = requireNotNull(next(trigger - 1))
        assertEquals(trigger, ScheduleEngine.triggerTimeMs(upcoming, 10))
        assertEquals(upcoming, next(trigger))
        assertEquals(upcoming, next(start - 1))
        assertEquals(3, next(start - 1, "${course.id}@$start")?.week)
        assertEquals(3, next(start)?.week)
        val later = payload.copy(courses = listOf(course.copy(weeks = "7")))
        assertNull(ScheduleEngine.findNextClass(later, trigger, ZoneOffset.UTC, true))
        assertEquals(7, ScheduleEngine.findNextReminderTrigger(later, trigger, ZoneOffset.UTC, 10, true)?.week)
    }

    @Test
    fun activeReminderWindowIncludesTriggerUntilClassStarts() {
        val trigger = epoch("2026-09-07T07:50:00Z")
        val start = epoch("2026-09-07T08:00:00Z")
        fun active(time: Long) = ScheduleEngine.findActiveReminderWindow(payload, time, ZoneOffset.UTC, 10, true)

        assertNull(active(trigger - 1))
        assertEquals(course, active(trigger)?.course)
        assertEquals(course, active(start - 1)?.course)
        assertNull(active(start))
    }

    @Test
    fun activeReminderWindowWithZeroLeadContinuesPastMidnight() {
        val late = course.copy(startMin = 1438, endMin = 1439)
        val schedule = payload.copy(courses = listOf(late))
        val start = epoch("2026-09-07T23:58:00Z")
        val end = epoch("2026-09-08T00:03:00Z")
        fun active(time: Long) = ScheduleEngine.findActiveReminderWindow(schedule, time, ZoneOffset.UTC, 0, true)

        assertNull(active(start - 1))
        assertEquals(late, active(start)?.course)
        assertEquals(late, active(end - 1)?.course)
        assertNull(active(end))
    }

    @Test
    fun parsesOwcObjectAndBareArray() {
        val courses = """[{"id":"course-1","name":"Math","room":"A, 101","teacher":"Li",
            "weekday":1,"start":"8:00","end":540,"weeks":"1,3,6"}]"""
        val result = ScheduleParsers.parse("""{"semester_start":"$semester","courses":$courses}""", "")
        assertEquals(ParseResult(payload, "OWC"), result)
        assertEquals(result, ScheduleParsers.parse(courses, semester))
        assertEquals(result, ScheduleParsers.parse(ScheduleCodec.toJson(payload), ""))
    }

    @Test
    fun parsesWakeUpFiveLineExport() {
        val result = ScheduleParsers.parse(
            """
            {"maxWeek":20}
            [{"node":2,"startTime":"08:50","endTime":"09:35"},{"node":1,"startTime":"08:00","endTime":"08:45"}]
            {"startDate":"$semester"}
            [{"id":1,"courseName":"高数","color":"#112233"}]
            [{"id":1,"day":2,"startNode":1,"step":2,"startWeek":1,"endWeek":16,"type":2,"room":"教室","teacher":"王老师"}]
            """.trimIndent(), "",
        )
        assertEquals("WakeUp", result.format)
        assertEquals(semester, result.payload.semesterStart)
        val imported = result.payload.courses.single()
        assertEquals(CourseItem(imported.id, "高数", "教室", "王老师", 2, 480, 575, "1-16(双)", 0xff112233.toInt()), imported)
    }

    @Test
    fun parsesIcsRecurrenceAndUtc() {
        val result = ScheduleParsers.parse(
            """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            SUMMARY:Math\, lab
            LOCATION:Building A
             Room 1
            DTSTART:20260908T080000
            DTEND:20260908T090000
            RRULE:FREQ=WEEKLY;COUNT=5;INTERVAL=2;UNTIL=20261006T080000
            END:VEVENT
            BEGIN:VEVENT
            SUMMARY:History
            DTSTART:20260910T000000Z
            DTEND:20260910T010000Z
            RRULE:FREQ=WEEKLY;COUNT=2
            END:VEVENT
            END:VCALENDAR
            """.trimIndent(), "", ZoneOffset.ofHours(8),
        )
        assertEquals("ICS", result.format)
        assertEquals(semester, result.payload.semesterStart)
        val (math, history) = result.payload.courses
        assertEquals("Math, lab", math.name)
        assertEquals("Building ARoom 1", math.room)
        assertEquals(2, math.weekday)
        assertEquals("1,3,5", math.weeks)
        assertEquals(480, history.startMin)
        assertEquals("1,2", history.weeks)
    }

    @Test
    fun parsesMarkdownAndRoundTripsExport() {
        val result = ScheduleParsers.parse(
            """
            ---
            semester_start: '$semester'
            reminder_minutes: 15
            ---
            | 开始 | 老师 | 课程 | 结束 | 周次 | 地点 | 星期 |
            | --- | --- | --- | --- | --- | --- | --- |
            | 08:00 | Li | Math \| practice | 09:00 | 1,3,6 | A, 101 | 星期一 |
            """.trimIndent(), "",
        )
        assertEquals(ParseResult(
            payload.copy(courses = listOf(course.copy(name = "Math | practice")), config = WatchConfig(leadMinutes = 15)),
            "Markdown",
        ), result)
        assertEquals(result, ScheduleParsers.parse(ScheduleParsers.exportMarkdown(result.payload), ""))
    }

    @Test
    fun parsesCsvQuotedFields() {
        val result = ScheduleParsers.parse(
            "星期,name,room,teacher,end,start,weeks\r\nMon,\"Math, \"\"Lab\"\"\",\"A, 101\",Li,09:00,8:00,\"1,3,6\"",
            semester,
        )
        assertEquals(ParseResult(payload.copy(courses = listOf(course.copy(name = "Math, \"Lab\""))), "CSV"), result)
    }

    @Test
    fun roundTripsIcsExport() {
        val schedule = payload.copy(courses = listOf(
            course.copy(name = "Math; lab", teacher = "Li\nWang"),
            course.copy(id = "course-2", weekday = 5, weeks = "2,4,6"),
        ))
        assertEquals(ParseResult(schedule, "ICS"), ScheduleParsers.parse(ScheduleParsers.exportIcs(schedule), semester))
    }

    @Test
    fun assemblesRawAndGzipFrames() {
        val json = ScheduleCodec.toJson(payload).toByteArray()
        for (compress in listOf(false, true)) {
            val packets = BleProtocol.encodeFrames(json, compress, maxChunkPayload = 17)
            val assembler = FrameAssembler()
            assertEquals(10, packets.first().size)
            assertEquals(if (compress) 1 else 0, packets.first()[1].toInt())
            assertEquals(packets.drop(1).dropLast(1).sumOf { it.size - 3 }, ByteBuffer.wrap(packets.first()).getInt(2))
            assertEquals(AssemblyEvent.AckRequired, assembler.onPacket(packets.first()))
            packets.drop(1).dropLast(1).forEachIndexed { index, packet ->
                assertTrue(packet.size <= 20)
                assertEquals(index.toShort(), ByteBuffer.wrap(packet).getShort(1))
                assertEquals(AssemblyEvent.Continue, assembler.onPacket(packet))
            }
            assertArrayEquals(json, (assembler.onPacket(packets.last()) as AssemblyEvent.Complete).jsonUtf8)
        }
    }

    @Test
    fun rejectsBadCrcAndOversizedFramesAndAcceptsTestReminder() {
        val packets = BleProtocol.encodeFrames("{}".toByteArray(), compress = false)
        val begin = packets.first().copyOf().apply { this[9] = (this[9].toInt() xor 1).toByte() }
        val assembler = FrameAssembler()
        assertEquals(AssemblyEvent.AckRequired, assembler.onPacket(begin))
        assertEquals(AssemblyEvent.TestReminder, assembler.onPacket(byteArrayOf(0x04)))
        assertEquals(AssemblyEvent.Continue, assembler.onPacket(packets[1]))
        assertEquals(AssemblyEvent.Error("CRC mismatch"), assembler.onPacket(packets.last()))
        val oversized = ByteBuffer.wrap(begin).putInt(2, BleProtocol.MAX_PAYLOAD_SIZE + 1).array()
        assertTrue(assembler.onPacket(oversized) is AssemblyEvent.Error)
        assertEquals(AssemblyEvent.AckRequired, assembler.onPacket(packets.first()))
        assembler.reset()
        assertTrue(assembler.onPacket(packets[1]) is AssemblyEvent.Error)
    }

    private fun epoch(value: String): Long = Instant.parse(value).toEpochMilli()
}
