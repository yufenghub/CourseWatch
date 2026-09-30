import 'dart:convert';

import 'schedule.dart';

extension CalendarExport on Schedule {
  /// Exports each teaching week as a concrete UTC event. Local class times are
  /// interpreted as UTC+8, so importers need no custom timezone definition.
  String toCalendarIcs({int teachingWeeks = 20, DateTime? generatedAt}) {
    final stamp = _dateTimeUtc((generatedAt ?? DateTime.now()).toUtc());
    final lines = <String>[
      'BEGIN:VCALENDAR',
      'VERSION:2.0',
      'PRODID:-//CourseWatch//Schedule//ZH-CN',
      'CALSCALE:GREGORIAN',
    ];
    for (var week = 1; week <= teachingWeeks; week++) {
      for (final lesson in lessons) {
        if (!occursInWeek(lesson.weeks, week) || !validTime(lesson.start, lesson.end)) continue;
        final date = Schedule.monday(semesterStart)
            .add(Duration(days: (week - 1) * 7 + lesson.weekday - 1));
        if (skipHolidays && holidayOffDates.contains(isoDate(date))) continue;
        final startParts = lesson.start.split(':').map(int.parse).toList();
        final endParts = lesson.end.split(':').map(int.parse).toList();
        final start = DateTime.utc(date.year, date.month, date.day,
            startParts[0] - 8, startParts[1]);
        final end = DateTime.utc(date.year, date.month, date.day,
            endParts[0] - 8, endParts[1]);
        final uidSeed = '${lesson.id}|${lesson.name}|${lesson.room}|${lesson.weeks}|$week';
        var hash = 5381;
        for (final byte in utf8.encode(uidSeed)) {
          hash = ((hash * 33) ^ byte) & 0x7fffffff;
        }
        lines.addAll([
          'BEGIN:VEVENT',
          'UID:${isoDate(date).replaceAll('-', '')}-$hash@coursewatch.local',
          'DTSTAMP:$stamp',
          'DTSTART:${_dateTimeUtc(start)}',
          'DTEND:${_dateTimeUtc(end)}',
          'SUMMARY:${_escapeIcs(lesson.name)}',
          if (lesson.room.isNotEmpty) 'LOCATION:${_escapeIcs(lesson.room)}',
          'DESCRIPTION:${_escapeIcs('第$week周${lesson.teacher.isEmpty ? '' : ' · ${lesson.teacher}'}')}',
          'END:VEVENT',
        ]);
      }
    }
    lines.add('END:VCALENDAR');
    return '${lines.map(_foldIcs).join('\r\n')}\r\n';
  }
}

String _dateTimeUtc(DateTime date) =>
    '${date.year.toString().padLeft(4, '0')}'
    '${date.month.toString().padLeft(2, '0')}'
    '${date.day.toString().padLeft(2, '0')}T'
    '${date.hour.toString().padLeft(2, '0')}'
    '${date.minute.toString().padLeft(2, '0')}'
    '${date.second.toString().padLeft(2, '0')}Z';

String _escapeIcs(String value) => value.replaceAll('\\', '\\\\')
    .replaceAll('\n', r'\n').replaceAll(',', r'\,').replaceAll(';', r'\;');

String _foldIcs(String value) {
  final output = StringBuffer();
  var bytes = 0;
  for (final rune in value.runes) {
    final char = String.fromCharCode(rune);
    final length = utf8.encode(char).length;
    if (bytes + length > 75) {
      output.write('\r\n ');
      bytes = 1;
    }
    output.write(char);
    bytes += length;
  }
  return output.toString();
}
