import 'schedule.dart';

/// Imports class events from a standard iCalendar file into editable lessons.
Schedule parseCalendarIcs(String source) {
  final unfolded = <String>[];
  for (final line in source.replaceAll('\r\n', '\n').replaceAll('\r', '\n').split('\n')) {
    if (line.startsWith(' ') || line.startsWith('\t')) {
      if (unfolded.isNotEmpty) unfolded[unfolded.length - 1] += line.substring(1);
    } else {
      unfolded.add(line);
    }
  }
  if (!unfolded.any((line) => line.trim().toUpperCase() == 'BEGIN:VCALENDAR')) {
    throw const FormatException('不是有效的 ICS 日历文件');
  }
  final events = <_CalendarEvent>[];
  Map<String, List<String>>? fields;
  for (final line in unfolded) {
    if (line.trim().toUpperCase() == 'BEGIN:VEVENT') {
      fields = <String, List<String>>{};
      continue;
    }
    if (line.trim().toUpperCase() == 'END:VEVENT') {
      if (fields != null) {
        final event = _parseEvent(fields);
        if (event != null) events.addAll(_expandEvent(event, fields));
      }
      fields = null;
      continue;
    }
    if (fields == null) continue;
    final colon = line.indexOf(':');
    if (colon <= 0) continue;
    final key = line.substring(0, colon).split(';').first.toUpperCase();
    fields.putIfAbsent(key, () => []).add(line.substring(colon + 1));
  }
  if (events.isEmpty) throw const FormatException('ICS 中没有可导入的定时课程');

  final marked = events.where((event) => event.markedWeek != null).toList();
  final first = marked.isNotEmpty ? marked.first : events.first;
  final semesterStart = Schedule.monday(first.start)
      .subtract(Duration(days: ((first.markedWeek ?? 1) - 1) * 7));
  final groups = <String, List<_CalendarEvent>>{};
  for (final event in events) {
    final key = '${event.name}|${event.room}|${event.teacher}|'
        '${event.start.weekday}|${_clock(event.start)}|${_clock(event.end)}';
    groups.putIfAbsent(key, () => []).add(event);
  }
  final lessons = <Lesson>[];
  for (final group in groups.values) {
    final first = group.first;
    final weeks = group.map((event) =>
        event.markedWeek ??
        (Schedule.monday(event.start).difference(semesterStart).inDays ~/ 7 + 1))
        .where((week) => week >= 1 && week <= 52).toSet().toList()..sort();
    if (weeks.isEmpty) continue;
    final name = first.name.trim();
    lessons.add(Lesson(
      id: 'ics_${lessons.length}_${first.start.millisecondsSinceEpoch}',
      name: name,
      room: first.room,
      teacher: first.teacher,
      weekday: first.start.weekday,
      start: _clock(first.start),
      end: _clock(first.end),
      weeks: _weekRanges(weeks),
      color: name.runes.fold<int>(0, (sum, rune) => sum + rune) % 12,
    ));
  }
  if (lessons.isEmpty) throw const FormatException('ICS 中没有有效的课程时间');
  return Schedule(semesterStart: semesterStart, lessons: lessons);
}

class _CalendarEvent {
  const _CalendarEvent(this.name, this.room, this.teacher, this.start, this.end,
      this.markedWeek);
  final String name;
  final String room;
  final String teacher;
  final DateTime start;
  final DateTime end;
  final int? markedWeek;
}

_CalendarEvent? _parseEvent(Map<String, List<String>> fields) {
  String? value(String key) => fields[key]?.firstOrNull;
  final start = _parseDate(value('DTSTART'));
  final end = _parseDate(value('DTEND'));
  final name = _unescape(value('SUMMARY') ?? '').trim();
  if (start == null || end == null || !end.isAfter(start) || name.isEmpty ||
      end.difference(start).inHours > 12) {
    return null;
  }
  final description = _unescape(value('DESCRIPTION') ?? '');
  final week = RegExp(r'第\s*(\d{1,2})\s*周').firstMatch(description);
  final teacher = description.split('·').skip(1).join('·').trim();
  return _CalendarEvent(name, _unescape(value('LOCATION') ?? ''), teacher,
      start, end, week == null ? null : int.tryParse(week.group(1)!));
}

List<_CalendarEvent> _expandEvent(_CalendarEvent event,
    Map<String, List<String>> fields) {
  final rule = fields['RRULE']?.firstOrNull;
  if (rule == null || !rule.contains('FREQ=WEEKLY')) return [event];
  final parts = <String, String>{};
  for (final item in rule.split(';')) {
    final separator = item.indexOf('=');
    if (separator > 0) {
      parts[item.substring(0, separator).toUpperCase()] =
          item.substring(separator + 1);
    }
  }
  final interval = (int.tryParse(parts['INTERVAL'] ?? '') ?? 1).clamp(1, 52);
  final count = (int.tryParse(parts['COUNT'] ?? '') ?? 52).clamp(1, 52);
  final until = _parseDate(parts['UNTIL']);
  final days = (parts['BYDAY'] ?? '').split(',').map((day) => const {
    'MO': 1, 'TU': 2, 'WE': 3, 'TH': 4, 'FR': 5, 'SA': 6, 'SU': 7,
  }[day]).whereType<int>().toSet();
  if (days.isEmpty) days.add(event.start.weekday);
  final excluded = <int>{};
  for (final value in fields['EXDATE'] ?? const <String>[]) {
    for (final item in value.split(',')) {
      final date = _parseDate(item);
      if (date != null) excluded.add(date.millisecondsSinceEpoch);
    }
  }
  final result = <_CalendarEvent>[];
  var generated = 0;
  for (var offset = 0; offset < 52 * 7 && generated < count; offset++) {
    final start = event.start.add(Duration(days: offset));
    if (until != null && start.isAfter(until)) break;
    if ((offset ~/ 7) % interval != 0 || !days.contains(start.weekday)) continue;
    generated++;
    if (excluded.contains(start.millisecondsSinceEpoch)) continue;
    result.add(_CalendarEvent(event.name, event.room, event.teacher, start,
        event.end.add(Duration(days: offset)), null));
  }
  return result;
}

DateTime? _parseDate(String? value) {
  if (value == null) return null;
  final match = RegExp(r'^(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})?(Z)?$')
      .firstMatch(value.trim());
  if (match == null) return null;
  final numbers = [for (var i = 1; i <= 6; i++) int.tryParse(match.group(i) ?? '0') ?? 0];
  final date = match.group(7) == 'Z'
      ? DateTime.utc(numbers[0], numbers[1], numbers[2], numbers[3],
          numbers[4], numbers[5]).toLocal()
      : DateTime(numbers[0], numbers[1], numbers[2], numbers[3],
          numbers[4], numbers[5]);
  return date;
}

String _clock(DateTime date) =>
    '${date.hour.toString().padLeft(2, '0')}:${date.minute.toString().padLeft(2, '0')}';

String _unescape(String source) => source
    .replaceAll(r'\n', '\n').replaceAll(r'\N', '\n')
    .replaceAll(r'\,', ',').replaceAll(r'\;', ';').replaceAll(r'\\', r'\');

String _weekRanges(List<int> weeks) {
  final ranges = <String>[];
  var start = weeks.first;
  var end = start;
  for (final week in weeks.skip(1)) {
    if (week == end + 1) { end = week; continue; }
    ranges.add(start == end ? '$start' : '$start-$end');
    start = end = week;
  }
  ranges.add(start == end ? '$start' : '$start-$end');
  return ranges.join(',');
}
