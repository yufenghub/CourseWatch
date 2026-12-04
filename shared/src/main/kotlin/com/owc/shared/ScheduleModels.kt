package com.owc.shared

import org.json.JSONArray
import org.json.JSONObject

data class CourseItem(
    val id: String,
    val name: String,
    val room: String = "",
    val teacher: String = "",
    val weekday: Int,
    val startMin: Int,
    val endMin: Int,
    val weeks: String = "1-20",
    val color: Int = 0,
)

fun formatMin(min: Int): String {
    require(min in 0..1439)
    return (min / 60).toString().padStart(2, '0') + ":" + (min % 60).toString().padStart(2, '0')
}

private val clockTime = Regex("""([0-9]{1,2}):([0-9]{2})""")

fun parseMin(text: String): Int? {
    val match = clockTime.matchEntire(text.trim()) ?: return null
    val hour = match.groupValues[1].toInt()
    val minute = match.groupValues[2].toInt()
    return (hour * 60 + minute).takeIf { hour < 24 && minute < 60 }
}

data class WatchConfig(
    val leadMinutes: Int = 10,
    val keepScreenMinutes: Int = 0,
    val vibrate: Boolean = true,
    val showRoom: Boolean = false,
    val showCountdown: Boolean = false,
    val showWeek: Boolean = false,
    val skipHolidays: Boolean = true,
) {
    companion object {
        val LEAD_MINUTE_OPTIONS = intArrayOf(0, 5, 10, 15, 20, 30, 45, 60, 90, 120, 180)
    }
}

data class SchedulePayload(
    val semesterStart: String,
    val courses: List<CourseItem>,
    val holidays: Set<String> = emptySet(),
    val workdays: Set<String> = emptySet(),
    val config: WatchConfig? = null,
)

object ScheduleCodec {
    private val defaults = WatchConfig()

    fun toJson(payload: SchedulePayload): String = JSONObject().apply {
        put("v", 1)
        put("semesterStart", payload.semesterStart)
        put("courses", JSONArray().apply {
            payload.courses.forEach { course ->
                put(JSONObject().apply {
                    put("id", course.id)
                    put("n", course.name)
                    if (course.room.isNotEmpty()) put("r", course.room)
                    if (course.teacher.isNotEmpty()) put("t", course.teacher)
                    put("d", course.weekday)
                    put("s", course.startMin)
                    put("e", course.endMin)
                    if (course.weeks != "1-20") put("w", course.weeks)
                    if (course.color != 0) put("c", course.color)
                })
            }
        })
        if (payload.holidays.isNotEmpty()) put("holidays", JSONArray(payload.holidays))
        if (payload.workdays.isNotEmpty()) put("workdays", JSONArray(payload.workdays))
        payload.config?.let { config ->
            put("cfg", JSONObject().apply {
                if (config.leadMinutes != defaults.leadMinutes) put("leadMinutes", config.leadMinutes)
                if (config.keepScreenMinutes != defaults.keepScreenMinutes) {
                    put("keepScreenMinutes", config.keepScreenMinutes)
                }
                if (config.vibrate != defaults.vibrate) put("vibrate", config.vibrate)
                if (config.showRoom != defaults.showRoom) put("showRoom", config.showRoom)
                if (config.showCountdown != defaults.showCountdown) put("showCountdown", config.showCountdown)
                if (config.showWeek != defaults.showWeek) put("showWeek", config.showWeek)
                if (config.skipHolidays != defaults.skipHolidays) put("skipHolidays", config.skipHolidays)
            })
        }
    }.toString()

    fun fromJson(json: String): SchedulePayload = fromObject(JSONObject(json))

    internal fun fromObject(root: JSONObject, defaultSemesterStart: String? = null): SchedulePayload {
        val courses = root.getJSONArray("courses")
        val config = (root.optJSONObject("cfg") ?: root.optJSONObject("config"))?.let {
            WatchConfig(
                leadMinutes = it.optInt("leadMinutes", defaults.leadMinutes),
                keepScreenMinutes = it.optInt("keepScreenMinutes", defaults.keepScreenMinutes),
                vibrate = it.optBoolean("vibrate", defaults.vibrate),
                showRoom = it.optBoolean("showRoom", defaults.showRoom),
                showCountdown = it.optBoolean("showCountdown", defaults.showCountdown),
                showWeek = it.optBoolean("showWeek", defaults.showWeek),
                skipHolidays = it.optBoolean("skipHolidays", defaults.skipHolidays),
            )
        } ?: root.text("reminder_minutes")?.toIntOrNull()?.let { WatchConfig(leadMinutes = it.coerceIn(0, 180)) }
        return SchedulePayload(
            semesterStart = root.text("semesterStart", "semester_start") ?: requireNotNull(defaultSemesterStart) {
                "Missing semester start"
            },
            courses = List(courses.length()) { index ->
                val course = courses.getJSONObject(index)
                CourseItem(
                    id = course.text("id") ?: "course-${index + 1}",
                    name = requireNotNull(course.text("n", "name", "courseName")) { "Missing course name" },
                    room = course.text("r", "room").orEmpty(),
                    teacher = course.text("t", "teacher").orEmpty(),
                    weekday = requireNotNull(course.text("d", "weekday", "day")?.toIntOrNull()
                        ?.takeIf { it in 1..7 }) { "Invalid weekday" },
                    startMin = course.minutes("s", "startMin", "start", "startTime"),
                    endMin = course.minutes("e", "endMin", "end", "endTime"),
                    weeks = course.text("w", "weeks") ?: "1-20",
                    color = parseCourseColor(course.text("c", "color")),
                )
            },
            holidays = root.dates("holidays"),
            workdays = root.dates("workdays"),
            config = config,
        )
    }

    private fun JSONObject.text(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key -> opt(key)?.takeUnless { it == JSONObject.NULL }?.toString() }

    private fun JSONObject.minutes(vararg keys: String): Int {
        val value = text(*keys).orEmpty()
        return requireNotNull(value.toIntOrNull()?.takeIf { it in 0..1439 } ?: parseMin(value)) {
            "Invalid course time: $value"
        }
    }

    private fun JSONObject.dates(key: String): Set<String> = optJSONArray(key)?.let { dates ->
        (0 until dates.length()).mapTo(linkedSetOf()) { dates.getString(it) }
    }.orEmpty()
}

internal fun parseCourseColor(text: String?): Int {
    val value = text?.trim() ?: return 0
    if (!value.startsWith('#')) return value.toLongOrNull()?.toInt() ?: 0
    val hex = value.drop(1)
    val color = hex.toLongOrNull(16)?.toInt() ?: return 0
    return when (hex.length) {
        6 -> color or 0xff000000.toInt()
        8 -> color
        else -> 0
    }
}
