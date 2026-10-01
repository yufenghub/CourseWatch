package com.fengyu.coursewatch;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Markdown & JSON schedule storage.
 *
 * The schedule lives in the app-specific external files directory:
 * /sdcard/Android/data/com.fengyu.coursewatch/files/schedule.md
 *
 * This means no storage permission is required, while ADB can still pull/push it.
 */
public final class ScheduleFileStore {
    public static final String FILE_NAME = "schedule.md";
    private static final int DEFAULT_REMINDER = 10;
    private static Snapshot cached;
    private static String cachedPath;
    private static long cachedLength;

    public static synchronized void invalidate() { cached = null; }

    private static Snapshot remember(File file, Snapshot snapshot) {
        cachedPath = file.getAbsolutePath();
        cachedLength = file.length();
        cached = snapshot;
        return snapshot;
    }

    public static final class Snapshot {
        public final List<Course> courses;
        public final String semesterStart;
        public final int reminderMinutes;
        public final long modifiedAt;

        Snapshot(List<Course> courses, String semesterStart, int reminderMinutes, long modifiedAt) {
            this.courses = courses;
            this.semesterStart = semesterStart;
            this.reminderMinutes = reminderMinutes;
            this.modifiedAt = modifiedAt;
        }
    }

    private ScheduleFileStore() {}

