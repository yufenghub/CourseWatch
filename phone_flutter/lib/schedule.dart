import 'dart:convert';
import 'holiday_calendar.dart';

class PeriodSlot {
  const PeriodSlot(this.start, this.end, this.section);
  final String start;
  final String end;
  final String section;

  Map<String, String> toJson() => {
    'start': start,
    'end': end,
    'section': section,
  };

  factory PeriodSlot.fromJson(Map<String, dynamic> json) =>
      PeriodSlot('${json['start']}', '${json['end']}', '${json['section']}');

  PeriodSlot copyWith({String? start, String? end}) =>
      PeriodSlot(start ?? this.start, end ?? this.end, section);
}

const defaultPeriodSlots = <PeriodSlot>[
  PeriodSlot('08:00', '08:45', 'morning'),
  PeriodSlot('08:50', '09:35', 'morning'),
  PeriodSlot('09:50', '10:35', 'morning'),
  PeriodSlot('10:40', '11:25', 'morning'),
  PeriodSlot('13:45', '14:30', 'afternoon'),
  PeriodSlot('14:35', '15:20', 'afternoon'),
  PeriodSlot('15:35', '16:20', 'afternoon'),
  PeriodSlot('16:25', '17:10', 'afternoon'),
  PeriodSlot('19:00', '19:45', 'evening'),
  PeriodSlot('19:50', '20:35', 'evening'),
];

const defaultVisibleWeekdays = <int>[1, 2, 3, 4, 5, 6, 7];

class Lesson {
  const Lesson({
    required this.id,
    required this.name,
    required this.room,
    required this.weekday,
    required this.start,
    required this.end,
    required this.weeks,
    this.teacher = '',
    this.color = 0,
  });

  final String id;
  final String name;
  final String room;
  final String teacher;
  final int weekday;
  final String start;
  final String end;
  final String weeks;
  final int color;

  Lesson copyWith({
    String? id,
    String? name,
    String? room,
    String? teacher,
    int? weekday,
    String? start,
    String? end,
    String? weeks,
    int? color,
  }) => Lesson(
    id: id ?? this.id,
    name: name ?? this.name,
    room: room ?? this.room,
    teacher: teacher ?? this.teacher,
    weekday: weekday ?? this.weekday,
    start: start ?? this.start,
    end: end ?? this.end,
    weeks: weeks ?? this.weeks,
    color: color ?? this.color,
  );

  Map<String, dynamic> toJson() => {
    'id': id,
    'name': name,
    'room': room,
    'teacher': teacher,
    'weekday': weekday,
    'startTime': start,
    'endTime': end,
    'weeks': weeks,
    'color': color,
  };

  factory Lesson.fromJson(Map<String, dynamic> json) => Lesson(
    id: '${json['id'] ?? DateTime.now().microsecondsSinceEpoch}',
    name: '${json['name'] ?? ''}',
    room: '${json['room'] ?? ''}',
    teacher: '${json['teacher'] ?? ''}',
    weekday: int.tryParse('${json['weekday'] ?? 1}') ?? 1,
    start: '${json['startTime'] ?? json['start'] ?? '08:00'}',
    end: '${json['endTime'] ?? json['end'] ?? '09:35'}',
    weeks: '${json['weeks'] ?? '1-20'}',
    color: int.tryParse('${json['color'] ?? 0}') ?? 0,
  );
}

class Schedule {
  const Schedule({
    required this.semesterStart,
    required this.lessons,
    this.reminderMinutes = 10,
    this.periods = defaultPeriodSlots,
    this.visibleWeekdays = defaultVisibleWeekdays,
    this.skipHolidays = true,
    this.holidayOffDates = builtIn2026OffDays,
  });

  final DateTime semesterStart;
  final List<Lesson> lessons;
  final int reminderMinutes;
  final List<PeriodSlot> periods;
  final List<int> visibleWeekdays;
  final bool skipHolidays;
  final Set<String> holidayOffDates;

  int get courseCount => lessons
      .map((lesson) => lesson.name.trim())
      .where((name) => name.isNotEmpty)
      .toSet()
      .length;

  static DateTime monday(DateTime date) => DateTime(
    date.year,
    date.month,
    date.day,
  ).subtract(Duration(days: date.weekday - 1));

