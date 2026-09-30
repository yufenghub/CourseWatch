package com.fengyu.coursewatch_phone

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import org.json.JSONArray
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

open class CourseWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Intent.ACTION_CONFIGURATION_CHANGED ||
            intent.action == Intent.ACTION_DATE_CHANGED ||
            intent.action == Intent.ACTION_TIME_CHANGED ||
            intent.action == Intent.ACTION_TIMEZONE_CHANGED) updateAll(context)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { update(context, manager, it) }
    }

    companion object {
        private data class CourseEvent(
            val title: String, val room: String, val teacher: String,
            val color: Int, val start: Long, val end: Long,
        )

        private val stripes = intArrayOf(
            0xFF087E78.toInt(), 0xFF7667BD.toInt(), 0xFFC77B42.toInt(),
            0xFF3976B4.toInt(), 0xFFAD5979.toInt(), 0xFF64833F.toInt(),
            0xFF5265B0.toInt(), 0xFFA5588F.toInt(), 0xFF3A917D.toInt(),
            0xFF9A872B.toInt(), 0xFF704BA9.toInt(), 0xFF5E6DAB.toInt(),
        )
        private val weekdays = arrayOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            listOf(CourseWidgetProvider::class.java, CourseWidget22Provider::class.java,
                CourseWidget42Provider::class.java).forEach { provider ->
                manager.getAppWidgetIds(ComponentName(context, provider)).forEach {
                    update(context, manager, it)
                }
            }
        }

        private fun readUpcoming(context: Context): List<CourseEvent> {
            val raw = context.getSharedPreferences("course_widget", Context.MODE_PRIVATE)
                .getString("events", "[]") ?: "[]"
            val now = System.currentTimeMillis()
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).map { array.getJSONObject(it) }
                    .map { item -> CourseEvent(
                        item.optString("title"), item.optString("room"),
                        item.optString("teacher"), item.optInt("color"),
                        item.optLong("startsAt"), item.optLong("endsAt"),
                    ) }
                    .filter { it.end > now }
                    .sortedBy { it.start }
                    .take(2)
            } catch (_: Exception) { emptyList() }
        }

        private fun update(context: Context, manager: AppWidgetManager, id: Int) {
            val provider = manager.getAppWidgetInfo(id)?.provider?.className.orEmpty()
            val compact = provider.endsWith(".CourseWidgetProvider")
            val square = provider.endsWith(".CourseWidget22Provider")
            val views = RemoteViews(context.packageName, R.layout.course_widget)
            val prefs = context.getSharedPreferences("course_widget", Context.MODE_PRIVATE)
            val courses = readUpcoming(context)
            val first = courses.getOrNull(0)
            val second = courses.getOrNull(1)
            val displayDate = first?.let {
                Instant.ofEpochMilli(it.start).atZone(ZoneId.systemDefault()).toLocalDate()
            } ?: LocalDate.now()
            val semester = prefs.getString("semester", "我的课表").orEmpty().ifBlank { "我的课表" }
            val start = runCatching { LocalDate.parse(prefs.getString("semesterStart", "")) }.getOrNull()
            val week = start?.let { ChronoUnit.WEEKS.between(
                it.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),
                displayDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))) + 1 } ?: 0
            views.setTextViewText(R.id.widget_semester, semester)
            views.setTextViewText(R.id.widget_date,
                "${displayDate.monthValue}.${displayDate.dayOfMonth} " +
                (if (compact || square || week < 1) "" else "第${week}周 ") +
                weekdays[displayDate.dayOfWeek.value - 1])
            views.setViewVisibility(R.id.widget_courses, if (first == null) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.widget_empty, if (first == null) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_second,
                if (compact || second == null) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.widget_first_times,
                if (compact || square) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.widget_second_times,
                if (compact || square) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.widget_first_square_time, if (square) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_second_square_time, if (square) View.VISIBLE else View.GONE)
            if (first != null) bindCourse(views, first, displayDate, true)
            if (!compact && second != null) bindCourse(views, second, displayDate, false)
            if (compact && first != null) {
                views.setTextViewText(R.id.widget_first_detail, shortDetail(first))
            }
            if (compact || square) {
                views.setTextViewTextSize(R.id.widget_first_title, TypedValue.COMPLEX_UNIT_SP, 12f)
                views.setTextViewTextSize(R.id.widget_second_title, TypedValue.COMPLEX_UNIT_SP, 12f)
                views.setTextViewTextSize(R.id.widget_first_detail, TypedValue.COMPLEX_UNIT_SP, 9f)
                views.setTextViewTextSize(R.id.widget_second_detail, TypedValue.COMPLEX_UNIT_SP, 9f)
                views.setTextViewTextSize(R.id.widget_date, TypedValue.COMPLEX_UNIT_SP, 9f)
                views.setTextViewTextSize(R.id.widget_semester, TypedValue.COMPLEX_UNIT_SP, 9f)
            } else {
                views.setTextViewTextSize(R.id.widget_first_title, TypedValue.COMPLEX_UNIT_SP, 14f)
                views.setTextViewTextSize(R.id.widget_second_title, TypedValue.COMPLEX_UNIT_SP, 14f)
                views.setTextViewTextSize(R.id.widget_first_detail, TypedValue.COMPLEX_UNIT_SP, 10f)
                views.setTextViewTextSize(R.id.widget_second_detail, TypedValue.COMPLEX_UNIT_SP, 10f)
                views.setTextViewTextSize(R.id.widget_date, TypedValue.COMPLEX_UNIT_SP, 10f)
                views.setTextViewTextSize(R.id.widget_semester, TypedValue.COMPLEX_UNIT_SP, 10f)
            }
            val intent = Intent(context, MainActivity::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            views.setOnClickPendingIntent(R.id.widget_root,
                PendingIntent.getActivity(context, 0, intent, flags))
            manager.updateAppWidget(id, views)
        }

        private fun bindCourse(views: RemoteViews, event: CourseEvent,
                               displayDate: LocalDate, first: Boolean) {
            val zone = ZoneId.systemDefault()
            val start = Instant.ofEpochMilli(event.start).atZone(zone)
            val end = Instant.ofEpochMilli(event.end).atZone(zone)
            val title = if (first) R.id.widget_first_title else R.id.widget_second_title
            val detail = if (first) R.id.widget_first_detail else R.id.widget_second_detail
            val accent = if (first) R.id.widget_first_accent else R.id.widget_second_accent
            val startView = if (first) R.id.widget_first_start else R.id.widget_second_start
            val endView = if (first) R.id.widget_first_end else R.id.widget_second_end
            val squareTime = if (first) R.id.widget_first_square_time else R.id.widget_second_square_time
            val place = event.room.ifBlank { "地点待填" }
            val teacher = event.teacher.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
            val day = if (start.toLocalDate() == displayDate) ""
                else "${weekdays[start.dayOfWeek.value - 1]} · "
            views.setTextViewText(title, event.title)
            views.setTextViewText(detail, "$day$place$teacher")
            views.setTextViewText(startView, formatTime(start.hour, start.minute))
            views.setTextViewText(endView, formatTime(end.hour, end.minute))
            views.setTextViewText(squareTime,
                "${if (day.isEmpty()) "" else day}${formatTime(start.hour, start.minute)}–${formatTime(end.hour, end.minute)}")
            views.setInt(accent, "setBackgroundColor", stripes[Math.floorMod(event.color, stripes.size)])
        }

        private fun shortDetail(event: CourseEvent): String {
            val start = Instant.ofEpochMilli(event.start).atZone(ZoneId.systemDefault())
            val end = Instant.ofEpochMilli(event.end).atZone(ZoneId.systemDefault())
            return "${formatTime(start.hour, start.minute)}–${formatTime(end.hour, end.minute)} · " +
                event.room.ifBlank { "地点待填" }
        }

        private fun formatTime(hour: Int, minute: Int) = "%02d:%02d".format(hour, minute)
    }
}

class CourseWidget22Provider : CourseWidgetProvider()
class CourseWidget42Provider : CourseWidgetProvider()
