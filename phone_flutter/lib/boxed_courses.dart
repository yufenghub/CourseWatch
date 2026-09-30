import 'schedule.dart';
import 'table_geometry.dart';

class _Candidate {
  final names = <String>[];
  final details = <String>[];
  bool hasSchedule = false;
}

/// Text belongs to this box only. Never borrow a neighbour's teacher, week
/// range or period when the OCR misses a field.
List<Lesson> lessonsFromBox(
  List<GridText> lines,
  CourseBox box,
  List<PeriodSlot> periods,
) {
  final sorted = [...lines]
    ..sort((a, b) {
      final y = a.bounds.top.compareTo(b.bounds.top);
      return y != 0 ? y : a.bounds.left.compareTo(b.bounds.left);
    });
  final schedule = RegExp(
    r'(?:周|星期)[一二三四五六日天1-7]第?\s*(\d{1,2})(?:[,，、.\-至~](\d{1,2}))?节',
  );
  final roomPattern = RegExp(
    r'[@＠]([\w\u4e00-\u9fff]+[-－]\w+)|[教数]\s*\d\s*[-－]\s*\d{2,4}|(?:教室|教学楼|实验室|实验楼|体育馆|礼堂)[\w\u4e00-\u9fff-]*|\b[A-Za-z]?\d+[-－]\d{2,4}\b',
  );
  final weekRange = RegExp(r'(\d{1,4})\s*[-~至－—]\s*(\d{1,2})');
  final teacherPattern = RegExp(
    r'^[\u4e00-\u9fff]{2,4}(?:[/／][\u4e00-\u9fff]{2,4})*$',
  );
  final candidates = <_Candidate>[];
  var current = _Candidate();
  void flush() {
    if (current.names.isNotEmpty) candidates.add(current);
    current = _Candidate();
  }

  final values = sorted
      .expand((line) => line.text.split('\n'))
      .map(
        (raw) => raw
            .replaceAll(RegExp(r'[|丨\s]'), '')
            .replaceAll('（', '(')
            .replaceAll('）', ')')
            .trim(),
      )
      .where((value) => value.isNotEmpty)
      .toList();
  for (var index = 0; index < values.length; index++) {
    final value = values[index];
    final followedBySchedule =
        index + 1 < values.length &&
        schedule.firstMatch(values[index + 1])?.start == 0;
    final anchor = schedule.firstMatch(value);
    final title = anchor == null ? value : value.substring(0, anchor.start);
    final isDetail =
        roomPattern.hasMatch(value) ||
        weekRange.hasMatch(value) ||
        RegExp(
          r'周[)》}]?$|[单双]周|^第?\d.*节|\d[:：]\d{2}|^教师[:：]|^老师[:：]',
        ).hasMatch(value) ||
        (current.hasSchedule &&
            teacherPattern.hasMatch(value) &&
            !followedBySchedule);
    if (anchor != null) {
      if (title.isNotEmpty && current.hasSchedule) flush();
      if (title.isNotEmpty) current.names.add(title);
      current.details.add(value.substring(anchor.start));
      current.hasSchedule = true;
    } else if (isDetail) {
      current.details.add(value);
      if (RegExp(r'\d.*周|[单双]周').hasMatch(value)) current.hasSchedule = true;
    } else if (RegExp(r'[\u4e00-\u9fffA-Za-z]{2,}').hasMatch(value) ||
        (current.names.isNotEmpty &&
            !current.hasSchedule &&
            current.details.isEmpty &&
            RegExp(r'^[\u4e00-\u9fff]$').hasMatch(value))) {
      if (current.hasSchedule &&
          (followedBySchedule ||
              (value.runes.length >= 4 && !teacherPattern.hasMatch(value)))) {
        flush();
      }
      current.names.add(value);
    }
  }
  flush();
  final output = <Lesson>[];
  for (final candidate in candidates) {
    var name = candidate.names
        .join('')
        .replaceAll(RegExp(r'^[,，.。]+|[,，.。]+$'), '')
        .replaceAll('數', '数')
        .replaceAll('礎', '础')
        .replaceAll('論', '论')
        .replaceAll('場', '场')
        .replaceAll('處', '处')
        .replaceAll('杜会', '社会');
    if (name.length < 2 ||
        name.length > 60 ||
        RegExp(r'^(午休|时间|课程名称|星期|早晨|上午|下午|晚上)$').hasMatch(name)) {
      continue;
    }
    final detail = candidate.details.join('');
    final anchors = schedule.allMatches(detail).toList();
    var first = box.first, last = box.last;
    if (anchors.isNotEmpty) {
      final digits = anchors.first.group(1)!;
      var begin = int.parse(digits);
      var end = int.tryParse(anchors.first.group(2) ?? '') ?? begin;
      // OCR sometimes removes the comma in "第8,9节".
      if (anchors.first.group(2) == null &&
          begin > periods.length &&
          digits.length == 2) {
        begin = int.parse(digits[0]);
        end = int.parse(digits[1]);
      }
      // Trust the detected region if the text points outside it.
      if (begin >= box.first + 1 && end <= box.last + 1 && end >= begin) {
        first = begin - 1;
        last = end - 1;
      }
    }
    final weekDetails = candidate.details
        .where(
          (d) =>
              d.contains('周') || d.startsWith('第') || !roomPattern.hasMatch(d),
        )
        .join('')
        .replaceAll(schedule, '');
    final range = weekRange
        .allMatches(weekDetails)
        .map((match) {
          var start = int.parse(match.group(1)!);
          final end = int.parse(match.group(2)!);
          if (start > 60) start %= 10;
          return (start, end);
        })
        .where((r) => r.$1 >= 1 && r.$2 <= 60 && r.$1 <= r.$2)
        .firstOrNull;
    final weeks =
        '${range == null ? '1-20' : '${range.$1}-${range.$2}'}'
        '${detail.contains('双周') || detail.contains('(双)')
            ? '(双)'
            : detail.contains('单周') || detail.contains('(单)')
            ? '(单)'
            : ''}';
    final roomDetails = candidate.details
        .where(
          (d) =>
              !schedule.hasMatch(d) &&
              !d.contains('周') &&
              !RegExp(r'^第\d').hasMatch(d),
        )
        .join('\n');
    final roomMatch = roomPattern.firstMatch(roomDetails);
    final room = (roomMatch?.group(1) ?? roomMatch?.group(0) ?? '')
        .replaceAll(RegExp(r'\s'), '')
        .replaceAll('－', '-')
        .replaceFirst(RegExp(r'^数(?=\d)'), '教');
    final teacher = candidate.details
        .where((d) => teacherPattern.hasMatch(d))
        .join('/');
    output.add(
      Lesson(
        id: 'ocr_box_${box.weekday}_${box.first}_${output.length}_${DateTime.now().microsecondsSinceEpoch}',
        name: name,
        room: room,
        teacher: teacher,
        weekday: box.weekday,
        start: periods[first].start,
        end: periods[last].end,
        weeks: weeks,
        color: name.runes.fold<int>(0, (sum, rune) => sum + rune) % 6,
      ),
    );
  }
  return output;
}

