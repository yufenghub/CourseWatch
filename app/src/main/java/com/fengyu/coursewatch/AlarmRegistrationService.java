package com.fengyu.coursewatch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;
import java.util.Locale;

/** OPPO watch firmware downgrades wakeup alarms registered while its screen is off. */
public final class AlarmRegistrationService extends Service {
    private final Handler handler = new Handler();
    private PowerManager.WakeLock wakeLock;
    private long deadline;

    static boolean deferIfNeeded(Context context) {
        String maker = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(Locale.ROOT);
        boolean oppoWatch = (maker.contains("oppo") || maker.contains("heytap"))
                && Build.VERSION.SDK_INT <= 28;
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        if (!oppoWatch || power == null || power.isInteractive()) return false;
        try {
            context.startForegroundService(new Intent(context, AlarmRegistrationService.class));
            return true;
        } catch (RuntimeException error) {
            Log.w("CourseWatchAlarm", "Could not prepare wakeup alarms", error);
            return false;
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        String channelId = "course_alarm_registration";
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel channel = new NotificationChannel(channelId, "课表更新", NotificationManager.IMPORTANCE_LOW);
        channel.setSound(null, null);
        channel.enableVibration(false);
        manager.createNotificationChannel(channel);
        startForeground(9878, new Notification.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("正在更新课程提醒").setOnlyAlertOnce(true).build());
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK
                | PowerManager.ACQUIRE_CAUSES_WAKEUP, "CourseWatch:registerAlarms");
        wakeLock.acquire(2500L);
        deadline = android.os.SystemClock.elapsedRealtime() + 2200L;
    }

    private final Runnable register = new Runnable() {
        @Override public void run() {
            PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
            if (power.isInteractive()) {
                AlarmScheduler.rescheduleAll(AlarmRegistrationService.this);
                handler.postDelayed(() -> stopSelf(), 300L);
            } else if (android.os.SystemClock.elapsedRealtime() < deadline) {
                handler.postDelayed(this, 100L);
            } else {
                Log.e("CourseWatchAlarm", "Screen did not wake for alarm registration");
                stopSelf();
            }
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        handler.removeCallbacksAndMessages(null);
        // Let the firmware's SCREEN_ON observer run before registering the alarms.
        handler.postDelayed(register, 300L);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopForeground(true);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
