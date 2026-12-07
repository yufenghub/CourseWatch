package com.owc.watch

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.owc.shared.ScheduleEngine
import java.time.ZoneId

object WatchAlarm {
    const val ACTION_REMIND = "com.owc.watch.ACTION_REMIND"
    const val EXTRA_WAKE = "extra_wake"
    const val EXTRA_BOOT_INIT = "extra_boot_init"
    const val EXTRA_WINDOW_END_MS = "extra_window_end_ms"
    const val EXTRA_VIBRATE = "extra_vibrate"
    const val EXTRA_TEST = "extra_test"
    const val COURSE_KEY = "course_key"
    const val COURSE_NAME = "course_name"
    const val COURSE_ROOM = "course_room"
    const val START_MS = "start_ms"
    const val END_MS = "end_ms"
    const val WEEK = "week"
    private const val EXTRA_TOKEN = "wake_token"
    private const val ACTION_QUICKBOOT = "android.intent.action.QUICKBOOT_POWERON"
    private const val TAG = "OWCWatch"
    @Volatile
    private var bootInitialized = false

    fun scheduleNext(context: Context, syncService: Boolean = true) {
        if (syncService) ReminderWindowService.syncWithSchedule(context)
        val power = checkNotNull(context.getSystemService(PowerManager::class.java))
        val interactive = power.isInteractive

        val payload = WatchStore.loadSchedule(context)
        val cfg = WatchStore.loadConfig(context)
        val now = System.currentTimeMillis()
        val next = payload?.let {
            ScheduleEngine.findNextReminderTrigger(
                it, now, ZoneId.systemDefault(), cfg.leadMinutes, cfg.skipHolidays, WatchStore.lastNotifiedKey(context),
            )
        }
        val am = checkNotNull(context.getSystemService(AlarmManager::class.java))
        val reminder = Intent(context, WatchAlarmReceiver::class.java).setAction(ACTION_REMIND)
        PendingIntent.getBroadcast(context, 0, reminder, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
            ?.let {
                am.cancel(it)
                it.cancel()
            }
        if (next != null) {
            val key = "${next.course.id}@${next.startEpochMs}"
            val triggerAt = maxOf(now + 2000L, ScheduleEngine.triggerTimeMs(next, cfg.leadMinutes))
            val windowEndMs = ScheduleEngine.reminderWindowEndMs(next, cfg.leadMinutes)
            reminder.putExtra(EXTRA_TOKEN, WatchStore.wakeToken(context))
                .putExtra(COURSE_KEY, key)
                .putExtra(EXTRA_WINDOW_END_MS, windowEndMs)
                .putCourse(next.course.name, next.course.room, next.startEpochMs, next.endEpochMs, next.week)
            val firePi = PendingIntent.getBroadcast(
                context, 0, reminder, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val showPi = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, showPi), firePi)
            Log.i(TAG, "Reminder $key at $triggerAt (interactive=$interactive)")
        }
        // OW2 downgrades alarms registered while display is off; still schedule above as fallback and
        // mark pendingReschedule so the next interactive moment upgrades it to exact RTC_WAKEUP.
        WatchStore.setPendingReschedule(context, next != null && (!interactive || !power.isInteractive))
    }

    fun triggerTest(context: Context) {
        val test = wakeIntent(context, WatchStore.loadConfig(context).vibrate, 0L).putExtra(EXTRA_TEST, true)
        if (context is Activity) test.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        context.startActivity(test)
    }

    fun isInternal(context: Context, intent: Intent): Boolean =
        intent.getStringExtra(EXTRA_TOKEN)?.let { it == WatchStore.wakeToken(context) } == true

    fun wakeIntent(context: Context, vibrate: Boolean, windowEndMs: Long): Intent =
        Intent(context, MainActivity::class.java)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
            )
            .putExtra(EXTRA_TOKEN, WatchStore.wakeToken(context))
            .putExtra(EXTRA_WAKE, true)
            .putExtra(EXTRA_VIBRATE, vibrate)
            .putExtra(EXTRA_WINDOW_END_MS, windowEndMs)

    fun bootInitIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
            .putExtra(EXTRA_TOKEN, WatchStore.wakeToken(context))
            .putExtra(EXTRA_BOOT_INIT, true)

    internal fun consumeBootInit(): Boolean {
        if (bootInitialized) return false
        bootInitialized = true
        return true
    }

    internal fun isBootAction(action: String?): Boolean = action in setOf(
        Intent.ACTION_BOOT_COMPLETED,
        Intent.ACTION_USER_UNLOCKED,
        ACTION_QUICKBOOT,
    )

    internal fun isTimeOrUpdateAction(action: String?): Boolean = action in setOf(
        Intent.ACTION_MY_PACKAGE_REPLACED,
        Intent.ACTION_TIME_CHANGED,
        Intent.ACTION_TIMEZONE_CHANGED,
    )
}