List<Lesson> mergeBoxLessons(List<Lesson> lessons, List<PeriodSlot> periods) {
  final sorted = [...lessons]
    ..sort((a, b) {
      final day = a.weekday.compareTo(b.weekday);
      return day != 0 ? day : a.start.compareTo(b.start);
    });
  final result = <Lesson>[];
  for (final lesson in sorted) {
    final previous = result.lastOrNull;
    final previousPeriod = previous == null
        ? -1
        : periods.indexWhere((p) => p.end == previous.end);
    final firstPeriod = periods.indexWhere((p) => p.start == lesson.start);
    if (previous != null &&
        previous.weekday == lesson.weekday &&
        previous.name == lesson.name &&
        previous.room == lesson.room &&
        previous.teacher == lesson.teacher &&
        previous.weeks == lesson.weeks &&
        previousPeriod >= 0 &&
        firstPeriod == previousPeriod + 1) {
      result[result.length - 1] = previous.copyWith(end: lesson.end);
    } else {
      result.add(lesson);
    }
  }
  return result;
}

/// A correction needs two readings to agree; it is never a dictionary guess.
List<Lesson> reconcileBoxReadings(
  List<Lesson> enlarged,
  List<Lesson> original,
  List<Lesson> check,
) {
  final primary = enlarged.isEmpty
      ? check.isEmpty
            ? original
            : check
      : enlarged;
  Lesson? matching(Lesson lesson, List<Lesson> reading) => reading
      .where(
        (r) =>
            r.start == lesson.start &&
            r.end == lesson.end &&
            r.weeks == lesson.weeks &&
            _editDistance(r.name, lesson.name) <= 2,
      )
      .firstOrNull;
  String vote(String first, String? second, String? third) =>
      second != null && second.isNotEmpty && second == third ? second : first;
  return primary.map((lesson) {
    final full = matching(lesson, original);
    final alternate = matching(lesson, check);
    final name = vote(lesson.name, full?.name, alternate?.name);
    return lesson.copyWith(
      name: name,
      color: name.runes.fold<int>(0, (sum, rune) => sum + rune) % 6,
      room: vote(lesson.room, full?.room, alternate?.room),
      teacher: vote(lesson.teacher, full?.teacher, alternate?.teacher),
    );
  }).toList();
}

int _editDistance(String a, String b) {
  var row = List.generate(b.length + 1, (i) => i);
  for (var i = 0; i < a.length; i++) {
    final next = [i + 1];
    for (var j = 0; j < b.length; j++) {
      final deletion = row[j + 1] + 1, insertion = next[j] + 1;
      final replace = row[j] + (a[i] == b[j] ? 0 : 1);
      next.add(
        deletion < insertion
            ? deletion < replace
                  ? deletion
                  : replace
            : insertion < replace
            ? insertion
            : replace,
      );
    }
    row = next;
  }
  return row.last;
}

/// Repeated titles in the original image can corroborate a crop from another
/// weekday. Only harmonize a one-character variant confirmed by both sources.
List<Lesson> harmonizeBoxNames(List<Lesson> lessons, List<Lesson> originals) {
  final originalCounts = <String, int>{}, counts = <String, int>{};
  for (final lesson in originals) {
    originalCounts.update(lesson.name, (count) => count + 1, ifAbsent: () => 1);
  }
  for (final lesson in lessons) {
    counts.update(lesson.name, (count) => count + 1, ifAbsent: () => 1);
  }
  return lessons.map((lesson) {
    if (lesson.name.length < 6 || (originalCounts[lesson.name] ?? 0) >= 2) {
      return lesson;
    }
    final confirmed = originalCounts.keys
        .where(
          (name) =>
              originalCounts[name]! >= 2 &&
              (counts[name] ?? 0) >= (counts[lesson.name] ?? 1) &&
              _editDistance(name, lesson.name) == 1,
        )
        .toList();
    if (confirmed.length != 1) return lesson;
    final name = confirmed.single;
    return lesson.copyWith(
      name: name,
      color: name.runes.fold<int>(0, (sum, rune) => sum + rune) % 6,
    );
  }).toList();
}