  factory Schedule.empty() =>
      Schedule(semesterStart: monday(DateTime.now()), lessons: const []);

  int weekFor(DateTime date) =>
      monday(date).difference(monday(semesterStart)).inDays ~/ 7 + 1;

  List<Lesson> onDay(DateTime date) {
    if (isHoliday(date)) return [];
    return plannedOnDay(date);
  }

  bool isHoliday(DateTime date) =>
      skipHolidays && holidayOffDates.contains(isoDate(date));

  /// Weekly planning keeps cancelled holiday lessons visible. Notifications,
  /// today's agenda and watch exports still use onDay to skip those lessons.
  List<Lesson> plannedOnDay(DateTime date) {
    final week = weekFor(date);
    return lessons
        .where(
          (lesson) =>
              lesson.weekday == date.weekday &&
              occursInWeek(lesson.weeks, week),
        )
        .toList()
      ..sort((a, b) => a.start.compareTo(b.start));
  }

  DateTime? nearestPlannedMonday(DateTime date) {
    final anchor = monday(date);
    DateTime? closest;
    var distance = 1 << 30;
    for (var week = 1; week <= 260; week++) {
      if (!lessons.any(
        (l) =>
            visibleWeekdays.contains(l.weekday) && occursInWeek(l.weeks, week),
      )) {
        continue;
      }
      final candidate = monday(
        semesterStart,
      ).add(Duration(days: (week - 1) * 7));
      final delta = candidate.difference(anchor).inDays.abs();
      if (delta < distance || delta == distance && candidate.isAfter(anchor)) {
        closest = candidate;
        distance = delta;
      }
    }
    return closest;
  }

  /// Today page shows tomorrow only after every lesson today has ended.
  DateTime dailyListDate(DateTime now) {
    final today = DateTime(now.year, now.month, now.day);
    final lessonsToday = onDay(today);
    final finished =
        lessonsToday.isNotEmpty &&
        lessonsToday.every((lesson) {
          final end = lesson.end.split(':');
          return !today
              .add(
                Duration(hours: int.parse(end[0]), minutes: int.parse(end[1])),
              )
              .isAfter(now);
        });
    return finished ? today.add(const Duration(days: 1)) : today;
  }

  Lesson? nextLesson(DateTime now, {Duration? switchAfterStart}) {
    for (var offset = 0; offset < 21; offset++) {
      final date = DateTime(
        now.year,
        now.month,
        now.day,
      ).add(Duration(days: offset));
      for (final lesson in onDay(date)) {
        final parts = (switchAfterStart == null ? lesson.end : lesson.start)
            .split(':');
        final until = date.add(
          Duration(hours: int.parse(parts[0]), minutes: int.parse(parts[1])) +
              (switchAfterStart ?? Duration.zero),
        );
        if (until.isAfter(now)) return lesson;
      }
    }
    return null;
  }

  Schedule copyWith({
    DateTime? semesterStart,
    List<Lesson>? lessons,
    int? reminderMinutes,
    List<PeriodSlot>? periods,
    List<int>? visibleWeekdays,
    bool? skipHolidays,
    Set<String>? holidayOffDates,
  }) => Schedule(
    semesterStart: semesterStart ?? this.semesterStart,
    lessons: lessons ?? this.lessons,
    reminderMinutes: reminderMinutes ?? this.reminderMinutes,
    periods: periods ?? this.periods,
    visibleWeekdays: visibleWeekdays ?? this.visibleWeekdays,
    skipHolidays: skipHolidays ?? this.skipHolidays,
    holidayOffDates: holidayOffDates ?? this.holidayOffDates,
  );

  Map<String, dynamic> toJson() => {
    'semester_start': isoDate(semesterStart),
    'reminder_minutes': reminderMinutes,
    'periods': periods.map((e) => e.toJson()).toList(),
    'visible_weekdays': visibleWeekdays,
    'skip_holidays': skipHolidays,
    'holiday_off_dates': holidayOffDates.toList()..sort(),
    'courses': lessons.map((e) => e.toJson()).toList(),
  };

