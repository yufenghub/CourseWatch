package com.fengyu.coursewatch;

import android.app.Instrumentation;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.KeyEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Set;

/** Actual importer -> system alarm -> sleeping watch -> reminder, with data restored in finally. */
public final class ReminderCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Context context = getTargetContext();
        Bundle result = new Bundle();
        File schedule = ScheduleFileStore.file(context);
        File backup = new File(schedule.getParentFile(), "schedule.backup.md");
        File incoming = new File(context.getCacheDir(), "reminder-check.md");
        byte[] original = null, originalBackup = null;
        Map<String, ?> saved = null;
        int testId = -1;
        try {
            original = Files.readAllBytes(schedule.toPath());
            if (backup.exists()) originalBackup = Files.readAllBytes(backup.toPath());
            saved = CourseStore.prefs(context).getAll();
            key(KeyEvent.KEYCODE_SLEEP);
            ScheduleFileStore.invalidate();
            check(ScheduleFileStore.load(context) == ScheduleFileStore.load(context), "Snapshot not cached");

            ZonedDateTime now = ZonedDateTime.now();
            ZonedDateTime start = now.plusMinutes(2).truncatedTo(ChronoUnit.MINUTES);
            if (start.minusMinutes(1).isBefore(now.plusSeconds(20))) start = start.plusMinutes(1);
            String monday = ScheduleUtils.defaultMonday();
            String text = "---\nsemester_start: " + monday + "\nreminder_minutes: 1\n"
                    + "skip_holidays: true\nholiday_off_dates: " + now.toLocalDate() + "\n---\n"
                    + "| 课程 | 地点 | 教师 | 星期 | 开始 | 结束 | 周次 |\n"
                    + "| --- | --- | --- | --- | --- | --- | --- |\n"
                    + "| 提醒验证临时课程 | 验证教室 | | " + now.getDayOfWeek().getValue() + " | "
                    + start.format(ScheduleUtils.TIME_FMT) + " | "
                    + start.plusMinutes(45).format(ScheduleUtils.TIME_FMT) + " | 1 |\n";
            UserSettings.setReminderMinutes(context, 30);
            UserSettings.setHolidayReminders(context, true);
            apply(context, incoming, text);
            check(UserSettings.reminderMinutes(context) == 1, "Phone reminder not synchronized");
            check(!UserSettings.holidayReminders(context), "Phone holiday setting not synchronized");
            check(HolidayRules.isOffDay(context, now.toLocalDate()), "Imported holiday not skipped");
            UserSettings.setHolidayReminders(context, true);
            check(!HolidayRules.isOffDay(context, now.toLocalDate()), "Manual holiday switch failed");
            UserSettings.setHolidayReminders(context, false);

            // A second import must replace the manual watch override with the phone choice.
            apply(context, incoming, text.replace("skip_holidays: true", "skip_holidays: false"));
            check(UserSettings.holidayReminders(context), "Second import kept stale holiday override");
            UserSettings.setWakeScreen(context, true);
            SystemClock.sleep(1600L);
            Course test = CourseStore.load(context).get(0);
            testId = test.id;
            long startAt = start.toInstant().toEpochMilli();
            result.putString("scheduled_at", start.minusMinutes(1).toString());
            Bundle progress = new Bundle();
            progress.putString("status", "Waiting for imported course alarm with screen asleep");
            progress.putLong("trigger", startAt - 60_000L);
            sendStatus(1, progress);

            key(KeyEvent.KEYCODE_HOME);
            key(KeyEvent.KEYCODE_SLEEP);
            SystemClock.sleep(1200);
            PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            check(!power.isInteractive(), "Screen did not go to sleep");
            long deadline = SystemClock.elapsedRealtime() + Math.max(0,
                    startAt - 60_000L - System.currentTimeMillis()) + 20_000L;
            while (!AlarmScheduler.hasReminded(context, testId, startAt)
                    && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(200);
            check(AlarmScheduler.hasReminded(context, testId, startAt), "Imported alarm did not fire");
            SystemClock.sleep(800);
            check(power.isInteractive(), "Alarm delivered but screen did not wake");
            NotificationManager notifications = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            boolean found = false;
            for (android.service.notification.StatusBarNotification notice : notifications.getActiveNotifications()) {
                if (notice.getId() == testId) found = true;
            }
            check(found, "Course notification missing");
            result.putString("result", "PASS: imported settings, holiday toggle, cached parsing, sleeping-screen alarm and notification");
        } catch (Throwable error) {
            result.putString("error", error.toString());
        } finally {
            try {
                context.stopService(new Intent(context, ReminderWindowService.class));
                context.stopService(new Intent(context, AlarmRegistrationService.class));
                if (testId != -1) {
                    AlarmScheduler.cancel(context, testId);
                    ((NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(testId);
                }
                if (original != null) Files.write(schedule.toPath(), original);
                if (originalBackup != null) Files.write(backup.toPath(), originalBackup);
                else if (original != null) backup.delete();
                if (saved != null) restore(CourseStore.prefs(context), saved);
                ScheduleFileStore.invalidate();
                ScheduleFileStore.load(context);
                AlarmScheduler.rescheduleAll(context);
                incoming.delete();
                context.startActivity(new Intent(context, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                result.putBoolean("original_restored", original != null
                        && java.util.Arrays.equals(original, Files.readAllBytes(schedule.toPath())));
            } catch (Throwable error) { result.putString("restore_error", error.toString()); }
        }
        finish(result.containsKey("error") || result.containsKey("restore_error") ? 0 : -1, result);
    }

    private static void apply(Context context, File incoming, String text) throws Exception {
        Files.write(incoming.toPath(), text.getBytes(StandardCharsets.UTF_8));
        ScheduleImporter.ValidationResult parsed = ScheduleImporter.validateAndParse(incoming);
        check(parsed.isValid, "Test schedule invalid");
        ScheduleImporter.apply(context, incoming, parsed);
    }

    private void key(int code) {
        long now = SystemClock.uptimeMillis();
        getUiAutomation().injectInputEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0), true);
        getUiAutomation().injectInputEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0), true);
        SystemClock.sleep(300);
    }

    private static void check(boolean okay, String message) { if (!okay) throw new AssertionError(message); }

    @SuppressWarnings("unchecked")
    private static void restore(SharedPreferences preferences, Map<String, ?> values) {
        SharedPreferences.Editor editor = preferences.edit().clear();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            String key = entry.getKey(); Object value = entry.getValue();
            if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof Set) editor.putStringSet(key, (Set<String>) value);
        }
        check(editor.commit(), "Could not restore settings");
    }
}