internal fun Intent.putCourse(name: String?, room: String?, startMs: Long, endMs: Long, week: Int): Intent =
    putExtra(WatchAlarm.COURSE_NAME, name)
        .putExtra(WatchAlarm.COURSE_ROOM, room)
        .putExtra(WatchAlarm.START_MS, startMs)
        .putExtra(WatchAlarm.END_MS, endMs)
        .putExtra(WatchAlarm.WEEK, week)

class WatchAlarmReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        when {
            intent.action == WatchAlarm.ACTION_REMIND -> {
                if (!WatchAlarm.isInternal(context, intent)) return
                val key = intent.getStringExtra(WatchAlarm.COURSE_KEY) ?: return
                if (key == WatchStore.lastNotifiedKey(context)) return
                WatchStore.setLastNotifiedKey(context, key)
                val cfg = WatchStore.loadConfig(context)
                val power = checkNotNull(context.getSystemService(PowerManager::class.java))
                // Briefly kick the screen on; screen-off follows the watch's native sleep timeout.
                power.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "OWCWatch:reminder",
                ).acquire(2000L)
                val name = intent.getStringExtra(WatchAlarm.COURSE_NAME)
                val room = intent.getStringExtra(WatchAlarm.COURSE_ROOM)
                val startMs = intent.getLongExtra(WatchAlarm.START_MS, 0)
                val endMs = intent.getLongExtra(WatchAlarm.END_MS, 0)
                val week = intent.getIntExtra(WatchAlarm.WEEK, 0)
                val windowEndMs = intent.getLongExtra(WatchAlarm.EXTRA_WINDOW_END_MS, 0L)
                    .takeIf { it > 0L }
                    ?: if (cfg.leadMinutes > 0) startMs else startMs + ScheduleEngine.ZERO_LEAD_WINDOW_MINUTES * 60_000L
                val wake = WatchAlarm.wakeIntent(context, cfg.vibrate, windowEndMs).putCourse(name, room, startMs, endMs, week)
                context.startActivity(wake)
                ReminderWindowService.start(context, name, room, startMs, endMs, week, windowEndMs)
                // Also arm the next class immediately (and re-upgrade once interactive in MainActivity).
                WatchAlarm.scheduleNext(context, syncService = false)
            }
            WatchAlarm.isBootAction(intent.action) -> {
                if (WatchStore.loadSchedule(context) == null) {
                    WatchAlarm.scheduleNext(context)
                } else if (WatchAlarm.consumeBootInit()) {
                    // On OW2, ProcessController force-stops background-only boot receivers on first
                    // screen-off (canceling alarms). Starting MainActivity once and returning to
                    // watchface registers exact RTC_WAKEUP (interactive=true) and keeps the app alive.
                    val power = checkNotNull(context.getSystemService(PowerManager::class.java))
                    power.newWakeLock(
                        PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "OWCWatch:boot",
                    ).acquire(2000L)
                    context.startActivity(WatchAlarm.bootInitIntent(context))
                }
            }
            WatchAlarm.isTimeOrUpdateAction(intent.action) -> {
                val power = checkNotNull(context.getSystemService(PowerManager::class.java))
                if (power.isInteractive || WatchStore.loadSchedule(context) == null) {
                    WatchAlarm.scheduleNext(context)
                } else {
                    val pending = goAsync()
                    val wl = power.newWakeLock(
                        PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "OWCWatch:reschedule",
                    )
                    wl.acquire(2500L)
                    val appCtx = context.applicationContext
                    val handler = Handler(Looper.getMainLooper())
                    var attempts = 0
                    val poll = object : Runnable {
                        override fun run() {
                            attempts++
                            if (power.isInteractive || attempts >= 15) {
                                try {
                                    WatchAlarm.scheduleNext(appCtx)
                                } finally {
                                    if (wl.isHeld) wl.release()
                                    pending.finish()
                                }
                            } else {
                                handler.postDelayed(this, 100L)
                            }
                        }
                    }
                    handler.postDelayed(poll, 150L)
                }
            }
        }
    }
}