  factory Schedule.fromJson(Map<String, dynamic> json) {
    final raw = json['courses'];
    final rawPeriods = json['periods'];
    final parsedPeriods = rawPeriods is List
        ? rawPeriods
              .whereType<Map>()
              .map((e) => PeriodSlot.fromJson(Map<String, dynamic>.from(e)))
              .where(
                (e) =>
                    validTime(e.start, e.end) &&
                    ['morning', 'afternoon', 'evening'].contains(e.section),
              )
              .toList()
        : <PeriodSlot>[];
    final rawDays = json['visible_weekdays'];
    final holidayDates = <String>{...builtIn2026OffDays};
    final rawHolidays = json['holiday_off_dates'];
    if (rawHolidays is List) {
      holidayDates.addAll(
        rawHolidays
            .map((e) => '$e')
            .where((e) => RegExp(r'^\d{4}-\d{2}-\d{2}$').hasMatch(e)),
      );
    }
    final parsedDays = <int>[];
    if (rawDays is List) {
      parsedDays.addAll(
        rawDays
            .map((e) => int.tryParse('$e') ?? 0)
            .where((e) => e >= 1 && e <= 7)
            .toSet(),
      );
      parsedDays.sort();
    }
    return Schedule(
      semesterStart:
          DateTime.tryParse('${json['semester_start'] ?? ''}') ??
          monday(DateTime.now()),
      reminderMinutes: int.tryParse('${json['reminder_minutes'] ?? 10}') ?? 10,
      periods: parsedPeriods.isEmpty ? defaultPeriodSlots : parsedPeriods,
      visibleWeekdays: parsedDays.isEmpty ? defaultVisibleWeekdays : parsedDays,
      skipHolidays: json['skip_holidays'] != false,
      holidayOffDates: holidayDates,
      lessons: raw is List
          ? raw
                .whereType<Map>()
                .map((e) => Lesson.fromJson(Map<String, dynamic>.from(e)))
                .toList()
          : [],
    );
  }

  String toWatchMarkdown() {
    final out = StringBuffer()
      ..writeln('---')
      ..writeln('semester_start: ${isoDate(semesterStart)}')
      ..writeln('reminder_minutes: $reminderMinutes')
      ..writeln('skip_holidays: $skipHolidays')
      ..writeln(
        'holiday_off_dates: ${(holidayOffDates.toList()..sort()).join(',')}',
      )
      ..writeln('---')
      ..writeln()
      ..writeln('| 课程 | 地点 | 教师 | 星期 | 开始 | 结束 | 周次 |')
      ..writeln('| --- | --- | --- | --- | --- | --- | --- |');
    final sorted = [...lessons]
      ..sort((a, b) {
        final day = a.weekday.compareTo(b.weekday);
        return day == 0 ? a.start.compareTo(b.start) : day;
      });
    for (final lesson in sorted) {
      String cell(String text) =>
          text.replaceAll('|', r'\|').replaceAll('\n', ' ');
      out.writeln(
        '| ${cell(lesson.name)} | ${cell(lesson.room)} | '
        '${cell(lesson.teacher)} | 周${weekdayNames[lesson.weekday - 1]} | '
        '${lesson.start} | ${lesson.end} | ${lesson.weeks} |',
      );
    }
    return out.toString();
  }
}

const weekdayNames = ['一', '二', '三', '四', '五', '六', '日'];
String isoDate(DateTime date) =>
    '${date.year.toString().padLeft(4, '0')}-'
    '${date.month.toString().padLeft(2, '0')}-'
    '${date.day.toString().padLeft(2, '0')}';

bool occursInWeek(String source, int week) {
  if (week < 1) return false;
  for (final raw in source.split(RegExp(r'[,，、]'))) {
    final token = raw.trim();
    if (token.isEmpty) continue;
    final odd = token.contains('单');
    final even = token.contains('双');
    if (odd && week.isEven || even && week.isOdd) continue;
    final nums = RegExp(
      r'\d+',
    ).allMatches(token).map((e) => int.parse(e.group(0)!)).toList();
    if (nums.isEmpty) continue;
    if (nums.length == 1 && nums[0] == week) return true;
    if (nums.length >= 2 && week >= nums[0] && week <= nums[1]) return true;
  }
  return false;
}

