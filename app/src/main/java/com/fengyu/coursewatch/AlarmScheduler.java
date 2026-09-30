package com.fengyu.coursewatch;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.Set;

public final class AlarmScheduler {
    private static final String KEY_SCHEDULED_IDS = "scheduled_alarm_ids";
    private static final String KEY_NOTIFIED_START = "notified_class_start_";

    private AlarmScheduler() {}

    public static void rescheduleAll(Context context) {
        // First cancel every alarm that belonged to the previous version of schedule.md.
        String old = CourseStore.prefs(context).getString(KEY_SCHEDULED_IDS, "");
        if (old != null && !old.trim().isEmpty()) {
            for (String s : old.split(",")) {
                try { cancel(context, Integer.parseInt(s.trim())); } catch (Exception ignored) {}
            }
        }

        Set<Integer> current = new HashSet<>();
        for (Course c : CourseStore.load(context)) {
            current.add(c.id);
            scheduleNext(context, c, true);
        }

        StringBuilder sb = new StringBuilder();
        for (int id : current) {
            if (sb.length() > 0) sb.append(',');
            sb.append(id);
        }
        CourseStore.prefs(context).edit().putString(KEY_SCHEDULED_IDS, sb.toString()).apply();
    }

    public static void scheduleNext(Context context, Course course, boolean allowCatchUp) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        ZonedDateTime now = ZonedDateTime.now();
        int reminder = ScheduleUtils.reminderMinutes(context);
        ZonedDateTime selected = null;
        ZonedDateTime selectedClassStart = null;

        for (int week : ScheduleUtils.parseWeeks(course.weeks)) {
            try {
                ZonedDateTime start = ScheduleUtils.classStart(context, course, week);
                if (HolidayRules.isOffDay(context, start.toLocalDate())) continue;
                if (hasReminded(context, course.id, start.toInstant().toEpochMilli())) continue;
                ZonedDateTime trigger = start.minusMinutes(reminder);

                if (trigger.isAfter(now.plusSeconds(20))) {
                    selected = trigger;
                    selectedClassStart = start;
                    break;
                }

                if (allowCatchUp && start.isAfter(now) && !trigger.isAfter(now)) {
                    selected = now.plusSeconds(3);
                    selectedClassStart = start;
                    break;
                }
            } catch (Exception ignored) {}
        }

        if (selected == null) return;

        Intent intent = new Intent(context, ReminderReceiver.class);
        intent.putExtra("course_id", course.id);
        intent.putExtra("class_start_at", selectedClassStart.toInstant().toEpochMilli());
        PendingIntent pi = PendingIntent.getBroadcast(
                context,
                course.id,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT
        );

        am.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                selected.toInstant().toEpochMilli(),
                pi
        );
    }

    public static void cancel(Context context, int courseId) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent intent = new Intent(context, ReminderReceiver.class);
        PendingIntent pi = PendingIntent.getBroadcast(
                context,
                courseId,
                intent,
                PendingIntent.FLAG_NO_CREATE
        );
        if (pi != null) {
            am.cancel(pi);
            pi.cancel();
        }
    }

    public static boolean hasReminded(Context context, int courseId, long classStart) {
        return classStart > 0 && CourseStore.prefs(context)
                .getLong(KEY_NOTIFIED_START + courseId, 0L) == classStart;
    }

    public static void recordReminder(Context context, int courseId, long classStart) {
        if (classStart > 0) CourseStore.prefs(context).edit()
                .putLong(KEY_NOTIFIED_START + courseId, classStart).apply();
    }
}
