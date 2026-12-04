package com.owc.phone

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.owc.shared.UpcomingClass
import com.owc.shared.formatMin
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

object PhoneAlarm {
    private const val CHANNEL = "phone_course_reminders"
    internal const val ACTION_NOTIFY = "com.owc.phone.ACTION_NOTIFY"
    internal const val ACTION_WIDGET = "com.owc.phone.ACTION_REFRESH_WIDGETS"
    private const val TOKEN = "token"
    private const val START = "start"
    private const val DELIVERED = "delivered"
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE

    private fun prefs(context: Context) = context.getSharedPreferences("phone_alarms", Context.MODE_PRIVATE)

    private fun request(context: Context, action: String) =
        Intent(context, PhoneAlarmReceiver::class.java).setAction(action)

    private fun arm(context: Context, action: String, at: Long?, start: Long = 0L) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = request(context, action)
        if (at == null) {
            prefs(context).edit().remove(action).apply()
            PendingIntent.getBroadcast(context, 0, intent, FLAGS or PendingIntent.FLAG_NO_CREATE)?.let {
                alarms.cancel(it)
                it.cancel()
            }
            return
        }
        val token = UUID.randomUUID().toString()
        if (!prefs(context).edit().putString(action, token).commit()) return
        intent.putExtra(TOKEN, token).putExtra(START, start)
        val pending = PendingIntent.getBroadcast(context, 0, intent, FLAGS or PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            }
        } catch (_: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    fun reschedule(context: Context) {
        val state = PhoneStore.load(context)
        val now = System.currentTimeMillis()
        val delivered = deliveredKeys(context, state.activeId, now)
        val zone = ZoneId.systemDefault()
        val firstDate = LocalDate.now(zone)
        val next = if (state.phoneNotifyEnabled && canNotify(context)) {
            PhoneStore.toWatchPayload(state).classesFrom(firstDate, zone)
                .firstOrNull { it.startEpochMs >= now && it.startEpochMs !in delivered }
        } else null
        arm(context, ACTION_NOTIFY, next?.let { maxOf(now, it.startEpochMs - state.phoneLeadMinutes * 60_000L) },
            next?.startEpochMs ?: 0L)
    }

    internal fun refreshWidgetsAt(context: Context, time: Long?) = arm(context, ACTION_WIDGET, time)

    internal fun consume(context: Context, intent: Intent): Boolean {
        val action = intent.action ?: return false
        val token = intent.getStringExtra(TOKEN) ?: return false
        val prefs = prefs(context)
        return token == prefs.getString(action, null) && prefs.edit().remove(action).commit()
    }

    internal fun deliver(context: Context, intent: Intent) {
        val state = PhoneStore.load(context)
        val start = intent.getLongExtra(START, 0L)
        val now = System.currentTimeMillis()
        if (!state.phoneNotifyEnabled || !canNotify(context) || now >= start + NEXT_CLASS_GRACE_MS ||
            now < start - state.phoneLeadMinutes * 60_000L) return
        val zone = ZoneId.systemDefault()
        val date = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
        val matches = PhoneStore.toWatchPayload(state).classesFrom(date, zone, date)
            .filter { it.startEpochMs == start }.toList()
        if (matches.isEmpty()) return
        val settings = prefs(context)
        val keys = settings.getStringSet(DELIVERED, emptySet()).orEmpty().filterTo(mutableSetOf()) { key ->
            key.substringAfterLast('@').toLongOrNull()?.let { it + NEXT_CLASS_GRACE_MS > now } == true
        }
        if (!keys.add("${state.activeId}@$start")) return
        settings.edit().putStringSet(DELIVERED, keys).apply()
        matches.forEach { occurrence ->
            val course = occurrence.course
            val details = listOf(formatMin(course.startMin), course.room, course.teacher)
                .filter(String::isNotBlank).joinToString(" · ")
            show(context, "${course.id}@$start", course.name, details, occurrence)
        }
    }

    private fun deliveredKeys(context: Context, semester: String, now: Long): Set<Long> =
        prefs(context).getStringSet(DELIVERED, emptySet()).orEmpty().asSequence()
            .filter { it.substringBeforeLast('@') == semester }
            .mapNotNull { it.substringAfterLast('@').toLongOrNull() }
            .filter { it + NEXT_CLASS_GRACE_MS > now }.toSet()

    private fun channel(context: Context): NotificationManager? =
        context.getSystemService(NotificationManager::class.java)?.apply {
            createNotificationChannel(NotificationChannel(CHANNEL, "课程提醒", NotificationManager.IMPORTANCE_HIGH))
        }

    fun canNotify(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

    private fun show(context: Context, tag: String, title: String, body: String, occurrence: UpcomingClass? = null) {
        if (!canNotify(context)) return
        val manager = channel(context) ?: return
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), FLAGS)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif_schedule)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
        occurrence?.let { notification.setWhen(it.startEpochMs) }
        manager.notify(tag, 1, notification.build())
    }

    fun openChannelSettings(context: Context) {
        channel(context) ?: return
        context.startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

class PhoneAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            PhoneAlarm.ACTION_NOTIFY -> if (PhoneAlarm.consume(context, intent)) {
                PhoneAlarm.deliver(context, intent)
                PhoneAlarm.reschedule(context)
                updateAllWidgets(context)
            }
            PhoneAlarm.ACTION_WIDGET -> if (PhoneAlarm.consume(context, intent)) updateAllWidgets(context)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                PhoneAlarm.reschedule(context)
                updateAllWidgets(context)
            }
        }
    }
}
