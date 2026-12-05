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
import java.time.ZoneId

class ReminderWindowService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable(::scheduleExpiry)
    private var window: Intent? = null
    private val windowEndMs get() = window?.getLongExtra(WINDOW_END_MS, 0L) ?: 0L
    private var lastLaunchMs = -DEBOUNCE_MS

    private val screenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val reminder = window ?: return
            if (remainingMs() <= 0L) return
            val elapsed = SystemClock.elapsedRealtime()
            if (elapsed - lastLaunchMs < DEBOUNCE_MS) return
            lastLaunchMs = elapsed

            if (WatchStore.pendingReschedule(context)) WatchAlarm.scheduleNext(context)
            // Show course info on screen-on without holding screen awake or repeating vibration.
            startActivity(WatchAlarm.wakeIntent(context, vibrate = false, windowEndMs = windowEndMs).putExtras(reminder))
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, TITLE, NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
        registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_EXPIRE) {
            if (remainingMs() > 0L) scheduleExpiry()
            return START_NOT_STICKY
        }
        startForeground(
            101, Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(TITLE)
                .build(),
        )
        window = intent
        activeSignature = intent?.let { "${it.getLongExtra(WatchAlarm.START_MS, 0L)}@${it.getLongExtra(WINDOW_END_MS, 0L)}" }
        handler.removeCallbacks(expire)
        scheduleExpiry()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?) = null

    private fun remainingMs(): Long =
        (windowEndMs - System.currentTimeMillis()).also { if (it <= 0L) stopSelf() }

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
        val delayMs = remainingMs()
        if (delayMs > 0L) {
            handler.postDelayed(expire, delayMs)
            // Non-wakeup RTC alarm ensures the foreground notification clears promptly once awake/idle ends.
            getSystemService(AlarmManager::class.java)?.let { am ->
                expirePendingIntent(create = true)?.let { pi ->
                    am.set(AlarmManager.RTC, windowEndMs, pi)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onDestroy() {
        activeSignature = null
        cancelExpiryAlarm()
        unregisterReceiver(screenOn)
        handler.removeCallbacks(expire)
        stopForeground(true)
        super.onDestroy()
        if (windowEndMs in 1L..System.currentTimeMillis()) {
            if (getSystemService(PowerManager::class.java)?.isInteractive == true) WatchAlarm.scheduleNext(this)
            else WatchStore.setPendingReschedule(this, true)
        }
    }

    companion object {
        private const val CHANNEL = "owc_reminder_window"
        private const val ACTION_EXPIRE = "com.owc.watch.ACTION_EXPIRE_WINDOW"
        private const val TITLE = "课前提醒"
        private const val WINDOW_END_MS = "window_end_ms"
        private const val DEBOUNCE_MS = 1200L
        @Volatile
        private var activeSignature: String? = null

        fun start(context: Context, name: String?, room: String?, startMs: Long, endMs: Long, week: Int, windowEndMs: Long) {
            if (windowEndMs <= System.currentTimeMillis()) return
            val sig = "$startMs@$windowEndMs"
            if (activeSignature == sig) return
            context.startForegroundService(
                Intent(context, ReminderWindowService::class.java)
                    .putCourse(name, room, startMs, endMs, week)
                    .putExtra(WINDOW_END_MS, windowEndMs),
            )
        }

        fun stop(context: Context) {
            if (activeSignature == null) return
            context.stopService(Intent(context, ReminderWindowService::class.java))
        }

        fun syncWithSchedule(context: Context) {
            val cfg = WatchStore.loadConfig(context)
            val active = WatchStore.loadSchedule(context)?.let {
                ScheduleEngine.findActiveReminderWindow(
                    it, System.currentTimeMillis(), ZoneId.systemDefault(), cfg.leadMinutes, cfg.skipHolidays,
                )
            } ?: return stop(context)
            val end = ScheduleEngine.reminderWindowEndMs(active, cfg.leadMinutes)
            start(context, active.course.name, active.course.room, active.startEpochMs, active.endEpochMs, active.week, end)
        }
    }
}
