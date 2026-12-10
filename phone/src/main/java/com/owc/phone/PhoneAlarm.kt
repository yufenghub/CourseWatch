package com.owc.phone

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import com.owc.shared.CourseItem
import com.owc.shared.UpcomingClass
import com.owc.shared.formatMin
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * Event-driven Live Course Island ("灵动岛 / 实况窗 / 流体云 / 超级岛") scheduler and renderer.
 *
 * - Android 16+ (API 36+, ColorOS 16 / HyperOS 3 / OriginOS / One UI / Pixel):
 *   Official Promoted Ongoing Live Updates (`POST_PROMOTED_NOTIFICATIONS`,
 *   `EXTRA_REQUEST_PROMOTED_ONGOING`, `setShortCriticalText`, `Notification.ProgressStyle`).
 *   Collapsed capsule: icon on left, classroom location on right.
 *   Expanded cover: course name + time on left, plain classroom text on right, 2-segment progress bar.
 * - Android 8–15: ongoing progress card with clean course + classroom layout.
 * - Zero background polling: strictly driven by exact AlarmManager transitions until class ends.
 */
object PhoneAlarm {
    private const val CHANNEL_LIVE = "phone_course_live_island"
    private const val LIVE_ISLAND_ID = 2001

    internal const val ACTION_NOTIFY = "com.owc.phone.ACTION_NOTIFY"
    internal const val ACTION_LIVE_UPDATE = "com.owc.phone.ACTION_LIVE_UPDATE"
    internal const val ACTION_WIDGET = "com.owc.phone.ACTION_REFRESH_WIDGETS"

    private const val TOKEN = "token"

    private const val KEY_ALERTED = "island_alerted_key"
    private const val KEY_PREVIEW_UNTIL = "island_preview_until"

    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    private const val ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS = "android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS"
    private const val PREP_SEGMENT = 25
    private const val CLASS_SEGMENT = 75
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE

    private fun prefs(context: Context) = context.getSharedPreferences("phone_alarms", Context.MODE_PRIVATE)

    private fun request(context: Context, action: String) =
        Intent(context, PhoneAlarmReceiver::class.java).setAction(action)

    private fun requestCodeFor(action: String): Int = when (action) {
        ACTION_NOTIFY -> 10
        ACTION_LIVE_UPDATE -> 11
        ACTION_WIDGET -> 12
        else -> 13
    }

