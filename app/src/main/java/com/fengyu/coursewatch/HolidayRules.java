package com.fengyu.coursewatch;

import android.content.Context;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

/** Dates received with the phone schedule. School-specific make-up days remain unchanged. */
public final class HolidayRules {
    private HolidayRules() {}

    public static void save(Context context, boolean enabled, String dates) {
        CourseStore.prefs(context).edit()
                .putBoolean("skip_holidays", enabled)
                .putString("holiday_off_dates", dates == null ? "" : dates)
                .apply();
    }

    public static boolean isOffDay(Context context, LocalDate date) {
        if (!CourseStore.prefs(context).getBoolean("skip_holidays", false)) return false;
        String csv = CourseStore.prefs(context).getString("holiday_off_dates", "");
        if (csv == null || csv.isEmpty()) return false;
        String target = date.toString();
        for (String item : csv.split(",")) {
            if (target.equals(item.trim())) return true;
        }
        return false;
    }
}
