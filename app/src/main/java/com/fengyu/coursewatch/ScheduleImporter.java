package com.fengyu.coursewatch;

import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class ScheduleImporter {

    public static class ValidationResult {
        public final boolean isValid;
        public final String errorMessage;
        public final int courseCount;
        public final String semesterStart;
        public final int reminderMinutes;
        public final List<Course> courses;

        private ValidationResult(boolean isValid, String errorMessage, int courseCount,
                                 String semesterStart, int reminderMinutes, List<Course> courses) {
            this.isValid = isValid;
            this.errorMessage = errorMessage;
            this.courseCount = courseCount;
            this.semesterStart = semesterStart;
            this.reminderMinutes = reminderMinutes;
            this.courses = courses != null ? courses : new ArrayList<>();
        }

        public static ValidationResult success(int count, String semStart, int reminder, List<Course> courses) {
            return new ValidationResult(true, null, count, semStart, reminder, courses);
        }

        public static ValidationResult failure(String message) {
            return new ValidationResult(false, message, 0, null, 10, null);
        }
    }

    private ScheduleImporter() {}

    /**
     * Validates whether a file is a compliant schedule file (Markdown or JSON).
     */
    public static boolean validate(File file) {
        return validateAndParse(file).isValid;
    }

    /**
     * Validates and parses the given file without modifying application state.
     */
    public static ValidationResult validateAndParse(File file) {
        if (file == null || !file.exists() || file.length() == 0) {
            return ValidationResult.failure("上传的文件为空或不存在");
        }
        if (file.length() > 1024 * 1024) {
            return ValidationResult.failure("课表文件超过 1 MB，请精简后再导入");
        }

        StringBuilder fullText = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                fullText.append(line).append('\n');
            }
        } catch (Exception e) {
            return ValidationResult.failure("读取文件失败：" + e.getMessage());
        }

        String content = fullText.toString().trim();
        if (content.isEmpty()) {
            return ValidationResult.failure("文件内容为空");
        }

        if (content.startsWith("{") || content.startsWith("[")) {
            return parseJson(content);
        } else {
            return parseMarkdown(content);
        }
    }

    private static ValidationResult parseMarkdown(String content) {
        String semesterStart = ScheduleUtils.defaultMonday();
        int reminder = 10;
        List<Course> courses = new ArrayList<>();

        String[] lines = content.split("\r?\n");
        boolean inFrontMatter = false;
        boolean frontMatterSeen = false;
        int row = 0;

        int colName = -1, colRoom = -1, colTeacher = -1;
        int colWeekday = -1, colStart = -1, colEnd = -1, colWeeks = -1;
        boolean headerMapped = false;

        for (int lineNum = 0; lineNum < lines.length; lineNum++) {
            String trimmed = lines[lineNum].trim();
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
                    String val = trimmed.substring(colon + 1).trim();
                    if (key.equals("semester_start")) {
                        if (!ScheduleUtils.validDate(val)) {
                            return ValidationResult.failure("元数据 semester_start 格式无效（需为 yyyy-MM-dd，如 2026-09-07）：" + val);
                        }
                        semesterStart = val;
                    } else if (key.equals("reminder_minutes")) {
                        try {
                            int r = Integer.parseInt(val);
                            if (r < 0 || r > 180) {
                                return ValidationResult.failure("元数据 reminder_minutes 必须在 0 ~ 180 之间");
                            }
                            reminder = r;
                        } catch (NumberFormatException e) {
                            return ValidationResult.failure("元数据 reminder_minutes 不是有效数字：" + val);
                        }
                    }
                }
                continue;
            }

            if (!trimmed.contains("|")) continue;
            String tableLine = trimmed;
            if (tableLine.startsWith("|")) tableLine = tableLine.substring(1);
            if (tableLine.endsWith("|")) tableLine = tableLine.substring(0, tableLine.length() - 1);

            String[] rawCols = tableLine.split("(?<!\\\\)\\|", -1);
            if (rawCols.length < 4) continue;
            String[] cols = new String[rawCols.length];
            for (int i = 0; i < rawCols.length; i++) cols[i] = rawCols[i].trim();

            if (isSeparator(cols)) continue;

            if (!headerMapped && isHeaderCandidate(cols)) {
                for (int i = 0; i < cols.length; i++) {
                    String c = cols[i].toLowerCase(Locale.ROOT).replace(" ", "");
                    if (c.contains("课程") || c.contains("科目") || c.contains("课名") || c.contains("course") || c.contains("name")) {
                        colName = i;
                    } else if (c.contains("地点") || c.contains("教室") || c.contains("room") || c.contains("location")) {
                        colRoom = i;
                    } else if (c.contains("教师") || c.contains("老师") || c.contains("teacher") || c.contains("prof")) {
                        colTeacher = i;
                    } else if (c.contains("星期") || c.contains("周几") || c.contains("weekday") || c.contains("day")) {
                        colWeekday = i;
                    } else if (c.contains("开始") || c.contains("上课") || c.contains("start")) {
                        colStart = i;
                    } else if (c.contains("结束") || c.contains("下课") || c.contains("end")) {
                        colEnd = i;
                    } else if (c.contains("周次") || c.contains("周数") || c.contains("weeks") || c.contains("week")) {
                        colWeeks = i;
                    }
                }

                if (colName == -1) colName = 0;
                if (colRoom == -1) colRoom = 1;
                if (colWeekday == -1) colWeekday = 2;
                if (colStart == -1) colStart = 3;
                if (colEnd == -1) colEnd = 4;
                if (colWeeks == -1) colWeeks = cols.length > 5 ? 5 : -1;

                headerMapped = true;
                continue;
            }

            String name = getCol(cols, colName);
            if (name.isEmpty() || isHeaderCandidate(cols)) continue;

            String room = getCol(cols, colRoom);
            String teacher = colTeacher >= 0 ? getCol(cols, colTeacher) : "";
            String weekdayRaw = getCol(cols, colWeekday);
            int weekday = ScheduleFileStore.parseWeekday(weekdayRaw);
            if (weekday < 1 || weekday > 7) {
                return ValidationResult.failure("第 " + (lineNum + 1) + " 行课程 [" + name + "] 的星期无法识别（需为 周一~周日 或 1~7）：" + weekdayRaw);
            }

            String startStr = ScheduleFileStore.normalizeTime(getCol(cols, colStart));
            String endStr = ScheduleFileStore.normalizeTime(getCol(cols, colEnd));
            if (!ScheduleUtils.validTime(startStr)) {
                return ValidationResult.failure("第 " + (lineNum + 1) + " 行课程 [" + name + "] 开始时间格式有误（需为 HH:mm，如 08:00）：" + startStr);
            }
            if (!ScheduleUtils.validTime(endStr)) {
                return ValidationResult.failure("第 " + (lineNum + 1) + " 行课程 [" + name + "] 结束时间格式有误（需为 HH:mm，如 09:35）：" + endStr);
            }

            LocalTime tStart = LocalTime.parse(startStr, ScheduleUtils.TIME_FMT);
            LocalTime tEnd = LocalTime.parse(endStr, ScheduleUtils.TIME_FMT);
            if (!tEnd.isAfter(tStart)) {
                return ValidationResult.failure("第 " + (lineNum + 1) + " 行课程 [" + name + "] 时间冲突：结束时间 (" + endStr + ") 不能早于或等于开始时间 (" + startStr + ")");
            }

            String weeksStr = colWeeks >= 0 ? getCol(cols, colWeeks) : "1-20";
            if (weeksStr.isEmpty() || ScheduleUtils.parseWeeks(weeksStr).isEmpty()) {
                weeksStr = "1-20";
            }

            Course c = new Course();
            c.name = unescape(name);
            c.room = unescape(room);
            c.teacher = unescape(teacher);
            c.weekday = weekday;
            c.startTime = startStr;
            c.endTime = endStr;
            c.weeks = weeksStr;
            c.id = (row + 1) * 1000 + c.name.hashCode() & 0x7fffffff;
            courses.add(c);
            row++;
        }

        if (courses.isEmpty()) {
            return ValidationResult.failure("未在文件中解析出有效课程数据。请参考标准 Markdown 表格格式：| 课程 | 地点 | 教师 | 星期 | 开始 | 结束 | 周次 |");
        }

        courses.sort(Comparator.comparingInt((Course c) -> c.weekday)
                .thenComparing(c -> c.startTime)
                .thenComparing(c -> c.name));

        return ValidationResult.success(courses.size(), semesterStart, reminder, courses);
    }

    private static ValidationResult parseJson(String jsonText) {
        try {
            String semStart = ScheduleUtils.defaultMonday();
            int reminder = 10;
            List<Course> list = new ArrayList<>();

            JSONArray array;
            if (jsonText.startsWith("[")) {
                array = new JSONArray(jsonText);
            } else {
                JSONObject obj = new JSONObject(jsonText);
                if (obj.has("semester_start")) {
                    String s = obj.getString("semester_start");
                    if (!ScheduleUtils.validDate(s)) {
                        return ValidationResult.failure("JSON 中 semester_start 格式无效（需为 yyyy-MM-dd）：" + s);
                    }
                    semStart = s;
                }
                if (obj.has("reminder_minutes")) {
                    reminder = Math.max(0, Math.min(180, obj.getInt("reminder_minutes")));
                }
                array = obj.optJSONArray("courses");
                if (array == null) array = new JSONArray();
            }

            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                Course c = Course.fromJson(item);
                if (c.name == null || c.name.trim().isEmpty()) {
                    return ValidationResult.failure("第 " + (i + 1) + " 个 JSON 课程的名称不能为空");
                }
                if (c.weekday < 1 || c.weekday > 7) {
                    return ValidationResult.failure("课程 [" + c.name + "] 的 weekday 必须在 1 ~ 7 之间");
                }
                if (!ScheduleUtils.validTime(c.startTime) || !ScheduleUtils.validTime(c.endTime)) {
                    return ValidationResult.failure("课程 [" + c.name + "] 时间格式有误（需为 HH:mm）");
                }
                LocalTime tStart = LocalTime.parse(c.startTime, ScheduleUtils.TIME_FMT);
                LocalTime tEnd = LocalTime.parse(c.endTime, ScheduleUtils.TIME_FMT);
                if (!tEnd.isAfter(tStart)) {
                    return ValidationResult.failure("课程 [" + c.name + "] 结束时间必须晚于开始时间");
                }
                if (c.weeks == null || ScheduleUtils.parseWeeks(c.weeks).isEmpty()) {
                    c.weeks = "1-20";
                }
                list.add(c);
            }

            if (list.isEmpty()) {
                return ValidationResult.failure("JSON 中未包含任何有效课程 (courses 列表为空)");
            }

            return ValidationResult.success(list.size(), semStart, reminder, list);
        } catch (Exception e) {
            return ValidationResult.failure("解析 JSON 失败：" + e.getMessage());
        }
    }

    /**
     * Atomically backs up current schedule, replaces it with incomingFile, and refreshes the application.
     */
    public static boolean apply(Context context, File incomingFile, ValidationResult result) throws Exception {
        File target = ScheduleFileStore.file(context);
        File backup = new File(target.getParentFile(), "schedule.backup.md");
        File staged = new File(target.getParentFile(), "schedule.pending.md");

        if (target.exists()) {
            copyFile(target, backup);
        }
        try {
            copyFile(incomingFile, staged);
            try {
                Files.move(staged.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(staged.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            if (staged.exists()) staged.delete();
        }

        // Update preferences
        CourseStore.prefs(context).edit()
                .putString("semester_start", result.semesterStart)
                .putInt("reminder_minutes", result.reminderMinutes)
                .apply();

        // Reload data
        ScheduleFileStore.load(context);

        // Reschedule notifications
        ReminderReceiver.createChannel(context);
        AlarmScheduler.rescheduleAll(context);

        // Notify running activities & receivers
        Intent intent = new Intent(ScheduleReloadReceiver.ACTION_RELOAD);
        intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);

        return true;
    }

    public static void copyFile(File src, File dst) throws Exception {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) > 0) {
                out.write(buf, 0, len);
            }
            out.flush();
        }
    }

    private static String getCol(String[] cols, int idx) {
        if (idx < 0 || idx >= cols.length) return "";
        return cols[idx].trim();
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

    private static String unescape(String s) {
        if (s == null) return "";
        return s.replace("\\|", "|").replace("<br>", " ").replace("\n", " ").trim();
    }
}