/// Compact week lists without adding missing weeks or changing parity rules.
String formatWeeks(String source) {
  final ranges = <(int, int)>[];
  final pattern = RegExp(r'^(\d+)\s*(?:-\s*(\d+))?$');
  for (final token in source.split(RegExp(r'[,，、]'))) {
    final match = pattern.firstMatch(token.trim());
    // Keep existing odd/even expressions and unrecognized input intact.
    if (match == null) return source;
    final start = int.parse(match.group(1)!);
    final end = int.parse(match.group(2) ?? match.group(1)!);
    if (start < 1 || end < start) return source;
    ranges.add((start, end));
  }
  ranges.sort((a, b) => a.$1.compareTo(b.$1));
  final result = <String>[];
  var (start, end) = ranges.first;
  for (final range in ranges.skip(1)) {
    if (range.$1 <= end + 1) {
      if (range.$2 > end) end = range.$2;
    } else {
      result.add(start == end ? '$start' : '$start-$end');
      (start, end) = range;
    }
  }
  result.add(start == end ? '$start' : '$start-$end');
  return result.join(',');
}

Schedule parseScheduleFile(String content) {
  final trimmed = content.trim();
  if (trimmed.startsWith('{') || trimmed.startsWith('[')) {
    final data = jsonDecode(trimmed);
    return data is List
        ? Schedule.fromJson({'courses': data})
        : Schedule.fromJson(Map<String, dynamic>.from(data as Map));
  }
  DateTime start = Schedule.monday(DateTime.now());
  int reminder = 10;
  bool skipHolidays = true;
  final holidayDates = <String>{...builtIn2026OffDays};
  List<String>? headers;
  final courses = <Lesson>[];
  for (final line in const LineSplitter().convert(content)) {
    final text = line.trim();
    if (text.startsWith('semester_start:')) {
      start = DateTime.tryParse(text.substring(15).trim()) ?? start;
    } else if (text.startsWith('reminder_minutes:')) {
      reminder = int.tryParse(text.substring(17).trim()) ?? reminder;
    } else if (text.startsWith('skip_holidays:')) {
      skipHolidays = text.substring('skip_holidays:'.length).trim() != 'false';
    } else if (text.startsWith('holiday_off_dates:')) {
      holidayDates.addAll(
        text
            .substring('holiday_off_dates:'.length)
            .split(',')
            .map((e) => e.trim())
            .where((e) => RegExp(r'^\d{4}-\d{2}-\d{2}$').hasMatch(e)),
      );
    } else if (text.startsWith('|')) {
      final cells = text
          .substring(1, text.endsWith('|') ? text.length - 1 : null)
          .split(RegExp(r'(?<!\\)\|'))
          .map((e) => e.trim().replaceAll(r'\|', '|'))
          .toList();
      if (cells.isEmpty ||
          cells.every((e) => RegExp(r'^:?-+:?$').hasMatch(e))) {
        continue;
      }
      if (cells[0] == '课程' || cells[0].toLowerCase() == 'course') {
        headers = cells;
        continue;
      }
      if (headers == null) continue;
      String get(String name) {
        final i = headers!.indexOf(name);
        return i >= 0 && i < cells.length ? cells[i] : '';
      }

      final dayText = get('星期').replaceAll(RegExp(r'[周星期]'), '');
      int day = weekdayNames.indexOf(dayText) + 1;
      day = day > 0 ? day : (int.tryParse(dayText) ?? 0);
      final begin = get('开始');
      final end = get('结束');
      if (get('课程').isEmpty || day < 1 || day > 7 || !validTime(begin, end)) {
        continue;
      }
      courses.add(
        Lesson(
          id: '${DateTime.now().microsecondsSinceEpoch}_${courses.length}',
          name: get('课程'),
          room: get('地点'),
          teacher: get('教师'),
          weekday: day,
          start: begin,
          end: end,
          weeks: get('周次').isEmpty ? '1-20' : get('周次'),
        ),
      );
    }
  }
  if (courses.isEmpty) throw const FormatException('没有识别到有效课程，请检查文件格式');
  return Schedule(
    semesterStart: start,
    reminderMinutes: reminder,
    skipHolidays: skipHolidays,
    holidayOffDates: holidayDates,
    lessons: courses,
  );
}

bool validTime(String start, String end) {
  final pattern = RegExp(r'^([01]\d|2[0-3]):[0-5]\d$');
  return pattern.hasMatch(start) &&
      pattern.hasMatch(end) &&
      start.compareTo(end) < 0;
}
