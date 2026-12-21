package com.owc.phone

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.owc.shared.ScheduleEngine
import com.owc.shared.UpcomingClass
import com.owc.shared.formatMin
import java.time.LocalDate
import java.time.ZoneId

abstract class BaseScheduleWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            Intent.ACTION_CONFIGURATION_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            -> updateAllWidgets(context)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = updateAllWidgets(context)
    override fun onDeleted(context: Context, ids: IntArray) = updateAllWidgets(context)
}

class Widget2x1 : BaseScheduleWidget()
class Widget2x2 : BaseScheduleWidget()
class Widget4x2 : BaseScheduleWidget()

fun updateAllWidgets(context: Context) {
    val manager = AppWidgetManager.getInstance(context) ?: return
    val providers = listOf(Widget2x1::class.java, Widget2x2::class.java, Widget4x2::class.java)
        .map { it to (runCatching { manager.getAppWidgetIds(ComponentName(context, it)) }.getOrNull() ?: IntArray(0)) }
        .filter { (_, ids) -> ids.isNotEmpty() }
    if (providers.isEmpty()) {
        PhoneAlarm.refreshWidgetsAt(context, null)
        return
    }
    val state = PhoneStore.load(context)
    val semester = state.active
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val now = System.currentTimeMillis()
    val payload = PhoneStore.toWatchPayload(state)
    val upcoming = payload.classesFrom(today, zone, LocalDate.parse(semester.startDate).plusWeeks(semester.totalWeeks.toLong()).minusDays(1))
        .filter { it.endEpochMs > now }
        .take(2)
        .toList()
    val first = upcoming.getOrNull(0)
    val second = upcoming.getOrNull(1)
    val displayDate = first?.date ?: today
    val week = runCatching {
        ScheduleEngine.weekNumber(LocalDate.parse(semester.startDate), displayDate)
    }.getOrDefault(0)
    val colors = PhoneColors(context)
    val launch = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun bindCourse(views: RemoteViews, item: UpcomingClass, isFirst: Boolean) {
        val course = item.course
        val titleId = if (isFirst) R.id.widget_first_title else R.id.widget_second_title
        val noteId = if (isFirst) R.id.widget_first_note else R.id.widget_second_note
        val detailId = if (isFirst) R.id.widget_first_detail else R.id.widget_second_detail
        val accentId = if (isFirst) R.id.widget_first_accent else R.id.widget_second_accent
        val startId = if (isFirst) R.id.widget_first_start else R.id.widget_second_start
        val endId = if (isFirst) R.id.widget_first_end else R.id.widget_second_end
        val squareTimeId = if (isFirst) R.id.widget_first_square_time else R.id.widget_second_square_time
        val dayPrefix = if (item.date == displayDate) "" else "${weekdayNames[item.date.dayOfWeek.value - 1]} · "
        val meta = listOf(course.room, course.teacher).filter(String::isNotBlank).joinToString(" · ")
        val startText = formatMin(course.startMin)
        val endText = formatMin(course.endMin)
        val hasPhotos = CoursePhotoStore.hasPhotosForOccurrence(
            context, semester.id, course, item.week, semester.courses, state.mergeSameNameCourses,
        )
        views.setTextViewText(titleId, course.name)
        views.setViewVisibility(noteId, if (hasPhotos) View.VISIBLE else View.GONE)
        views.setTextViewText(detailId, "$dayPrefix$meta".trimEnd(' ', '·'))
        views.setTextViewText(startId, startText)
        views.setTextViewText(endId, endText)
        views.setTextViewText(squareTimeId, "$dayPrefix$startText–$endText")
        views.setInt(accentId, "setBackgroundColor", colors.courseAccent(course.color))
    }

    for ((provider, ids) in providers) {
        val compact = provider == Widget2x1::class.java
        val square = provider == Widget2x2::class.java
        val views = RemoteViews(context.packageName, R.layout.widget_schedule).apply {
            setTextViewText(R.id.widget_semester, semester.name.ifBlank { "课表" })
            setTextViewText(
                R.id.widget_date,
                "${displayDate.monthValue}.${displayDate.dayOfMonth} " +
                    (if (compact || square || week < 1) "" else "第${week}周 ") +
                    weekdayNames[displayDate.dayOfWeek.value - 1],
            )
            setViewVisibility(R.id.widget_courses, if (first == null) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_empty, if (first == null) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_second, if (compact || second == null) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_first_times, if (compact || square) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_second_times, if (compact || square) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_first_square_time, if (square) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_second_square_time, if (square) View.VISIBLE else View.GONE)

            if (first != null) bindCourse(this, first, isFirst = true)
            if (!compact && second != null) bindCourse(this, second, isFirst = false)
            if (compact && first != null) {
                val c = first.course
                val compactDetail = listOf("${formatMin(c.startMin)}–${formatMin(c.endMin)}", c.room)
                    .filter(String::isNotBlank).joinToString(" · ")
                setTextViewText(R.id.widget_first_detail, compactDetail)
            }

            if (compact || square) {
                setTextViewTextSize(R.id.widget_first_title, TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextViewTextSize(R.id.widget_second_title, TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextViewTextSize(R.id.widget_first_note, TypedValue.COMPLEX_UNIT_SP, 8.5f)
                setTextViewTextSize(R.id.widget_second_note, TypedValue.COMPLEX_UNIT_SP, 8.5f)
                setTextViewTextSize(R.id.widget_first_detail, TypedValue.COMPLEX_UNIT_SP, 9f)
                setTextViewTextSize(R.id.widget_second_detail, TypedValue.COMPLEX_UNIT_SP, 9f)
                setTextViewTextSize(R.id.widget_date, TypedValue.COMPLEX_UNIT_SP, 9f)
                setTextViewTextSize(R.id.widget_semester, TypedValue.COMPLEX_UNIT_SP, 9f)
            } else {
                setTextViewTextSize(R.id.widget_first_title, TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextViewTextSize(R.id.widget_second_title, TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextViewTextSize(R.id.widget_first_note, TypedValue.COMPLEX_UNIT_SP, 10f)
                setTextViewTextSize(R.id.widget_second_note, TypedValue.COMPLEX_UNIT_SP, 10f)
                setTextViewTextSize(R.id.widget_first_detail, TypedValue.COMPLEX_UNIT_SP, 10f)
                setTextViewTextSize(R.id.widget_second_detail, TypedValue.COMPLEX_UNIT_SP, 10f)
                setTextViewTextSize(R.id.widget_date, TypedValue.COMPLEX_UNIT_SP, 10f)
                setTextViewTextSize(R.id.widget_semester, TypedValue.COMPLEX_UNIT_SP, 10f)
            }
            setOnClickPendingIntent(R.id.widget_root, launch)
        }
        manager.updateAppWidget(ids, views)
    }

    PhoneAlarm.refreshWidgetsAt(context, first?.let {
        minOf(it.endEpochMs, today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
    })
}
