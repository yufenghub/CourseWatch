package com.fengyu.coursewatch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

public class ReminderReceiver extends BroadcastReceiver {
    public static final String CHANNEL_ID = "course_reminders";
    public static final String SILENT_CHANNEL_ID = "course_reminders_silent";

    /** Shows a Bluetooth test notification without touching the saved schedule. */
    public static void showTest(Context context) {
        createChannel(context);
        boolean wakeScreen = UserSettings.wakeScreen(context);
        Intent open = new Intent(context, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (wakeScreen) open.putExtra("wake_for_reminder", true);
        PendingIntent tap = PendingIntent.getActivity(context, 9876, open,
                PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = new Notification.Builder(context, SILENT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("测试课程")
                .setContentText("测试教室 · 这是一条临时提醒")
                .setStyle(new Notification.BigTextStyle()
                        .bigText("测试教室 · 这是一条临时提醒，不会修改课表"))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setPriority(Notification.PRIORITY_HIGH);
        if (wakeScreen) builder.setFullScreenIntent(tap, true);
        NotificationManager manager = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(9876, builder.build());
        if (UserSettings.vibrate(context)) {
            Vibrator vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator != null && vibrator.hasVibrator()) {
                long[] pattern = {0, 280, 130, 380, 130, 280};
                if (Build.VERSION.SDK_INT >= 26) {
                    vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
                } else {
                    vibrator.vibrate(pattern, -1);
                }
            }
        }
        if (wakeScreen) {
            Intent window = new Intent(context, ReminderWindowService.class);
            window.putExtra(ReminderWindowService.EXTRA_UNTIL,
                    System.currentTimeMillis() + 5000L);
            context.startService(window);
            try {
                PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    PowerManager.WakeLock lock = pm.newWakeLock(
                            PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                            "CourseWatch:testReminder");
                    lock.acquire(5000L);
                }
                context.startActivity(open);
            } catch (Exception ignored) {}
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        int id = intent.getIntExtra("course_id", -1);
        Course course = CourseStore.find(context, id);
        if (course == null) return;
        long classStart = intent.getLongExtra("class_start_at", 0L);
        if (AlarmScheduler.hasReminded(context, id, classStart)) {
            AlarmScheduler.scheduleNext(context, course, false);
            return;
        }
        AlarmScheduler.recordReminder(context, id, classStart);

        createChannel(context);

        Intent open = new Intent(context, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        boolean wakeScreen = UserSettings.wakeScreen(context);
        if (wakeScreen) open.putExtra("wake_for_reminder", true);
        PendingIntent contentIntent = PendingIntent.getActivity(
                context,
                id,
                open,
                PendingIntent.FLAG_UPDATE_CURRENT
        );

        int minutes = ScheduleUtils.reminderMinutes(context);
        String title = course.name;
        String room = course.room == null || course.room.trim().isEmpty() ? "地点未填写" : course.room;
        String text = room + " · " + (minutes <= 0 ? "现在上课" : minutes + "分钟后上课")
                + " · " + course.startTime + "–" + course.endTime;

        Notification.Builder builder = new Notification.Builder(context,
                UserSettings.vibrate(context) ? CHANNEL_ID : SILENT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setPriority(Notification.PRIORITY_HIGH)
                .setDefaults(0);
        if (wakeScreen) builder.setFullScreenIntent(contentIntent, true);
        Notification notification = builder.build();

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(id, notification);

        if (wakeScreen) {
            Intent window = new Intent(context, ReminderWindowService.class);
            window.putExtra(ReminderWindowService.EXTRA_UNTIL,
                    intent.getLongExtra("class_start_at", System.currentTimeMillis()));
            context.startService(window);
            try {
                PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    PowerManager.WakeLock lock = pm.newWakeLock(
                            PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                            "CourseWatch:classReminder");
                    lock.acquire(5000L);
                }
                context.startActivity(open);
            } catch (Exception ignored) {}
        }

        // The current occurrence has fired; schedule the next one without catch-up
        // so the same lesson cannot immediately notify twice.
        AlarmScheduler.scheduleNext(context, course, false);
    }

    public static void createChannel(Context context) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "课程提醒",
                NotificationManager.IMPORTANCE_HIGH
        );
        channel.setDescription("上课前显示课程名称、地点和时间");
        channel.enableVibration(true);
        channel.setVibrationPattern(new long[]{0, 250, 120, 350});
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .build();
        channel.setSound(null, attrs); // vibration-first; user can change channel behavior in system settings
        nm.createNotificationChannel(channel);

        NotificationChannel silent = new NotificationChannel(
                SILENT_CHANNEL_ID, "课程提醒（无震动）", NotificationManager.IMPORTANCE_HIGH);
        silent.setDescription("关闭应用内震动选项时使用");
        silent.enableVibration(false);
        silent.setSound(null, attrs);
        nm.createNotificationChannel(silent);
    }
}
