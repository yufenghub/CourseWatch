package com.owc.watch

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.owc.shared.ScheduleEngine
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Keeps OWC Watch at oom_adj=200 (foreground service with silent IMPORTANCE_MIN notification,
 * ZERO wake locks, ZERO polling) so OPPO Watch 2 ColorOS ProcessController never calls
 * forceStopPackage() on screen-off and never wipes AlarmManager course alarms.
 *
 * Operates in two states:
 * 1. Active reminder window: shows course info on each screen-on until windowEndMs, then transitions
 *    cleanly to Standby Guard (instead of exiting and getting force-stopped 19s later).
 * 2. Standby Guard: zero CPU/timers; only upgrades any pendingReschedule alarm on next screen-on.
 */
class ReminderWindowService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable(::onWindowExpired)
    private var window: Intent? = null
    private val windowEndMs get() = window?.getLongExtra(WINDOW_END_MS, 0L) ?: 0L
    private var lastLaunchMs = -DEBOUNCE_MS

    private val screenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (WatchStore.pendingReschedule(context)) {
                WatchAlarm.scheduleNext(context, syncService = false)
            }
            val reminder = window ?: return
            if (System.currentTimeMillis() >= windowEndMs) {
                onWindowExpired()
                return
            }
            val elapsed = SystemClock.elapsedRealtime()
            if (elapsed - lastLaunchMs < DEBOUNCE_MS) return
            lastLaunchMs = elapsed
            // Show course info on screen-on without holding screen awake or repeating vibration.
            startActivity(WatchAlarm.wakeIntent(context, vibrate = false, windowEndMs = windowEndMs).putExtras(reminder))
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, TITLE, NotificationManager.IMPORTANCE_MIN).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        running = true
        when (intent?.action) {
            ACTION_EXPIRE -> {
                onWindowExpired()
                return START_STICKY
            }
            ACTION_GUARD -> {
                if (window != null && System.currentTimeMillis() < windowEndMs) {
                    // Keep active reminder window intact.
                    return START_STICKY
                }
                enterStandby(intent.getStringExtra(EXTRA_STATUS_TEXT))
                return START_STICKY
            }
        }

        val endMs = intent?.getLongExtra(WINDOW_END_MS, 0L) ?: 0L
        if (intent != null && endMs > System.currentTimeMillis()) {
            window = intent
            activeSignature = "${intent.getLongExtra(WatchAlarm.START_MS, 0L)}@$endMs"
            val courseName = intent.getStringExtra(WatchAlarm.COURSE_NAME).takeUnless { it.isNullOrBlank() } ?: TITLE
            val room = intent.getStringExtra(WatchAlarm.COURSE_ROOM).orEmpty()
            val text = if (room.isNotBlank()) "$courseName · $room" else courseName
            postNotification(text)
            handler.removeCallbacks(expire)
            scheduleExpiry()
        } else {
            // Restarted by START_STICKY with null intent or already-expired window: sync schedule cleanly.
            val payload = WatchStore.loadSchedule(this)
            if (payload == null || payload.courses.isEmpty()) {
                stopSelf()
                return START_NOT_STICKY
            }
            WatchAlarm.scheduleNext(this, syncService = false)
            enterStandby(buildStandbyText(this))
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?) = null

    private fun postNotification(title: String) {
        val openPi = PendingIntent.getActivity(
            this,
            103,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        startForeground(
            101,
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title)
                .setContentIntent(openPi)
                .setOngoing(true)
                .build(),
        )
    }

    private fun enterStandby(statusText: String?) {
        window = null
        activeSignature = null
        handler.removeCallbacks(expire)
        cancelExpiryAlarm()
        postNotification(statusText.takeUnless { it.isNullOrBlank() } ?: TITLE)
    }

    private fun onWindowExpired() {
        val remaining = windowEndMs - System.currentTimeMillis()
        if (window != null && remaining > 0L) {
            scheduleExpiry()
            return
        }
        val hadWindow = window != null
        enterStandby(buildStandbyText(this))
        if (hadWindow) {
            if (getSystemService(PowerManager::class.java)?.isInteractive == true) {
                WatchAlarm.scheduleNext(this, syncService = false)
            } else {
                WatchStore.setPendingReschedule(this, true)
            }
        }
    }

    private fun expirePendingIntent(create: Boolean): PendingIntent? {
        val flags = (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE) or
            PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getService(
            this,
            102,
            Intent(this, ReminderWindowService::class.java).setAction(ACTION_EXPIRE),
            flags,
        )
    }

    private fun cancelExpiryAlarm() {
        val am = getSystemService(AlarmManager::class.java) ?: return
        expirePendingIntent(create = false)?.let {
            am.cancel(it)
            it.cancel()
        }
    }

    private fun scheduleExpiry() {
        val delayMs = windowEndMs - System.currentTimeMillis()
        if (delayMs > 0L) {
            handler.postDelayed(expire, delayMs)
            // Non-wakeup RTC alarm transitions active window back to Standby Guard promptly.
            getSystemService(AlarmManager::class.java)?.let { am ->
                expirePendingIntent(create = true)?.let { pi ->
                    am.set(AlarmManager.RTC, windowEndMs, pi)
                }
            }
        } else {
            onWindowExpired()
        }
    }

    @Suppress("DEPRECATION")
    override fun onDestroy() {
        running = false
        activeSignature = null
        cancelExpiryAlarm()
        unregisterReceiver(screenOn)
        handler.removeCallbacks(expire)
        stopForeground(true)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "owc_guard_v2"
        private const val ACTION_EXPIRE = "com.owc.watch.ACTION_EXPIRE_WINDOW"
        private const val ACTION_GUARD = "com.owc.watch.ACTION_GUARD"
        private const val EXTRA_STATUS_TEXT = "status_text"
        private const val TITLE = "OWC 课表"
        private const val WINDOW_END_MS = "window_end_ms"
        private const val DEBOUNCE_MS = 1200L
        private val hhmm = DateTimeFormatter.ofPattern("HH:mm")

        @Volatile
        private var running = false
        @Volatile
        private var activeSignature: String? = null

        private fun buildStandbyText(context: Context): String {
            val payload = WatchStore.loadSchedule(context) ?: return TITLE
            val cfg = WatchStore.loadConfig(context)
            val zone = ZoneId.systemDefault()
            val next = ScheduleEngine.findNextClass(payload, System.currentTimeMillis(), zone, cfg.skipHolidays)
                ?: return TITLE
            val start = Instant.ofEpochMilli(next.startEpochMs).atZone(zone).format(hhmm)
            return "${next.course.name} $start"
        }

        fun start(context: Context, name: String?, room: String?, startMs: Long, endMs: Long, week: Int, windowEndMs: Long) {
            if (windowEndMs <= System.currentTimeMillis()) return
            val sig = "$startMs@$windowEndMs"
            if (running && activeSignature == sig) return
            context.startForegroundService(
                Intent(context, ReminderWindowService::class.java)
                    .putCourse(name, room, startMs, endMs, week)
                    .putExtra(WINDOW_END_MS, windowEndMs),
            )
        }

        fun ensureGuard(context: Context) {
            val status = buildStandbyText(context)
            context.startForegroundService(
                Intent(context, ReminderWindowService::class.java)
                    .setAction(ACTION_GUARD)
                    .putExtra(EXTRA_STATUS_TEXT, status),
            )
        }

        fun stop(context: Context) {
            if (!running) return
            context.stopService(Intent(context, ReminderWindowService::class.java))
        }

        fun syncWithSchedule(context: Context) {
            val payload = WatchStore.loadSchedule(context)
            if (payload == null || payload.courses.isEmpty()) {
                stop(context)
                return
            }
            val cfg = WatchStore.loadConfig(context)
            val active = ScheduleEngine.findActiveReminderWindow(
                payload, System.currentTimeMillis(), ZoneId.systemDefault(), cfg.leadMinutes, cfg.skipHolidays,
            )
            if (active != null) {
                val end = ScheduleEngine.reminderWindowEndMs(active, cfg.leadMinutes)
                start(context, active.course.name, active.course.room, active.startEpochMs, active.endEpochMs, active.week, end)
            } else {
                ensureGuard(context)
            }
        }
    }
}