    public static File file(Context context) {
        File dir = context.getExternalFilesDir(null);
        if (dir == null) dir = context.getFilesDir();
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, FILE_NAME);
    }

    public static void ensureExists(Context context) {
        File f = file(context);
        if (f.exists()) return;
        String monday = ScheduleUtils.defaultMonday();
        String template = "---\n"
                + "semester_start: " + monday + "\n"
                + "reminder_minutes: 10\n"
                + "---\n\n"
                + "# CourseWatch 课表\n\n"
                + "| 课程 | 地点 | 教师 | 星期 | 开始 | 结束 | 周次 |\n"
                + "| --- | --- | --- | --- | --- | --- | --- |\n";
        writeText(f, template);
    }

    public static synchronized Snapshot load(Context context) {
        ensureExists(context);
        File f = file(context);
        if (cached != null && f.getAbsolutePath().equals(cachedPath)
                && f.lastModified() == cached.modifiedAt && f.length() == cachedLength) return cached;
        String semesterStart = ScheduleUtils.defaultMonday();
        int reminder = DEFAULT_REMINDER;
        boolean skipHolidays = false;
        String holidayOffDates = "";
        List<Course> courses = new ArrayList<>();

        StringBuilder fullText = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                fullText.append(line).append('\n');
            }
        } catch (Exception ignored) {}

        String content = fullText.toString().trim();
        // Check if content is JSON format
        if (content.startsWith("{") || content.startsWith("[")) {
            Snapshot jsonSnap = parseJsonContent(context, content, f.lastModified());
            if (jsonSnap != null) {
                CourseStore.prefs(context).edit()
                        .putString("semester_start", jsonSnap.semesterStart)
                        .putInt("reminder_minutes", jsonSnap.reminderMinutes)
                        .apply();
                return remember(f, jsonSnap);
            }
        }

        // Markdown parser
        try (BufferedReader reader = new BufferedReader(new StringReader(content))) {
            String line;
            boolean inFrontMatter = false;
            boolean frontMatterSeen = false;
            int row = 0;

            // Column index mapping (-1 means not mapped)
            int colName = 0;
            int colRoom = 1;
            int colTeacher = -1;
            int colWeekday = 2;
            int colStart = 3;
            int colEnd = 4;
            int colWeeks = 5;
            boolean headerMapped = false;

            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.equals("---")) {
                    if (!frontMatterSeen) {
                        frontMatterSeen = true;
                        inFrontMatter = true;
                    } else if (inFrontMatter) {
                        inFrontMatter = false;
                    }
                    continue;
                }

                if (inFrontMatter) {
                    int colon = trimmed.indexOf(':');
                    if (colon > 0) {
                        String key = trimmed.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                        String value = trimmed.substring(colon + 1).trim();
                        if (key.equals("semester_start") && ScheduleUtils.validDate(value)) {
                            semesterStart = value;
                        } else if (key.equals("reminder_minutes")) {
                            try {
                                reminder = Math.max(0, Math.min(180, Integer.parseInt(value)));
                            } catch (NumberFormatException ignored) {}
                        } else if (key.equals("skip_holidays")) {
                            skipHolidays = Boolean.parseBoolean(value);
                        } else if (key.equals("holiday_off_dates")) {
                            holidayOffDates = value;
                        }
                    }
                    continue;
                }

                // Match table lines (with or without edge pipes)
                if (!trimmed.contains("|")) continue;
                String tableLine = trimmed;
                if (tableLine.startsWith("|")) tableLine = tableLine.substring(1);
                if (tableLine.endsWith("|")) tableLine = tableLine.substring(0, tableLine.length() - 1);

                String[] rawCols = tableLine.split("(?<!\\\\)\\|", -1);
                if (rawCols.length < 4) continue;
                String[] cols = new String[rawCols.length];
                for (int i = 0; i < rawCols.length; i++) cols[i] = rawCols[i].trim();

                if (isSeparator(cols)) continue;

                // Check if this is the table header row
                if (!headerMapped && isHeaderCandidate(cols)) {
                    // Dynamically map columns
                    colName = -1; colRoom = -1; colTeacher = -1;
                    colWeekday = -1; colStart = -1; colEnd = -1; colWeeks = -1;

                    for (int i = 0; i < cols.length; i++) {
                        String c = cols[i].toLowerCase(Locale.ROOT).replace(" ", "");
                        if (c.equals("课程") || c.equals("课程名称") || c.equals("科目") || c.equals("课名") || c.equals("course") || c.equals("name")) {
                            colName = i;
                        } else if (c.equals("地点") || c.equals("教室") || c.equals("上课地点") || c.equals("room") || c.equals("location")) {
                            colRoom = i;
                        } else if (c.equals("教师") || c.equals("老师") || c.equals("任课教师") || c.equals("teacher") || c.equals("prof")) {
                            colTeacher = i;
                        } else if (c.equals("星期") || c.equals("周几") || c.equals("星期几") || c.equals("weekday") || c.equals("day")) {
                            colWeekday = i;
                        } else if (c.equals("开始") || c.equals("开始时间") || c.equals("上课") || c.equals("start") || c.equals("start_time")) {
                            colStart = i;
                        } else if (c.equals("结束") || c.equals("结束时间") || c.equals("下课") || c.equals("end") || c.equals("end_time")) {
                            colEnd = i;
                        } else if (c.equals("周次") || c.equals("周数") || c.equals("上课周") || c.equals("weeks") || c.equals("week")) {
                            colWeeks = i;
                        }
                    }

                    // Fallback defaults if essential columns weren't recognized
                    if (colName == -1) colName = 0;
                    if (colRoom == -1) colRoom = 1;
                    if (colWeekday == -1) colWeekday = 2;
                    if (colStart == -1) colStart = 3;
                    if (colEnd == -1) colEnd = 4;
                    if (colWeeks == -1) colWeeks = cols.length > 5 ? 5 : -1;

                    headerMapped = true;
                    continue;
                }

                // If not header, extract course data
                String name = getCol(cols, colName);
                if (name.isEmpty() || isHeaderCandidate(cols)) continue;

                String room = getCol(cols, colRoom);
                String teacher = colTeacher >= 0 ? getCol(cols, colTeacher) : "";
                String weekdayRaw = getCol(cols, colWeekday);
                int weekday = parseWeekday(weekdayRaw);
                if (weekday < 1 || weekday > 7) continue;

                String startTime = normalizeTime(getCol(cols, colStart));
                String endTime = normalizeTime(getCol(cols, colEnd));
                if (!ScheduleUtils.validTime(startTime) || !ScheduleUtils.validTime(endTime)) continue;

                String weeks = colWeeks >= 0 ? getCol(cols, colWeeks) : "1-20";
                if (ScheduleUtils.parseWeeks(weeks).isEmpty()) weeks = "1-20";

                Course c = new Course();
                c.name = unescapeCell(name);
                c.room = unescapeCell(room);
                c.teacher = unescapeCell(teacher);
                c.weekday = weekday;
                c.startTime = startTime;
                c.endTime = endTime;
                c.weeks = weeks;
                c.id = stableId(c, row++);
                courses.add(c);
            }
        } catch (Exception ignored) {
        }

        courses.sort(Comparator.comparingInt((Course c) -> c.weekday)
                .thenComparing(c -> c.startTime)
                .thenComparing(c -> c.name));

        CourseStore.prefs(context).edit()
                .putString("semester_start", semesterStart)
                .putInt("reminder_minutes", reminder)
                .apply();
        HolidayRules.save(context, skipHolidays, holidayOffDates);

        return remember(f, new Snapshot(courses, semesterStart, reminder, f.lastModified()));
    }

    private static Snapshot parseJsonContent(Context context, String jsonText, long modifiedAt) {
        try {
            String semStart = ScheduleUtils.defaultMonday();
            int reminder = DEFAULT_REMINDER;
            List<Course> list = new ArrayList<>();

            JSONArray array;
            if (jsonText.startsWith("[")) {
                array = new JSONArray(jsonText);
            } else {
                JSONObject obj = new JSONObject(jsonText);
                if (obj.has("semester_start") && ScheduleUtils.validDate(obj.getString("semester_start"))) {
                    semStart = obj.getString("semester_start");
                }
                if (obj.has("reminder_minutes")) {
                    reminder = Math.max(0, Math.min(180, obj.getInt("reminder_minutes")));
                }
                JSONArray offDates = obj.optJSONArray("holiday_off_dates");
                StringBuilder dates = new StringBuilder();
                if (offDates != null) for (int i = 0; i < offDates.length(); i++) {
                    if (dates.length() > 0) dates.append(',');
                    dates.append(offDates.optString(i));
                }
                HolidayRules.save(context, obj.optBoolean("skip_holidays", false), dates.toString());
                array = obj.optJSONArray("courses");
                if (array == null) array = new JSONArray();
            }

            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                Course c = Course.fromJson(item);
                if (c.id <= 0) c.id = stableId(c, i);
                list.add(c);
            }

            return new Snapshot(list, semStart, reminder, modifiedAt);
        } catch (Exception e) {
            return null;
        }
    }

    private static String getCol(String[] cols, int idx) {
        if (idx < 0 || idx >= cols.length) return "";
        return cols[idx].trim();
    }

    public static long modifiedAt(Context context) {
        ensureExists(context);
        return file(context).lastModified();
    }

    public static String absolutePath(Context context) {
        return file(context).getAbsolutePath();
    }

    private static boolean isHeaderCandidate(String[] cols) {
        if (cols.length == 0) return false;
        String c0 = cols[0].replace(" ", "").toLowerCase(Locale.ROOT);
        return c0.equals("课程") || c0.equals("课程名称") || c0.equals("科目")
                || c0.equals("课名") || c0.equals("course") || c0.equals("name");
    }

    private static boolean isSeparator(String[] cols) {
        if (cols.length == 0) return false;
        for (String c : cols) {
            String s = c.replace(":", "").replace("-", "").trim();
            if (!s.isEmpty()) return false;
        }
        return true;
    }

    public static int parseWeekday(String raw) {
        if (raw == null) return -1;
        String s = raw.trim().toLowerCase(Locale.ROOT)
                .replace("星期", "")
                .replace("周", "")
                .replace("礼拜", "");
        switch (s) {
            case "一": case "1": case "mon": case "monday": return 1;
            case "二": case "2": case "tue": case "tues": case "tuesday": return 2;
            case "三": case "3": case "wed": case "wednesday": return 3;
            case "四": case "4": case "thu": case "thur": case "thursday": return 4;
            case "五": case "5": case "fri": case "friday": return 5;
            case "六": case "6": case "sat": case "saturday": return 6;
            case "日": case "天": case "7": case "sun": case "sunday": return 7;
            default: return -1;
        }
    }

    public static String normalizeTime(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.matches("^\\d:\\d{2}$")) {
            return "0" + s;
        }
        return s;
    }

    private static int stableId(Course c, int row) {
        String key = c.name + "|" + c.room + "|" + c.teacher + "|" + c.weekday + "|" + c.startTime + "|" + c.endTime + "|" + c.weeks;
        int h = key.hashCode() ^ (row * 0x45d9f3b);
        h &= 0x7fffffff;
        return h == 0 ? row + 1001 : h;
    }

    private static String unescapeCell(String value) {
        return value.replace("\\|", "|").replace("<br>", " ").replace("\n", " ").trim();
    }

    public static void writeText(File file, String text) {
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Exception ignored) {
        }
    }

    /**
     * Saves snapshot back to markdown format.
     */
    public static void save(Context context, List<Course> courses, String semesterStart, int reminderMinutes) {
        StringBuilder sb = new StringBuilder();
        sb.append("---\n");
        sb.append("semester_start: ").append(semesterStart).append("\n");
        sb.append("reminder_minutes: ").append(reminderMinutes).append("\n");
        sb.append("skip_holidays: ").append(CourseStore.prefs(context).getBoolean("skip_holidays", false)).append("\n");
        sb.append("holiday_off_dates: ").append(CourseStore.prefs(context).getString("holiday_off_dates", "")).append("\n");
        sb.append("---\n\n");
        sb.append("# CourseWatch 课表\n\n");
        sb.append("| 课程 | 地点 | 教师 | 星期 | 开始 | 结束 | 周次 |\n");
        sb.append("| --- | --- | --- | --- | --- | --- | --- |\n");

        for (Course c : courses) {
            String weekdayStr = "周" + ScheduleUtils.weekdayName(c.weekday);
            sb.append("| ")
                    .append(c.name.replace("|", "\\|")).append(" | ")
                    .append((c.room != null ? c.room : "").replace("|", "\\|")).append(" | ")
                    .append((c.teacher != null ? c.teacher : "").replace("|", "\\|")).append(" | ")
                    .append(weekdayStr).append(" | ")
                    .append(c.startTime).append(" | ")
                    .append(c.endTime).append(" | ")
                    .append(c.weeks).append(" |\n");
        }

        writeText(file(context), sb.toString());
        invalidate();
    }
}
