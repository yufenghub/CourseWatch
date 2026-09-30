package com.fengyu.coursewatch;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.List;

/**
 * Runtime access layer. Course data itself is stored in schedule.md.
 */
public final class CourseStore {
    private static final String PREF = "course_watch";

    private CourseStore() {}

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static List<Course> load(Context context) {
        return ScheduleFileStore.load(context).courses;
    }

    public static Course find(Context context, int id) {
        for (Course c : load(context)) {
            if (c.id == id) return c;
        }
        return null;
    }
}
