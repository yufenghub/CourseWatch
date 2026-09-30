package com.fengyu.coursewatch;

import android.content.Context;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class ScheduleUtils {
    public static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    public static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    public static class Occurrence {
        public final Course course;
        public final ZonedDateTime start;
        public final ZonedDateTime end;
        public final boolean isOngoing;
        public final int week;

        public Occurrence(Course course, ZonedDateTime start, ZonedDateTime end) {
            this(course, start, end, false, -1);
        }

        public Occurrence(Course course, ZonedDateTime start, ZonedDateTime end, boolean isOngoing, int week) {
            this.course = course;
            this.start = start;
            this.end = end;
            this.isOngoing = isOngoing;
            this.week = week;
        }

        public boolean isFinished(ZonedDateTime now) {
            return !now.isBefore(end);
        }

        public boolean isUpcoming(ZonedDateTime now) {
            return now.isBefore(start);
        }
    }

    public static class ScheduleStatus {
        public final Occurrence current; // Ongoing course right now
        public final Occurrence next;    // Next course starting after now
        public final Occurrence hero;    // Either current if ongoing, else next
        public final int currentWeek;
        public final List<Occurrence> todayCourses;

        public ScheduleStatus(Occurrence current, Occurrence next, int currentWeek, List<Occurrence> todayCourses) {
            this.current = current;
            this.next = next;
            this.hero = current != null ? current : next;
            this.currentWeek = currentWeek;
            this.todayCourses = todayCourses != null ? todayCourses : Collections.emptyList();
        }
    }

    private ScheduleUtils() {}

    public static LocalDate semesterStart(Context context) {
        String raw = CourseStore.prefs(context).getString("semester_start", defaultMonday());
        try {
            return LocalDate.parse(raw, DATE_FMT);
        } catch (DateTimeParseException e) {
            return LocalDate.parse(defaultMonday(), DATE_FMT);
        }
    }

    public static String defaultMonday() {
        LocalDate now = LocalDate.now();
        return now.minusDays(now.getDayOfWeek().getValue() - 1L).format(DATE_FMT);
    }

    public static int reminderMinutes(Context context) {
        return UserSettings.reminderMinutes(context);
    }

    public static int currentWeek(Context context, LocalDate date) {
        LocalDate start = semesterStart(context);
        if (date.isBefore(start)) return 0;
        long days = ChronoUnit.DAYS.between(start, date);
        return (int) (days / 7L) + 1;
    }

    public static boolean isCourseOnDate(Context context, Course c, LocalDate date) {
        if (HolidayRules.isOffDay(context, date)) return false;
        int week = currentWeek(context, date);
        return week > 0 && c.weekday == date.getDayOfWeek().getValue()
                && parseWeeks(c.weeks).contains(week);
    }

    public static List<Integer> parseWeeks(String input) {
        if (input == null) return Collections.emptyList();
        String s = input.replace("，", ",")
                .replace("－", "-")
                .replace("—", "-")
                .replace("～", "-")
                .replace("~", "-")
                .replace("至", "-")
                .replace("（", "(")
                .replace("）", ")")
                .replace("周", "")
                .replace(" ", "");
        List<Integer> result = new ArrayList<>();
        for (String part : s.split(",")) {
            if (part.isEmpty()) continue;
            boolean oddOnly = part.contains("单") || part.toLowerCase(Locale.ROOT).contains("odd");
            boolean evenOnly = part.contains("双") || part.toLowerCase(Locale.ROOT).contains("even");
            String cleanPart = part.replace("单", "").replace("双", "")
                    .replace("odd", "").replace("even", "")
                    .replace("(", "").replace(")", "").trim();
            if (cleanPart.isEmpty()) continue;
            try {
                if (cleanPart.contains("-")) {
                    String[] ends = cleanPart.split("-");
                    if (ends.length != 2) continue;
                    int a = Integer.parseInt(ends[0].trim());
                    int b = Integer.parseInt(ends[1].trim());
                    int lo = Math.max(1, Math.min(a, b));
                    int hi = Math.min(60, Math.max(a, b));
                    for (int i = lo; i <= hi; i++) {
                        if (oddOnly && i % 2 == 0) continue;
                        if (evenOnly && i % 2 != 0) continue;
                        if (!result.contains(i)) result.add(i);
                    }
                } else {
                    int w = Integer.parseInt(cleanPart);
                    if (w >= 1 && w <= 60) {
                        if (oddOnly && w % 2 == 0) continue;
                        if (evenOnly && w % 2 != 0) continue;
                        if (!result.contains(w)) result.add(w);
                    }
                }
            } catch (NumberFormatException ignored) {
            }
        }
        Collections.sort(result);
        return result;
    }

    public static ZonedDateTime classStart(Context context, Course c, int week) {
        LocalDate date = semesterStart(context)
                .plusWeeks(week - 1L)
                .plusDays(c.weekday - 1L);
        LocalTime time = LocalTime.parse(c.startTime, TIME_FMT);
        return LocalDateTime.of(date, time).atZone(ZoneId.systemDefault());
    }

    public static ZonedDateTime classEnd(Context context, Course c, int week) {
        LocalDate date = semesterStart(context)
                .plusWeeks(week - 1L)
                .plusDays(c.weekday - 1L);
        LocalTime time = LocalTime.parse(c.endTime, TIME_FMT);
        return LocalDateTime.of(date, time).atZone(ZoneId.systemDefault());
    }

    /**
     * Backward-compatible helper: returns ongoing course if one is active, otherwise next upcoming.
     */
    public static Occurrence nextCourse(Context context) {
        ScheduleStatus status = getScheduleStatus(context);
        return status.hero;
    }

    public static ScheduleStatus getScheduleStatus(Context context) {
        ZonedDateTime now = ZonedDateTime.now();
        LocalDate today = now.toLocalDate();
        int currentWeek = currentWeek(context, today);

        Occurrence ongoing = null;
        Occurrence next = null;

        List<Course> courses = CourseStore.load(context);

        // Check for ongoing or upcoming in all courses
        for (Course c : courses) {
            for (int week : parseWeeks(c.weeks)) {
                try {
                    ZonedDateTime start = classStart(context, c, week);
                    ZonedDateTime end = classEnd(context, c, week);
                    if (HolidayRules.isOffDay(context, start.toLocalDate())) continue;

                    // Ongoing check: now is between start and end
                    if (!now.isBefore(start) && now.isBefore(end)) {
                        if (ongoing == null || start.isBefore(ongoing.start)) {
                            ongoing = new Occurrence(c, start, end, true, week);
                        }
                    }
                    // Upcoming check: start is strictly in the future
                    else if (start.isAfter(now)) {
                        if (next == null || start.isBefore(next.start)) {
                            next = new Occurrence(c, start, end, false, week);
                        }
                    }
                } catch (DateTimeParseException ignored) {
                }
            }
        }

        List<Occurrence> todayList = coursesForDate(context, today);
        return new ScheduleStatus(ongoing, next, currentWeek, todayList);
    }

    public static List<Occurrence> today(Context context) {
        return coursesForDate(context, LocalDate.now());
    }

    public static List<Occurrence> coursesForDate(Context context, LocalDate date) {
        int week = currentWeek(context, date);
        List<Occurrence> list = new ArrayList<>();
        if (week <= 0) return list;

        ZonedDateTime now = ZonedDateTime.now();
        for (Course c : CourseStore.load(context)) {
            if (!isCourseOnDate(context, c, date)) continue;
            try {
                ZonedDateTime start = classStart(context, c, week);
                ZonedDateTime end = classEnd(context, c, week);
                boolean ongoing = !now.isBefore(start) && now.isBefore(end);
                list.add(new Occurrence(c, start, end, ongoing, week));
            } catch (DateTimeParseException ignored) {
            }
        }
        list.sort((a, b) -> a.start.compareTo(b.start));
        return list;
    }

    public static String weekdayName(int day) {
        String[] names = {"一", "二", "三", "四", "五", "六", "日"};
        return day >= 1 && day <= 7 ? names[day - 1] : "?";
    }

    public static boolean validTime(String s) {
        try {
            LocalTime.parse(s, TIME_FMT);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean validDate(String s) {
        try {
            LocalDate.parse(s, DATE_FMT);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
