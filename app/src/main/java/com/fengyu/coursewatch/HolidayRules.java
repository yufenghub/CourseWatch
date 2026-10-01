package com.fengyu.coursewatch;

import android.content.Context;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

/** Dates received with the phone schedule. School-specific make-up days remain unchanged. */
public final class HolidayRules {
    private static String cachedDates;
    private static final Set<String> offDates = new HashSet<>();
    private HolidayRules() {}

    public static void save(Context context, boolean enabled, String dates) {
        CourseStore.prefs(context).edit()
                .putBoolean("skip_holidays", enabled)
                .putString("holiday_off_dates", dates == null ? "" : dates)
                .apply();
    }

    public static synchronized boolean isOffDay(Context context, LocalDate date) {
        if (UserSettings.holidayReminders(context)) return false;
        String csv = CourseStore.prefs(context).getString("holiday_off_dates", "");
        if (csv == null || csv.isEmpty()) return false;
        if (!csv.equals(cachedDates)) {
            offDates.clear();
            for (String item : csv.split(",")) offDates.add(item.trim());
            cachedDates = csv;
        }
        return offDates.contains(date.toString());
    }
}
