package com.fengyu.coursewatch;

import android.content.Context;

/** User choices are kept separate from the defaults inside schedule.md. */
public final class UserSettings {
    private static final String REMINDER_OVERRIDE = "reminder_override_minutes";
    private static final String VIBRATE = "reminder_vibrate";
    private static final String WAKE = "reminder_wake_screen";

    private UserSettings() {}

    public static int reminderMinutes(Context context) {
        int override = CourseStore.prefs(context).getInt(REMINDER_OVERRIDE, -1);
        return override >= 0 ? override : CourseStore.prefs(context).getInt("reminder_minutes", 10);
    }

    public static void setReminderMinutes(Context context, int minutes) {
        CourseStore.prefs(context).edit().putInt(REMINDER_OVERRIDE, Math.max(0, Math.min(180, minutes))).apply();
        AlarmScheduler.rescheduleAll(context);
    }

    public static boolean vibrate(Context context) {
        return CourseStore.prefs(context).getBoolean(VIBRATE, true);
    }

    public static void setVibrate(Context context, boolean enabled) {
        CourseStore.prefs(context).edit().putBoolean(VIBRATE, enabled).apply();
    }

    public static boolean wakeScreen(Context context) {
        return CourseStore.prefs(context).getBoolean(WAKE, false);
    }

    public static void setWakeScreen(Context context, boolean enabled) {
        CourseStore.prefs(context).edit().putBoolean(WAKE, enabled).apply();
    }
}
