package com.fengyu.coursewatch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

/** Brings the schedule forward on screen-on only until the reminded class starts. */
public final class ReminderWindowService extends Service {
    private static final String TAG = "CourseWatchWindow";
    private static final String CHANNEL = "course_reminder_window";
    public static final String ACTION_STOP = "com.fengyu.coursewatch.STOP_REMINDER_WINDOW";
    public static final String EXTRA_UNTIL = "until";

    public static void start(Context context, long until) {
        Intent intent = new Intent(context, ReminderWindowService.class);
        intent.putExtra(EXTRA_UNTIL, until);
        try {
            context.startForegroundService(intent);
        } catch (RuntimeException error) {
            Log.w(TAG, "Could not start reminder window", error);
        }
    }
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long activeUntil;
    private boolean screenWasOff;
    private final Runnable finish = this::stopSelf;
    private final BroadcastReceiver screenOn = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                screenWasOff = true;
                return;
            }
            if (!screenWasOff || !Intent.ACTION_SCREEN_ON.equals(intent.getAction())) return;
            screenWasOff = false;
            // onCreate may run before onStartCommand supplies the deadline.
            if (activeUntil == 0L) return;
            if (System.currentTimeMillis() >= activeUntil) {
                stopSelf();
                return;
            }
            Intent open = new Intent(context, MainActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            open.putExtra("wake_for_reminder", true);
            try {
                context.startActivity(open);
                Log.i(TAG, "Opened schedule on " + intent.getAction());
            } catch (RuntimeException error) {
                Log.w(TAG, "Could not open schedule on screen-on", error);
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL,
                    "提醒期间亮屏显示", NotificationManager.IMPORTANCE_LOW);
            channel.setSound(null, null);
            channel.enableVibration(false);
            manager.createNotificationChannel(channel);
        }
        IntentFilter screenEvents = new IntentFilter(Intent.ACTION_SCREEN_ON);
        screenEvents.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(screenOn, screenEvents);
        Notification notice = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("课程提醒进行中")
                .setContentText("开课前亮屏将显示课表")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
        startForeground(9877, notice);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            Log.i(TAG, "Stopped by user");
            stopSelf();
            return START_NOT_STICKY;
        }
        long until = intent == null ? 0L : intent.getLongExtra(EXTRA_UNTIL, 0L);
        activeUntil = Math.max(activeUntil, until);
        Log.i(TAG, "Active until " + activeUntil);
        handler.removeCallbacks(finish);
        long remaining = activeUntil - System.currentTimeMillis();
        if (remaining <= 0) stopSelf();
        else handler.postDelayed(finish, remaining);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        Log.i(TAG, "Service destroyed");
        handler.removeCallbacks(finish);
        unregisterReceiver(screenOn);
        stopForeground(true);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
