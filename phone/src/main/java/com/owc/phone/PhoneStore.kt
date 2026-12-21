package com.owc.phone

import android.content.Context
import android.util.AtomicFile
import com.owc.shared.CourseItem
import com.owc.shared.ScheduleCodec
import com.owc.shared.ScheduleEngine
import com.owc.shared.SchedulePayload
import com.owc.shared.UpcomingClass
import com.owc.shared.WatchConfig
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.UUID

data class PeriodSlot(val index: Int, val startMin: Int, val endMin: Int)

data class Semester(
    val id: String,
    val name: String,
    val startDate: String,
    val courses: List<CourseItem>,
    val periods: List<PeriodSlot>,
    val visibleDays: Set<Int>,
    val totalWeeks: Int = 18,
)

data class PhoneState(
    val semesters: List<Semester>,
    val activeId: String,
    val watchConfig: WatchConfig,
    val phoneNotifyEnabled: Boolean,
    val phoneLeadMinutes: Int,
    val holidays: Set<String>,
    val workdays: Set<String>,
    val showNonCurrentWeek: Boolean = true,
    val themeMode: String = "system",
    val mergeSameNameCourses: Boolean = true,
    val lastWatchAddress: String = "",
    val lastWatchName: String = "",
    val quickCameraTap: Boolean = false,
) {
    val active: Semester get() = semesters.first { it.id == activeId }
}

object PhoneStore {
    val defaultPeriods = listOf(
        480 to 525, 535 to 580, 600 to 645, 655 to 700,
        720 to 765, 775 to 820, 840 to 885, 895 to 940,
        960 to 1005, 1015 to 1060, 1170 to 1215, 1230 to 1275,
    ).mapIndexed { index, (start, end) -> PeriodSlot(index + 1, start, end) }

    private val defaultHolidays = listOf(
        Triple(1, 1, 3), Triple(2, 15, 23), Triple(4, 4, 6), Triple(5, 1, 5),
        Triple(6, 19, 21), Triple(9, 25, 27), Triple(10, 1, 7),
    ).flatMap { (month, start, end) ->
        (start..end).map { LocalDate.of(2026, month, it).toString() }
    }.toSet()

    fun mondayOf(date: LocalDate): LocalDate = date.minusDays(date.dayOfWeek.value - 1L)

    /** Infer the likely academic semester Week-1 Monday from the system date. */
    fun inferSemesterStart(today: LocalDate = LocalDate.now()): LocalDate {
        val springRef = mondayOf(LocalDate.of(today.year, 3, 1))
        val springStart = if (springRef.isBefore(LocalDate.of(today.year, 2, 23))) springRef.plusWeeks(1) else springRef
        val fallStart = mondayOf(LocalDate.of(today.year, 9, 1))
        val prevFallStart = mondayOf(LocalDate.of(today.year - 1, 9, 1))
        val candidate = when {
            today.isBefore(springStart) -> prevFallStart
            today.isBefore(fallStart) -> springStart
            else -> fallStart
        }
        val wk = ScheduleEngine.weekNumber(candidate, today)
        return if (wk in 1..22) candidate else mondayOf(today)
    }

    /** Compute Week-1 Monday when today is known to be in [currentWeek]. */
    fun startDateForCurrentWeek(currentWeek: Int, today: LocalDate = LocalDate.now()): LocalDate =
        mondayOf(today).minusWeeks((currentWeek.coerceIn(1, 30) - 1).toLong())

    fun newSemester(name: String): Semester {
        val inferred = inferSemesterStart(LocalDate.now())
        return Semester(UUID.randomUUID().toString(), name, inferred.toString(), emptyList(), defaultPeriods, (1..7).toSet(), 18)
    }

    /** Resize daily periods to [targetCount] (4..16), keeping existing times and auto-generating new ones. */
    fun resizePeriods(current: List<PeriodSlot>, targetCount: Int): List<PeriodSlot> {
        val count = targetCount.coerceIn(4, 16)
        val out = current.take(count).mapIndexed { i, slot -> slot.copy(index = i + 1) }.toMutableList()
        while (out.size < count) {
            val prev = out.lastOrNull()
            val duration = prev?.let { (it.endMin - it.startMin).coerceIn(25, 90) } ?: 45
            val start = if (prev == null) 480 else (prev.endMin + 10).coerceAtMost(1439 - 20)
            val end = (start + duration).coerceAtMost(1439).coerceAtLeast(start + 15)
            out.add(PeriodSlot(out.size + 1, start, end))
        }
        return out
    }

    private fun file(context: Context) = AtomicFile(File(context.filesDir, "phone_state.json"))

    @Synchronized
    fun load(context: Context): PhoneState {
        val state = try {
            decode(JSONObject(file(context).readFully().toString(Charsets.UTF_8)))
        } catch (error: java.io.FileNotFoundException) {
            if (File(context.filesDir, "phone_state.json").exists()) throw error
            null
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: DateTimeParseException) {
            null
        }
        if (state != null) {
            PhoneTheme.mode = state.themeMode
            return state
        }
        val semester = newSemester("默认学期")
        return PhoneState(listOf(semester), semester.id, WatchConfig(), false, 10, defaultHolidays, emptySet())
            .also { save(context, it) }
    }

