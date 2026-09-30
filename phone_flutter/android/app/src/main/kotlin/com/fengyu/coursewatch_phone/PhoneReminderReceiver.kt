package com.fengyu.coursewatch_phone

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
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

internal object PhoneReminderScheduler {
    private const val ACTION_REMINDER = "com.fengyu.coursewatch.phone.REMINDER"
    private const val CHANNEL_ID = "phone_course_reminders_popup_v3"
    private const val DELIVERED_KEY = "delivered_course_reminders"
    private const val NEXT_AT_KEY = "next_reminder_at"

    @Synchronized fun scheduleNext(context: Context, force: Boolean = false) {
        val prefs = context.getSharedPreferences("course_widget", Context.MODE_PRIVATE)
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, PhoneReminderReceiver::class.java).setAction(ACTION_REMINDER)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val hadPending = PendingIntent.getBroadcast(context, 4202, intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) != null
        val existing = PendingIntent.getBroadcast(context, 4202, intent, flags)
        fun cancelPending() {
            alarm.cancel(existing)
            prefs.edit().remove(NEXT_AT_KEY).apply()
        }
        if (!prefs.getBoolean("notificationsEnabled", false) || !hasPermission(context)) {
            cancelPending()
            return
        }
        val minutes = prefs.getInt("reminderMinutes", 10).coerceIn(0, 180)
        val now = System.currentTimeMillis()
        val events = try {
            val events = JSONArray(prefs.getString("events", "[]"))
            (0 until events.length()).map { events.getJSONObject(it) }
                .filter { it.optLong("endsAt", it.optLong("startsAt") + 60 * 60_000L) > now }
                .sortedBy { it.optLong("startsAt") }
        } catch (_: Exception) { emptyList() }
        val delivered = LinkedHashSet(prefs.getStringSet(DELIVERED_KEY, emptySet()) ?: emptySet())
        fun key(event: JSONObject) = "${event.optLong("startsAt")}|${event.optString("id", event.optString("title"))}|${event.optString("room")}" 
        // Loading/editing a schedule after the reminder time must not throw
        // away an undelivered reminder. Check the still-active class window.
        for (event in events) {
            if (event.optLong("startsAt") - minutes * 60_000L > now) break
            val occurrence = key(event)
            if (occurrence in delivered) continue
            if (post(context, event, occurrence)) delivered.add(occurrence)
        }
        prefs.edit().putStringSet(DELIVERED_KEY, delivered.toList().takeLast(512).toSet()).apply()
        val trigger = events.firstOrNull {
            it.optLong("startsAt") - minutes * 60_000L > now && key(it) !in delivered
        }
        if (trigger == null) {
            cancelPending()
            return
        }
        val startsAt = trigger.optLong("startsAt")
        val whenAt = startsAt - minutes * 60_000L
        if (!force && hadPending && prefs.getLong(NEXT_AT_KEY, 0) == whenAt) return
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenAt, existing)
        prefs.edit().putLong(NEXT_AT_KEY, whenAt).apply()
    }

    private fun post(context: Context, trigger: JSONObject, occurrence: String): Boolean {
        val startsAt = trigger.optLong("startsAt")
        val time = Instant.ofEpochMilli(startsAt).atZone(ZoneId.systemDefault())
        val room = trigger.optString("room").ifBlank { "地点待填" }
        val title = trigger.optString("title", "课程提醒")
        val text = trigger.optString("message",
            "$room · ${"%02d:%02d".format(time.hour, time.minute)} 开始")
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannel(context)
        if (!hasPermission(context) || manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val open = PendingIntent.getActivity(context, 4203,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(occurrence.hashCode(),
            Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title).setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setPriority(Notification.PRIORITY_HIGH)
                .setContentIntent(open).setAutoCancel(true).build())
        return true
    }

    private fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(NotificationChannel(
            CHANNEL_ID, "手机课程通知", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "按课程周次在屏幕顶部弹出通知"
            enableVibration(false)
        })
    }

    fun status(context: Context): Map<String, Any> {
        val prefs = context.getSharedPreferences("course_widget", Context.MODE_PRIVATE)
        val importance = context.getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(CHANNEL_ID)?.importance ?: NotificationManager.IMPORTANCE_HIGH
        return mapOf("permission" to hasPermission(context),
            "headsUp" to (importance >= NotificationManager.IMPORTANCE_HIGH),
            "enabled" to prefs.getBoolean("notificationsEnabled", false),
            "nextAt" to prefs.getLong(NEXT_AT_KEY, 0))
    }

    fun prepare(context: Context) = ensureChannel(context)

    fun confirm(context: Context): Boolean = post(context,
        JSONObject().put("title", "课程通知已开启")
            .put("message", "课程提醒会在上课前显示在这里")
            .put("startsAt", System.currentTimeMillis()), "phone-notification-setup")

    fun test(context: Context): Boolean = post(context,
        JSONObject().put("title", "课程提醒测试").put("room", "测试教室")
            .put("startsAt", System.currentTimeMillis() + 5 * 60_000L), "phone-reminder-test")

    fun needsFloatingSetup(): Boolean = Build.MANUFACTURER.lowercase() in
        listOf("xiaomi", "redmi", "poco")

    fun settingsIntent(context: Context): Intent =
        Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)

    fun openSettings(context: Context) {
        ensureChannel(context)
        val appSettings = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra("app_package", context.packageName).putExtra("app_uid", context.applicationInfo.uid)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // HyperOS has a separate floating switch for each notification category.
        // The app-wide switch alone does not enable a newly created category.
        val channelSettings = settingsIntent(context)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(channelSettings)
        } catch (_: android.content.ActivityNotFoundException) {
            context.startActivity(appSettings)
        }
    }

    fun show(context: Context, intent: Intent) {
        if (intent.action == ACTION_REMINDER) scheduleNext(context)
    }

    private fun hasPermission(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true &&
        (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED)
}

class PhoneReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        PhoneReminderScheduler.show(context, intent)
    }
}

class PhoneReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        PhoneReminderScheduler.scheduleNext(context, force = true)
        CourseWidgetProvider.updateAll(context)
    }
}