    private fun arm(context: Context, action: String, at: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = request(context, action)
        val reqCode = requestCodeFor(action)
        if (at == null) {
            prefs(context).edit().remove(action).apply()
            PendingIntent.getBroadcast(context, reqCode, intent, FLAGS or PendingIntent.FLAG_NO_CREATE)?.let {
                alarms.cancel(it)
                it.cancel()
            }
            return
        }
        val token = UUID.randomUUID().toString()
        if (!prefs(context).edit().putString(action, token).commit()) return
        intent.putExtra(TOKEN, token)
        val pending = PendingIntent.getBroadcast(context, reqCode, intent, FLAGS or PendingIntent.FLAG_UPDATE_CURRENT)
        val fireAt = maxOf(at, System.currentTimeMillis() + 500L)
        try {
            if (canScheduleExactAlarms(context)) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pending)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pending)
            }
        } catch (_: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pending)
        }
    }

    internal fun consume(context: Context, intent: Intent): Boolean {
        val action = intent.action ?: return false
        val token = intent.getStringExtra(TOKEN) ?: return false
        val p = prefs(context)
        return token == p.getString(action, null) && p.edit().remove(action).commit()
    }

    internal fun refreshWidgetsAt(context: Context, time: Long?) = arm(context, ACTION_WIDGET, time)

    internal fun canScheduleExactAlarms(context: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    internal fun openExactAlarmSettings(context: Context): Boolean = try {
        context.startActivity(
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null)),
        )
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    fun canNotify(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

    /**
     * Checks Android 16+ Promoted Ongoing (Live Updates / 实况灵动岛) permission state.
     * Returns null on Android <= 15 where promoted live updates API is not present.
     */
    fun canPostPromoted(context: Context): Boolean? {
        if (Build.VERSION.SDK_INT < 36) return null
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching {
            manager.javaClass.getMethod("canPostPromotedNotifications").invoke(manager) as? Boolean
        }.getOrNull()
    }

    fun isLiveIslandSupportedApi(): Boolean = Build.VERSION.SDK_INT >= 36

    private fun channel(context: Context): NotificationManager? =
        context.getSystemService(NotificationManager::class.java)?.apply {
            val ch = NotificationChannel(CHANNEL_LIVE, "课程实况灵动岛", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "课前与上课期间在状态栏胶囊、锁屏与实况灵动岛展示当前课程进度"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            createNotificationChannel(ch)
        }

    fun cancelLiveIsland(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(LIVE_ISLAND_ID)
        prefs(context).edit().remove(KEY_PREVIEW_UNTIL).apply()
    }

    fun reschedule(context: Context) = syncLiveIsland(context)

    internal fun syncLiveIsland(context: Context) {
        val state = PhoneStore.load(context)
        val now = System.currentTimeMillis()
        val p = prefs(context)

        if (!state.phoneNotifyEnabled || !canNotify(context)) {
            arm(context, ACTION_NOTIFY, null)
            arm(context, ACTION_LIVE_UPDATE, null)
            if (p.getLong(KEY_PREVIEW_UNTIL, 0L) <= now) {
                cancelLiveIsland(context)
            }
            return
        }

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val leadMs = state.phoneLeadMinutes.coerceIn(0, 180) * 60_000L

        val candidate = PhoneStore.toWatchPayload(state).classesFrom(today, zone)
            .firstOrNull { occ -> occ.endEpochMs > now }

        if (candidate == null) {
            arm(context, ACTION_NOTIFY, null)
            val previewUntil = p.getLong(KEY_PREVIEW_UNTIL, 0L)
            if (previewUntil > now) {
                arm(context, ACTION_LIVE_UPDATE, previewUntil)
            } else {
                arm(context, ACTION_LIVE_UPDATE, null)
                cancelLiveIsland(context)
            }
            return
        }

        val occKey = occurrenceKey(state.activeId, candidate)
        val triggerMs = candidate.startEpochMs - leadMs

        if (now >= triggerMs && now < candidate.endEpochMs) {
            val alertedKey = p.getString(KEY_ALERTED, null)
            val isFirstAlert = alertedKey != occKey
            if (isFirstAlert) {
                p.edit().putString(KEY_ALERTED, occKey).remove(KEY_PREVIEW_UNTIL).apply()
            }
            val hasNotes = CoursePhotoStore.hasPhotosForOccurrence(
                context, state.activeId, candidate.course, candidate.week, state.active.courses, state.mergeSameNameCourses,
            )
            postLiveIsland(
                context = context,
                occurrence = candidate,
                leadMs = leadMs,
                now = now,
                isInitialAlert = isFirstAlert,
                hasNotes = hasNotes,
            )
            arm(context, ACTION_NOTIFY, null)
            arm(context, ACTION_LIVE_UPDATE, nextUpdateTimestamp(now, candidate.startEpochMs, candidate.endEpochMs))
        } else {
            val previewUntil = p.getLong(KEY_PREVIEW_UNTIL, 0L)
            if (previewUntil > now) {
                arm(context, ACTION_LIVE_UPDATE, previewUntil)
            } else {
                arm(context, ACTION_LIVE_UPDATE, null)
                cancelLiveIsland(context)
            }
            arm(context, ACTION_NOTIFY, triggerMs)
        }
    }

    /**
     * Posts a 2-minute live preview of the Dynamic Island notification so the user can test
     * status-bar capsule and expanded cover immediately.
     */
    fun showPreviewIsland(context: Context): String {
        if (!canNotify(context)) return "请先在系统设置中开启通知权限"
        val state = PhoneStore.load(context)
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val realUpcoming = PhoneStore.toWatchPayload(state).classesFrom(today, zone)
            .firstOrNull { it.endEpochMs > now }

        val leadMs = state.phoneLeadMinutes.coerceAtLeast(10) * 60_000L
        val demoOccurrence = if (realUpcoming != null && now >= realUpcoming.startEpochMs - leadMs && now < realUpcoming.endEpochMs) {
            realUpcoming
        } else {
            val baseCourse = realUpcoming?.course ?: CourseItem(
                id = "preview",
                name = "高等数学",
                room = "教A-302",
                teacher = "",
                weekday = today.dayOfWeek.value,
                startMin = 480,
                endMin = 580,
                weeks = "1-18",
                color = coursePalette.first().second,
            )
            val fakeStart = now + 8 * 60_000L
            val fakeEnd = fakeStart + 90 * 60_000L
            UpcomingClass(baseCourse, fakeStart, fakeEnd, today, realUpcoming?.week ?: 1)
        }

        val hasNotes = realUpcoming != null && CoursePhotoStore.hasPhotosForOccurrence(
            context, state.activeId, demoOccurrence.course, demoOccurrence.week,
            state.active.courses, state.mergeSameNameCourses,
        )
        val previewUntil = now + 2 * 60_000L
        prefs(context).edit().putLong(KEY_PREVIEW_UNTIL, previewUntil).apply()

        val notification = postLiveIsland(
            context = context,
            occurrence = demoOccurrence,
            leadMs = leadMs,
            now = now,
            isInitialAlert = true,
            hasNotes = hasNotes,
        )
        arm(context, ACTION_LIVE_UPDATE, previewUntil)

        val promotedAllowed = canPostPromoted(context)
        val promotable = notification?.let { checkPromotableCharacteristics(it) }
        return when {
            promotedAllowed == false -> "已发送预览（请在「实况灵动岛权限」中允许实况显示）"
            promotedAllowed == true && promotable == true -> "已推送灵动岛实况预览（2分钟后自动收起）"
            else -> "已推送灵动岛实时通知预览（2分钟后自动收起）"
        }
    }

    private fun postLiveIsland(
        context: Context,
        occurrence: UpcomingClass,
        leadMs: Long,
        now: Long,
        isInitialAlert: Boolean,
        hasNotes: Boolean,
    ): Notification? {
        if (!canNotify(context)) return null
        val manager = channel(context) ?: return null
        val course = occurrence.course
        val colors = PhoneColors(context)
        val courseAccent = colors.courseAccent(course.color)

        val inClass = now >= occurrence.startEpochMs
        val progress: Int
        val roomText = course.room.trim()

        if (!inClass) {
            val prepSpan = leadMs.coerceAtLeast(60_000L)
            val elapsedPrep = (now - (occurrence.startEpochMs - prepSpan)).coerceIn(0L, prepSpan)
            progress = ((elapsedPrep * PREP_SEGMENT) / prepSpan).toInt().coerceIn(2, PREP_SEGMENT)
        } else {
            val classSpan = (occurrence.endEpochMs - occurrence.startEpochMs).coerceAtLeast(60_000L)
            val elapsedClass = (now - occurrence.startEpochMs).coerceIn(0L, classSpan)
            progress = (PREP_SEGMENT + (elapsedClass * CLASS_SEGMENT) / classSpan).toInt().coerceIn(PREP_SEGMENT, 100)
        }

        // Collapsed island: icon on left, classroom location on right (falls back to course name if room is blank).
        val shortChip = roomText.ifEmpty { course.name.trim() }.take(7)
        val timeSpan = "${formatMin(course.startMin)}–${formatMin(course.endMin)}"
        val body = if (hasNotes) "$timeSpan · 有备注" else timeSpan

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(context, 20, openIntent, FLAGS or PendingIntent.FLAG_UPDATE_CURRENT)

        val extras = Bundle().apply {
            putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
        }

        val builder = Notification.Builder(context, CHANNEL_LIVE)
            .setSmallIcon(R.drawable.ic_notif_schedule)
            .setContentTitle(course.name)
            .setContentText(body)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(!isInitialAlert)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_EVENT)
            .setShowWhen(false)
            .addExtras(extras)

        if (roomText.isNotEmpty()) {
            builder.setLargeIcon(renderPlainRoomText(roomText))
        }

        val appliedProgressStyle = applyAndroid16LiveStyle(builder, shortChip, progress, courseAccent)
        if (!appliedProgressStyle) {
            builder.setProgress(100, progress, false)
        }

        val built = builder.build()
        manager.notify(LIVE_ISLAND_ID, built)
        return built
    }

    /**
     * Renders plain, clean right-side classroom text on a fully transparent canvas
     * (no colored square box), matching normal notification typography.
     */
    private fun renderPlainRoomText(room: String): Bitmap {
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val lines = splitPlainRoomLines(room)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xfff0f4f8.toInt()
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            setShadowLayer(3f, 0f, 1f, 0x66000000)
        }
        val maxW = size - 12f
        var textSize = if (lines.size == 1) 46f else 38f
        while (textSize > 20f) {
            paint.textSize = textSize
            if (lines.maxOf { paint.measureText(it) } <= maxW) break
            textSize -= 2f
        }
        paint.textSize = textSize
        val fm = paint.fontMetrics
        val lineHeight = (fm.descent - fm.ascent) * 1.12f
        val totalHeight = lineHeight * lines.size
        var baseline = (size - totalHeight) / 2f - fm.ascent
        for (line in lines) {
            canvas.drawText(line, size / 2f, baseline, paint)
            baseline += lineHeight
        }
        return bmp
    }

    private fun splitPlainRoomLines(raw: String): List<String> {
        val text = raw.trim()
        if (text.length <= 7) return listOf(text)
        for (sep in charArrayOf('-', '－', '—', ' ', '·', '/')) {
            val idx = text.indexOf(sep)
            if (idx in 1 until text.lastIndex) {
                val a = text.substring(0, idx).trim()
                val b = text.substring(idx + 1).trim()
                if (a.isNotEmpty() && b.isNotEmpty()) return listOf(a.take(7), b.take(7))
            }
        }
        val mid = (text.length + 1) / 2
        return listOf(text.substring(0, mid).take(7), text.substring(mid).take(7))
    }

    private fun applyAndroid16LiveStyle(
        builder: Notification.Builder,
        shortChip: String,
        progress: Int,
        classColor: Int,
    ): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        runCatching {
            builder.javaClass.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                .invoke(builder, true)
        }
        val chip = shortChip.take(7)
        runCatching {
            builder.javaClass.getMethod("setShortCriticalText", String::class.java)
                .invoke(builder, chip)
        }.onFailure {
            runCatching {
                builder.javaClass.getMethod("setShortCriticalText", CharSequence::class.java)
                    .invoke(builder, chip)
            }
        }
        return runCatching {
            val styleClass = Class.forName("android.app.Notification\$ProgressStyle")
            val segmentClass = Class.forName("android.app.Notification\$ProgressStyle\$Segment")
            val segCtor = segmentClass.getDeclaredConstructor(Int::class.javaPrimitiveType)
            val setSegColor = segmentClass.getMethod("setColor", Int::class.javaPrimitiveType)

            val prepSeg = segCtor.newInstance(PREP_SEGMENT).also { setSegColor.invoke(it, 0xff38bdf8.toInt()) }
            val classSeg = segCtor.newInstance(CLASS_SEGMENT).also { setSegColor.invoke(it, classColor) }

            val style = styleClass.getDeclaredConstructor().newInstance()
            styleClass.getMethod("setStyledByProgress", Boolean::class.javaPrimitiveType).invoke(style, true)
            styleClass.getMethod("setProgress", Int::class.javaPrimitiveType).invoke(style, progress.coerceIn(0, 100))
            styleClass.getMethod("setProgressSegments", List::class.java).invoke(style, listOf(prepSeg, classSeg))
            builder.setStyle(style as Notification.Style)
            true
        }.getOrDefault(false)
    }

    private fun checkPromotableCharacteristics(notification: Notification): Boolean? {
        if (Build.VERSION.SDK_INT < 36) return null
        return runCatching {
            notification.javaClass.getMethod("hasPromotableCharacteristics").invoke(notification) as? Boolean
        }.getOrNull()
    }

    private fun nextUpdateTimestamp(now: Long, startMs: Long, endMs: Long): Long {
        if (now < startMs) {
            val remaining = startMs - now
            val step = if (remaining <= 5 * 60_000L) 60_000L else 5 * 60_000L
            val nextMinute = now + (step - now % step).coerceAtLeast(15_000L)
            return minOf(startMs, nextMinute)
        }
        val remaining = endMs - now
        val step = if (remaining <= 5 * 60_000L) 60_000L else 5 * 60_000L
        val nextTick = now + (step - now % step).coerceAtLeast(15_000L)
        return minOf(endMs, nextTick)
    }

    private fun occurrenceKey(semesterId: String, occ: UpcomingClass): String =
        "$semesterId@${occ.course.id}@${occ.startEpochMs}"

    fun openPromotionOrChannelSettings(context: Context) {
        channel(context) ?: return
        if (Build.VERSION.SDK_INT >= 36) {
            val promoIntent = Intent(ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(promoIntent)
                return
            } catch (_: ActivityNotFoundException) {
                // Fall through to channel settings.
            }
        }
        openChannelSettings(context)
    }

    fun openChannelSettings(context: Context) {
        channel(context) ?: return
        context.startActivity(
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_LIVE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

class PhoneAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            PhoneAlarm.ACTION_NOTIFY,
            PhoneAlarm.ACTION_LIVE_UPDATE,
            -> if (PhoneAlarm.consume(context, intent)) {
                PhoneAlarm.syncLiveIsland(context)
                updateAllWidgets(context)
            }
            PhoneAlarm.ACTION_WIDGET -> if (PhoneAlarm.consume(context, intent)) updateAllWidgets(context)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                PhoneAlarm.reschedule(context)
                updateAllWidgets(context)
            }
        }
    }
}