    private fun decode(root: JSONObject): PhoneState {
        val rows = root.getJSONArray("semesters")
        val semesters = List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val schedule = ScheduleCodec.fromJson(row.getJSONObject("schedule").toString())
            LocalDate.parse(schedule.semesterStart)
            val periods = row.optJSONArray("periods")?.let { slots ->
                List(slots.length()) { j ->
                    val slot = slots.getJSONArray(j)
                    PeriodSlot(slot.getInt(0), slot.getInt(1), slot.getInt(2))
                }
            } ?: defaultPeriods
            val days = row.optJSONArray("visibleDays")?.let { values ->
                (0 until values.length()).map { values.getInt(it) }.toSet()
            } ?: (1..7).toSet()
            val totalWeeks = row.optInt("totalWeeks", 18).coerceIn(1, 30)
            require(periods.isNotEmpty() && periods.all { it.startMin in 0..1439 && it.endMin in 0..1439 })
            require(days.all { it in 1..7 })
            val coloredCourses = assignDistinctCourseColors(schedule.courses)
            Semester(row.getString("id"), row.getString("name"), schedule.semesterStart, coloredCourses, periods, days, totalWeeks)
        }
        val activeId = root.getString("activeId")
        require(semesters.any { it.id == activeId })
        val configPayload = ScheduleCodec.fromJson(root.getJSONObject("preferences").toString())
        val themeMode = root.optString("themeMode", "system").takeIf { it in setOf("system", "light", "dark") } ?: "system"
        return PhoneState(
            semesters, activeId, configPayload.config ?: WatchConfig(),
            root.optBoolean("phoneNotifyEnabled"), root.optInt("phoneLeadMinutes", 10),
            configPayload.holidays, configPayload.workdays,
            root.optBoolean("showNonCurrentWeek", true),
            themeMode,
            root.optBoolean("mergeSameNameCourses", true),
            root.optString("lastWatchAddress", ""),
            root.optString("lastWatchName", ""),
            root.optBoolean("quickCameraTap", false),
        )
    }

    @Synchronized
    fun save(context: Context, state: PhoneState) {
        PhoneTheme.mode = state.themeMode
        val root = JSONObject().apply {
            put("activeId", state.activeId)
            put("phoneNotifyEnabled", state.phoneNotifyEnabled)
            put("phoneLeadMinutes", state.phoneLeadMinutes)
            put("showNonCurrentWeek", state.showNonCurrentWeek)
            put("themeMode", state.themeMode)
            put("mergeSameNameCourses", state.mergeSameNameCourses)
            if (state.lastWatchAddress.isNotBlank()) put("lastWatchAddress", state.lastWatchAddress)
            if (state.lastWatchName.isNotBlank()) put("lastWatchName", state.lastWatchName)
            put("quickCameraTap", state.quickCameraTap)
            val settings = toWatchPayload(state).copy(courses = emptyList())
            put("preferences", JSONObject(ScheduleCodec.toJson(settings)))
            put("semesters", JSONArray(state.semesters.map { semester ->
                JSONObject().apply {
                    put("id", semester.id)
                    put("name", semester.name)
                    val schedule = SchedulePayload(semester.startDate, semester.courses)
                    put("schedule", JSONObject(ScheduleCodec.toJson(schedule)))
                    put("periods", JSONArray(semester.periods.map { JSONArray(listOf(it.index, it.startMin, it.endMin)) }))
                    put("visibleDays", JSONArray(semester.visibleDays))
                    put("totalWeeks", semester.totalWeeks)
                }
            }))
        }
        val target = file(context)
        val stream = target.startWrite()
        try {
            stream.write(root.toString().toByteArray(Charsets.UTF_8))
            target.finishWrite(stream)
        } catch (error: Exception) {
            target.failWrite(stream)
            throw error
        }
    }

    fun toWatchPayload(state: PhoneState) = SchedulePayload(
        state.active.startDate, state.active.courses, state.holidays, state.workdays, state.watchConfig,
    )

    fun fetchOnlineHolidays(year: Int): Pair<Set<String>, Set<String>> {
        require(year in 1900..9999)
        val connection = URL("https://raw.githubusercontent.com/NateScarlet/holiday-cn/master/$year.json")
            .openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("获取节假日失败，请稍后重试")
            }
            val content = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val days = JSONObject(content).getJSONArray("days")
            require(days.length() > 0) { "暂无该年节假日数据" }
            val holidays = linkedSetOf<String>()
            val workdays = linkedSetOf<String>()
            for (i in 0 until days.length()) {
                val day = days.getJSONObject(i)
                val date = LocalDate.parse(day.getString("date"))
                require(date.year == year) { "节假日数据异常" }
                (if (day.getBoolean("isOffDay")) holidays else workdays).add(date.toString())
            }
            return holidays to workdays
        } finally {
            connection.disconnect()
        }
    }
}

internal fun SchedulePayload.classesFrom(
    from: LocalDate,
    zone: ZoneId,
    through: LocalDate = LocalDate.parse(semesterStart).plusWeeks(30).minusDays(1),
): Sequence<UpcomingClass> = sequence {
    val start = LocalDate.parse(semesterStart)
    if (courses.isEmpty()) return@sequence
    val byDay = courses.groupBy { it.weekday }.mapValues { (_, items) ->
        items.sortedBy { it.startMin }.map { it to ScheduleEngine.parseWeeks(it.weeks) }
    }
    var date = maxOf(start, from)
    val end = minOf(through, start.plusWeeks(30).minusDays(1))
    while (date <= end) {
        val week = ScheduleEngine.weekNumber(start, date)
        if (!ScheduleEngine.isOffDay(date, holidays, config?.skipHolidays == true) || date.toString() in workdays) {
            val dayCourses = byDay[date.dayOfWeek.value].orEmpty()
                .filter { (_, weeks) -> week in weeks }
                .map { (course, _) -> course }
            for (course in ScheduleEngine.mergeConsecutiveSameCourses(dayCourses)) {
                fun time(minute: Int) = date.atTime(minute / 60, minute % 60).atZone(zone).toInstant().toEpochMilli()
                yield(UpcomingClass(course, time(course.startMin), time(course.endMin), date, week))
            }
        }
        date = date.plusDays(1)
    }
}
