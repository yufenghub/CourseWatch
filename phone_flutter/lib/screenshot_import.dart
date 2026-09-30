import 'dart:ui';
import 'dart:io';
import 'dart:math' as math;
import 'package:flutter/foundation.dart';
import 'package:google_mlkit_text_recognition/google_mlkit_text_recognition.dart';
import 'schedule.dart';
import 'table_geometry.dart';
import 'boxed_courses.dart';

class OcrCell {
  const OcrCell(this.text, this.bounds);
  final String text;
  final Rect bounds;
}

TableGeometry? _detectTable((Uint8List, int, int, List<GridText>) data) =>
    detectCourseTable(data.$1, data.$2, data.$3, data.$4);

class ScreenshotDraft {
  const ScreenshotDraft(
    this.lessons,
    this.rawText, {
    this.suggestedPeriods,
    this.usedLocalFallback = false,
    this.usedBoxRecognition = false,
    this.recognizedBoxes = 0,
    this.tableGeometry,
  });
  final List<Lesson> lessons;
  final String rawText;
  final List<PeriodSlot>? suggestedPeriods;
  final bool usedLocalFallback;
  final bool usedBoxRecognition;
  final int recognizedBoxes;
  final TableGeometry? tableGeometry;
}

List<PeriodSlot> periodSlotsFromTable(TableGeometry geometry) =>
    geometry.hasClockTimes
    ? geometry.periods
          .map(
            (p) => PeriodSlot(
              p.start,
              p.end,
              int.parse(p.start.split(':').first) < 12
                  ? 'morning'
                  : int.parse(p.start.split(':').first) < 18
                  ? 'afternoon'
                  : 'evening',
            ),
          )
          .toList()
    : universityPeriodSlots.take(geometry.periods.length).toList();

const universityPeriodSlots = <PeriodSlot>[
  PeriodSlot('08:00', '08:45', 'morning'),
  PeriodSlot('08:50', '09:35', 'morning'),
  PeriodSlot('09:50', '10:35', 'morning'),
  PeriodSlot('10:40', '11:25', 'morning'),
  PeriodSlot('11:30', '12:15', 'morning'),
  PeriodSlot('13:45', '14:30', 'afternoon'),
  PeriodSlot('14:35', '15:20', 'afternoon'),
  PeriodSlot('15:35', '16:20', 'afternoon'),
  PeriodSlot('16:25', '17:10', 'afternoon'),
  PeriodSlot('17:15', '18:00', 'afternoon'),
  PeriodSlot('19:00', '19:45', 'evening'),
  PeriodSlot('19:50', '20:35', 'evening'),
];

ScreenshotDraft draftFromCells(
  List<OcrCell> cells,
  double width,
  double height,
  String rawText, {
  TableGeometry? tableGeometry,
}) {
  final university = _draftFromUniversityGrid(cells, width);
  return ScreenshotDraft(
    university.isNotEmpty ? university : draftFromOcr(cells, width, height),
    rawText,
    suggestedPeriods: university.isNotEmpty ? universityPeriodSlots : null,
    tableGeometry: tableGeometry,
  );
}

Future<ScreenshotDraft> recognizeScreenshot(
  String path, {
  void Function(String)? onProgress,
  void Function(CourseBox, List<GridText>)? onBoxRecognized,
  void Function(TableGeometry?, List<GridText>)? onLayoutDetected,
}) async {
  final recognizer = TextRecognizer(script: TextRecognitionScript.chinese);
  Image? image;
  Directory? temporary;
  try {
    onProgress?.call('正在定位课表边框…');
    final text = await recognizer.processImage(InputImage.fromFilePath(path));
    final bytes = await File(path).readAsBytes();
    final codec = await instantiateImageCodec(bytes);
    final frame = await codec.getNextFrame();
    image = frame.image;
    codec.dispose();
    final sourceImage = image;
    final width = sourceImage.width.toDouble();
    final height = sourceImage.height.toDouble();
    final lines = text.blocks
        .expand((b) => b.lines)
        .map((l) => GridText(l.text, l.boundingBox))
        .toList();
    // Some engines merge the entire weekday header into one text line. Keep
    // individually positioned weekday words so their actual columns survive.
    final headerWords = text.blocks
        .expand((b) => b.lines)
        .expand((l) => l.elements)
        .where(
          (e) => RegExp(
            r'^(?:星期|周)[一二三四五六日天1-7]$',
          ).hasMatch(e.text.replaceAll(RegExp(r'\s'), '')),
        )
        .map((e) => GridText(e.text, e.boundingBox))
        .toList();
    if (headerWords.isNotEmpty) {
      final anchor = headerWords.reduce(
        (a, b) =>
            headerWords
                    .where(
                      (h) =>
                          (h.bounds.center.dy - a.bounds.center.dy).abs() < 20,
                    )
                    .length >=
                headerWords
                    .where(
                      (h) =>
                          (h.bounds.center.dy - b.bounds.center.dy).abs() < 20,
                    )
                    .length
            ? a
            : b,
      );
      headerWords.removeWhere(
        (h) => (h.bounds.center.dy - anchor.bounds.center.dy).abs() >= 20,
      );
    }
    if (headerWords.length >= 2) {
      lines.removeWhere(
        (l) =>
            !l.text.contains('节') &&
            headerWords.any((h) => l.bounds.overlaps(h.bounds)) &&
            l.text.length < 45,
      );
      lines.addAll(headerWords);
    }
    final rgba = await sourceImage.toByteData(format: ImageByteFormat.rawRgba);
    final pixels = rgba?.buffer.asUint8List(
      rgba.offsetInBytes,
      rgba.lengthInBytes,
    );
    final geometry = pixels == null
        ? null
        : await compute(_detectTable, (
            pixels,
            width.toInt(),
            height.toInt(),
            lines,
          ));
    onLayoutDetected?.call(geometry, lines);
    if (geometry != null) {
      final periods = periodSlotsFromTable(geometry);
      temporary = await Directory.systemTemp.createTemp('coursewatch_cells_');
      final lessons = <Lesson>[];
      final originalEvidence = <Lesson>[];
      var recognizedBoxes = 0;
      for (var i = 0; i < geometry.boxes.length; i++) {
        final box = geometry.boxes[i];
        // Empty cells still get OCR: a low resolution full-image pass may have
        // missed all of their text. The crop pass is the source of truth.
        onProgress?.call('正在逐格识别 ${i + 1}/${geometry.boxes.length}…');
        final cropPath = '${temporary.path}/cell.png';
        final border = math.min(5.0, box.bounds.width * .035);
        final source = box.bounds.deflate(border);
        final scale = math.min(4.0, math.max(2.0, 900 / source.width));
        var boxLines = await _recognizeBox(
          recognizer,
          sourceImage,
          pixels!,
          source,
          scale,
          cropPath,
        );
        final originalLines = lines
            .where((line) => box.bounds.contains(line.bounds.center))
            .toList();
        if (boxLines.isEmpty) {
          boxLines = originalLines;
        }
        var parsed = lessonsFromBox(boxLines, box, periods);
        final original = lessonsFromBox(originalLines, box, periods);
        originalEvidence.addAll(original);
        if (parsed.map((l) => '${l.name}|${l.room}').join('\n') !=
                original.map((l) => '${l.name}|${l.room}').join('\n') &&
            (parsed.isNotEmpty || original.isNotEmpty)) {
          // A different scale gives an independent reading when the full image
          // and the enlarged cell disagree. Only agreement corrects a field.
          final checkLines = await _recognizeBox(
            recognizer,
            sourceImage,
            pixels,
            source,
            2,
            cropPath,
          );
          parsed = reconcileBoxReadings(
            parsed,
            original,
            lessonsFromBox(checkLines, box, periods),
          );
        }
        onBoxRecognized?.call(box, boxLines);
        if (parsed.isNotEmpty) recognizedBoxes++;
        lessons.addAll(parsed);
      }
      if (lessons.isNotEmpty) {
        return ScreenshotDraft(
          mergeBoxLessons(
            harmonizeBoxNames(lessons, originalEvidence),
            periods,
          ),
          text.text,
          suggestedPeriods: periods,
          usedBoxRecognition: true,
          recognizedBoxes: recognizedBoxes,
          tableGeometry: geometry,
        );
      }
    }
    onProgress?.call('正在整理课程信息…');
    return draftFromCells(
      text.blocks
          .map((block) => OcrCell(block.text, block.boundingBox))
          .toList(),
      width,
      height,
      text.text,
      tableGeometry: geometry,
    );
  } finally {
    image?.dispose();
    if (temporary != null) await temporary.delete(recursive: true);
    await recognizer.close();
  }
}

Future<List<GridText>> _recognizeBox(
  TextRecognizer recognizer,
  Image image,
  Uint8List pixels,
  Rect source,
  double scale,
  String path,
) async {
  final recorder = PictureRecorder();
  final canvas = Canvas(recorder);
  final paint = Paint()..filterQuality = FilterQuality.high;
  final x = source.left.toInt().clamp(0, image.width - 1);
  final y = source.top.toInt().clamp(0, image.height - 1);
  final index = (y * image.width + x) * 4;
  if (pixels[index] + pixels[index + 1] + pixels[index + 2] < 300) {
    paint.colorFilter = const ColorFilter.matrix([
      -1,
      0,
      0,
      0,
      255,
      0,
      -1,
      0,
      0,
      255,
      0,
      0,
      -1,
      0,
      255,
      0,
      0,
      0,
      1,
      0,
    ]);
  }
  canvas.drawImageRect(
    image,
    source,
    Rect.fromLTWH(0, 0, source.width * scale, source.height * scale),
    paint,
  );
  final picture = recorder.endRecording();
  final crop = await picture.toImage(
    (source.width * scale).ceil(),
    (source.height * scale).ceil(),
  );
  picture.dispose();
  final png = await crop.toByteData(format: ImageByteFormat.png);
  crop.dispose();
  if (png == null) return [];
  await File(
    path,
  ).writeAsBytes(png.buffer.asUint8List(png.offsetInBytes, png.lengthInBytes));
  final text = await recognizer.processImage(InputImage.fromFilePath(path));
  return text.blocks
      .expand((b) => b.lines)
      .map((l) => GridText(l.text, l.boundingBox))
      .toList();
}

const _periods = <int, (String, String)>{
  1: ('08:00', '08:45'),
  2: ('08:50', '09:35'),
  3: ('10:00', '10:45'),
  4: ('10:50', '11:35'),
  5: ('14:00', '14:45'),
  6: ('14:50', '15:35'),
  7: ('16:00', '16:45'),
  8: ('16:50', '17:35'),
  9: ('19:00', '19:45'),
  10: ('19:50', '20:35'),
};

List<Lesson> draftFromOcr(List<OcrCell> cells, double width, double height) {
  if (cells.isEmpty || width <= 0 || height <= 0) return [];
  final university = _draftFromUniversityGrid(cells, width);
  if (university.isNotEmpty) return university;
  final grid = _draftFromTimeGrid(cells, width);
  if (grid.isNotEmpty) return grid;
  final headers = <(int, double, double)>[];
  final dayPattern = RegExp(r'(?:星期|周)([一二三四五六日天1-7])');
  for (final cell in cells) {
    final match = dayPattern.firstMatch(cell.text.replaceAll(' ', ''));
    if (match != null && cell.text.length < 14) {
      final mark = match.group(1)!;
      final day = int.tryParse(mark) ?? weekdayNames.indexOf(mark) + 1;
      if (day >= 1 && day <= 7) {
        headers.add((day, cell.bounds.center.dx, cell.bounds.bottom));
      }
    }
  }
  final headerBottom = headers.isEmpty
      ? height * .13
      : headers.map((e) => e.$3).reduce((a, b) => a > b ? a : b);
  final timeLabel = RegExp(r'\b\d{1,2}[:：]\d{2}\b');
  final output = <Lesson>[];
  for (final cell in cells) {
    final source = cell.text.trim();
    if (source.isEmpty ||
        cell.bounds.center.dy <= headerBottom ||
        source.length > 100 ||
        dayPattern.hasMatch(source) && source.length < 14 ||
        RegExp(r'^(?:第)?\d{1,2}(?:[-~至]\d{1,2})?节?$').hasMatch(source)) {
      continue;
    }
    final lines = source
        .split(RegExp(r'\n+'))
        .map((e) => e.trim())
        .where((e) => e.isNotEmpty)
        .toList();
    if (lines.isEmpty ||
        lines.every((e) => timeLabel.hasMatch(e)) ||
        lines.first.length < 2) {
      continue;
    }

    int day;
    if (headers.isNotEmpty) {
      headers.sort(
        (a, b) => (a.$2 - cell.bounds.center.dx).abs().compareTo(
          (b.$2 - cell.bounds.center.dx).abs(),
        ),
      );
      day = headers.first.$1;
    } else {
      day = ((cell.bounds.center.dx / width) * 7).floor().clamp(0, 6) + 1;
    }

    String? begin;
    String? end;
    final times = timeLabel
        .allMatches(source.replaceAll('：', ':'))
        .map((e) => e.group(0)!.padLeft(5, '0'))
        .toList();
    if (times.length >= 2 && validTime(times[0], times[1])) {
      begin = times[0];
      end = times[1];
    }
    final period = RegExp(
      r'(?:第)?\s*(\d{1,2})\s*[-~至]\s*(\d{1,2})\s*节?',
    ).firstMatch(source);
    if (begin == null && period != null) {
      final first = int.tryParse(period.group(1)!);
      final last = int.tryParse(period.group(2)!);
      if (_periods.containsKey(first) && _periods.containsKey(last)) {
        begin = _periods[first]!.$1;
        end = _periods[last]!.$2;
      }
    }
    if (begin == null) {
      // Timetable screenshots often omit clock times. Infer a draft row and let
      // the user confirm it in the preview before it is saved.
      final relative =
          ((cell.bounds.center.dy - headerBottom) / (height - headerBottom))
              .clamp(0.0, .999);
      final index = (relative * 10).floor() + 1;
      begin = _periods[index]!.$1;
      end = _periods[index]!.$2;
    }

    final weeksMatch = RegExp(
      r'(?<!第)(\d{1,2})\s*[-~至]\s*(\d{1,2})\s*周([单双])?',
    ).firstMatch(source);
    final weeks = weeksMatch == null
        ? '1-20'
        : '${weeksMatch.group(1)}-${weeksMatch.group(2)}'
              '${weeksMatch.group(3) == null ? '' : '(${weeksMatch.group(3)})'}';
    final clean = lines
        .map(
          (e) => e
              .replaceAll(
                RegExp(
                  r'\d{1,2}[:：]\d{2}|\d{1,2}\s*[-~至]\s*\d{1,2}\s*周?[单双]?|第?\d{1,2}\s*[-~至]\s*\d{1,2}\s*节',
                ),
                '',
              )
              .trim(),
        )
        .where((e) => e.isNotEmpty)
        .toList();
    if (clean.isEmpty) continue;
    final name = clean.first;
    if (RegExp(r'^(设置|导入|课表|今天|明天|时间|星期|课程|周次)$').hasMatch(name)) continue;
    final room = clean.length > 1
        ? clean
              .skip(1)
              .firstWhere(
                (e) => RegExp(r'楼|室|馆|教|^[A-Za-z]?\d{2,}').hasMatch(e),
                orElse: () => clean[1],
              )
        : '';
    output.add(
      Lesson(
        id: 'ocr_${DateTime.now().microsecondsSinceEpoch}_${output.length}',
        name: name,
        room: room,
        weekday: day,
        start: begin,
        end: end!,
        weeks: weeks,
        color: output.length % 6,
      ),
    );
  }
  final seen = <String>{};
  return output
      .where((e) => seen.add('${e.weekday}|${e.start}|${e.name}|${e.room}'))
      .toList();
}

class _UniversityCandidate {
  _UniversityCandidate(this.weekday, this.top);
  final int weekday;
  final double top;
  final names = <String>[];
  final details = <String>[];
  int? firstPeriod;
  int? lastPeriod;
}

// University portals often put two courses with different week ranges in one
// merged cell. Keep their text blocks separate instead of treating each OCR
// block as a course or merging the entire cell into a single lesson.
List<Lesson> _draftFromUniversityGrid(List<OcrCell> cells, double width) {
  if (!cells.any((e) => e.text.contains('学生个人课程表'))) return [];
  final headers = <(int, double)>[];
  for (final cell in cells) {
    final match = RegExp(r'^星期([一二三四五])$').firstMatch(cell.text.trim());
    if (match != null) {
      headers.add((
        weekdayNames.indexOf(match.group(1)!) + 1,
        cell.bounds.center.dx,
      ));
    }
  }
  if (headers.length < 5) return [];
  headers.sort((a, b) => a.$2.compareTo(b.$2));
  final spacing = (headers.last.$2 - headers.first.$2) / (headers.length - 1);
  final left = headers.first.$2 - spacing / 2;
  final right = headers.last.$2 + spacing / 2;
  final tableTop =
      cells
          .where((e) => RegExp(r'^星期[一二三四五]$').hasMatch(e.text.trim()))
          .map((e) => e.bounds.bottom)
          .reduce((a, b) => a > b ? a : b) +
      8;
  final tableBottom =
      cells
          .where((e) => e.text.contains('停(补)课信息'))
          .map((e) => e.bounds.top)
          .firstOrNull ??
      width * 1.9;
  final candidates = <_UniversityCandidate>[];
  final anchor = RegExp(r'周[一二三四五]第\s*(\d{1,2})(?:\s*[,，、.]\s*(\d{1,2}))?节');
  final roomPattern = RegExp(r'[教数]\s*\d\s*[-－]\s*\d{3}');
  for (final (day, center) in headers) {
    final blocks =
        cells
            .where(
              (e) =>
                  e.bounds.center.dx >= left &&
                  e.bounds.center.dx <= right &&
                  (e.bounds.center.dx - center).abs() < spacing * .49 &&
                  e.bounds.top > tableTop &&
                  e.bounds.bottom < tableBottom,
            )
            .toList()
          ..sort((a, b) => a.bounds.top.compareTo(b.bounds.top));
    _UniversityCandidate? current;
    void flush() {
      if (current != null && current!.names.isNotEmpty) {
        candidates.add(current!);
      }
      current = null;
    }

    for (final block in blocks) {
      final raw = block.text.replaceAll(RegExp(r'[|丨\n\r]'), '').trim();
      if (raw.isEmpty) continue;
      final schedule = anchor.firstMatch(raw);
      final title = schedule == null
          ? raw
          : raw.substring(0, schedule.start).trim();
      final hasRoom = roomPattern.hasMatch(raw);
      final hasWeeks =
          RegExp(r'\d{1,2}\s*[-~－]\s*\d{1,3}').hasMatch(raw) ||
          (raw.startsWith('周') && (raw.contains('双周') || raw.contains('单周')));
      final hasTeacher =
          RegExp(
            r'^[\u4e00-\u9fff]{2,4}(?:[/／][\u4e00-\u9fff]{2,4})+$',
          ).hasMatch(raw) ||
          (raw.runes.length <= 3 && current?.firstPeriod != null);
      final titleOnly =
          schedule == null &&
          !hasRoom &&
          !hasWeeks &&
          !hasTeacher &&
          raw.runes.length >= 4 &&
          RegExp(r'[\u4e00-\u9fff]{3,}').hasMatch(raw);
      if ((schedule != null && title.isNotEmpty) || titleOnly) {
        if (current != null &&
            (current!.firstPeriod != null ||
                (schedule != null &&
                    current!.details.any(
                      (e) =>
                          roomPattern.hasMatch(e) ||
                          RegExp(r'\d{1,2}\s*[-~－]\s*\d{1,2}').hasMatch(e),
                    )))) {
          flush();
        }
        current ??= _UniversityCandidate(day, block.bounds.top);
        current!.names.add(title.replaceAll(RegExp(r'^[,，.。\s]+'), ''));
      }
      if (current == null) continue;
      current!.details.add(raw);
      if (schedule != null) {
        final digits = schedule.group(1)!;
        final first = schedule.group(2) == null && digits.length == 2
            ? int.parse(digits[0])
            : int.parse(digits);
        final last = schedule.group(2) != null
            ? int.parse(schedule.group(2)!)
            : digits.length == 2
            ? int.parse(digits[1])
            : first;
        if (first >= 1 && last >= first && last <= 12) {
          current!.firstPeriod = first;
          current!.lastPeriod = last;
        }
      }
    }
    flush();
  }
  if (candidates.length < 5) return [];
  final known = candidates.where((e) => e.firstPeriod != null).toList();
  if (known.length < 4) return [];
  final output = <Lesson>[];
  for (final course in candidates) {
    final nearest = known.reduce(
      (a, b) =>
          (a.top - course.top).abs() <= (b.top - course.top).abs() ? a : b,
    );
    final first = course.firstPeriod ?? nearest.firstPeriod!;
    final last = course.lastPeriod ?? nearest.lastPeriod!;
    final detail = course.details.join('').replaceAll('－', '-');
    final weeks = RegExp(r'(\d{1,2})\s*[-~]\s*(\d{1,3})')
        .allMatches(detail)
        .map((e) {
          var start = int.parse(e.group(1)!);
          if (start > 20 && e.group(1)!.length == 2) start %= 10;
          return (start, int.parse(e.group(2)!));
        })
        .where(
          (range) => range.$1 >= 1 && range.$2 <= 20 && range.$1 <= range.$2,
        )
        .firstOrNull;
    final weekText = weeks == null
        ? '1-20'
        : '${weeks.$1}-${weeks.$2}${detail.contains('双周')
              ? '(双)'
              : detail.contains('单周')
              ? '(单)'
              : ''}';
    final roomMatch = roomPattern.firstMatch(detail);
    final room = roomMatch == null
        ? ''
        : roomMatch
              .group(0)!
              .replaceAll(RegExp(r'\s'), '')
              .replaceAll('－', '-')
              .replaceFirst('数', '教');
    var name = course.names
        .join('')
        .replaceAll(RegExp(r'\s'), '')
        .replaceAll('運情原理', '通信原理')
        .replaceAll('杜会', '社会');
    if (name.length < 3 || name.length > 45) continue;
    output.add(
      Lesson(
        id: 'ocr_${DateTime.now().microsecondsSinceEpoch}_${output.length}',
        name: name,
        room: room,
        weekday: course.weekday,
        start: universityPeriodSlots[first - 1].start,
        end: universityPeriodSlots[last - 1].end,
        weeks: weekText,
        color: name.runes.fold<int>(0, (sum, rune) => sum + rune) % 6,
      ),
    );
  }
  return output;
}

class _GridRow {
  const _GridRow(this.y, this.start, this.end);
  final double y;
  final String start;
  final String end;
}

class _GridCard {
  const _GridCard(this.day, this.row, this.name, this.room);
  final int day;
  final int row;
  final String name;
  final String room;
}

List<Lesson> _draftFromTimeGrid(List<OcrCell> cells, double width) {
  final clock = RegExp(r'^\d{1,2}[:：]\d{2}$');
  final wideClocks =
      cells
          .where(
            (e) =>
                e.bounds.right < width * .27 && clock.hasMatch(e.text.trim()),
          )
          .toList()
        ..sort((a, b) => a.bounds.center.dy.compareTo(b.bounds.center.dy));
  if (wideClocks.length >= 8 &&
      wideClocks.length.isEven &&
      wideClocks.first.bounds.right > width * .11) {
    final wide = _draftFromWideTimeGrid(cells, width, wideClocks);
    if (wide.isNotEmpty) return wide;
  }
  final clocks =
      cells
          .where(
            (e) =>
                e.bounds.right < width * .11 && clock.hasMatch(e.text.trim()),
          )
          .toList()
        ..sort((a, b) => a.bounds.center.dy.compareTo(b.bounds.center.dy));
  if (clocks.length < 8 || clocks.length.isOdd) return [];
  final rows = <_GridRow>[];
  for (var i = 0; i + 1 < clocks.length; i += 2) {
    final start = clocks[i].text.trim().replaceAll('：', ':').padLeft(5, '0');
    final end = clocks[i + 1].text.trim().replaceAll('：', ':').padLeft(5, '0');
    if (!validTime(start, end)) return [];
    rows.add(
      _GridRow(
        (clocks[i].bounds.center.dy + clocks[i + 1].bounds.center.dy) / 2,
        start,
        end,
      ),
    );
  }
  final left =
      clocks.map((e) => e.bounds.right).reduce((a, b) => a > b ? a : b) + 11;
  final dayWidth = (width - left) / 5;
  final groups = <String, List<OcrCell>>{};
  for (final cell in cells) {
    if (cell.bounds.left < left || cell.text.contains('午休')) continue;
    final x = cell.bounds.left;
    final day = ((x - left) / dayWidth).floor() + 1;
    if (day < 1 || day > 5) continue;
    var row = 0;
    var distance = double.infinity;
    for (var i = 0; i < rows.length; i++) {
      final delta = (cell.bounds.center.dy - rows[i].y).abs();
      if (delta < distance) {
        row = i;
        distance = delta;
      }
    }
    final rowSpacing = rows.length > 1 ? (rows[1].y - rows[0].y).abs() : 230.0;
    if (distance > rowSpacing * .55) continue;
    if (cell.bounds.height > rowSpacing * .36 && cell.text.length < 4) continue;
    groups.putIfAbsent('$day:$row', () => []).add(cell);
  }
  final cards = <_GridCard>[];
  final roomPattern = RegExp(r'^[\s|]*[@QO0]\s*([\w\u4e00-\u9fff]+[-－]\w+)');
  for (final entry in groups.entries) {
    final parts = entry.key.split(':').map(int.parse).toList();
    final items = entry.value
      ..sort((a, b) => a.bounds.top.compareTo(b.bounds.top));
    final names = <String>[];
    var room = '';
    for (final item in items) {
      for (final raw in item.text.split('\n')) {
        final line = raw.trim().replaceFirst(RegExp(r'^[|丨]'), '').trim();
        if (line.isEmpty) continue;
        final match = roomPattern.firstMatch(line);
        if (match != null) {
          room = match.group(1)!.replaceAll('－', '-');
        } else if (!RegExp(r'^\d{1,2}$').hasMatch(line)) {
          names.add(line);
        }
      }
    }
    if (names.isEmpty) continue;
    final name = names.join('').replaceAll(RegExp(r'[|丨\s]'), '');
    if (name.length < 2 || name.length > 24) continue;
    cards.add(_GridCard(parts[0], parts[1], name, room));
  }
  cards.sort((a, b) {
    final day = a.day.compareTo(b.day);
    return day != 0 ? day : a.row.compareTo(b.row);
  });
  String normalized(String text) => text
      .replaceAll('數', '数')
      .replaceAll('礎', '础')
      .replaceAll('論', '论')
      .replaceAll('處', '处')
      .replaceAll('場', '场');
  final result = <Lesson>[];
  for (var i = 0; i < cards.length; i++) {
    final card = cards[i];
    var lastRow = card.row;
    var name = normalized(card.name);
    for (var j = i + 1; j < cards.length; j++) {
      final next = cards[j];
      if (next.day != card.day || next.row != lastRow + 1) break;
      final nextName = normalized(next.name);
      final sameName =
          nextName == name ||
          (nextName.length >= 3 &&
              name.length >= 3 &&
              (nextName.startsWith(name) || name.startsWith(nextName)) &&
              (nextName.length - name.length).abs() <= 2);
      if (!sameName || next.room != card.room) break;
      if (nextName.length > name.length) name = nextName;
      lastRow = next.row;
      i = j;
    }
    final color = name.runes.fold<int>(0, (sum, rune) => sum + rune) % 6;
    result.add(
      Lesson(
        id: 'ocr_${DateTime.now().microsecondsSinceEpoch}_${result.length}',
        name: name,
        room: card.room,
        weekday: card.day,
        start: rows[card.row].start,
        end: rows[lastRow].end,
        weeks: '1-20',
        color: color,
      ),
    );
  }
  return result;
}

List<Lesson> _draftFromWideTimeGrid(
  List<OcrCell> cells,
  double width,
  List<OcrCell> clocks,
) {
  final rows = <_GridRow>[];
  for (var i = 0; i + 1 < clocks.length; i += 2) {
    final start = clocks[i].text.trim().replaceAll('：', ':').padLeft(5, '0');
    final end = clocks[i + 1].text.trim().replaceAll('：', ':').padLeft(5, '0');
    if (!validTime(start, end)) return [];
    rows.add(
      _GridRow(
        (clocks[i].bounds.center.dy + clocks[i + 1].bounds.center.dy) / 2,
        start,
        end,
      ),
    );
  }
  if (rows.length < 4) return [];
  final spacing = (rows[1].y - rows[0].y).abs();
  final left = clocks.map((e) => e.bounds.right).reduce(mathMax) + 17;
  final header = cells.where((e) {
    final label = e.text.trim().replaceAll(RegExp(r'[,，\s]'), '');
    return e.bounds.left > left &&
        e.bounds.center.dy < rows.first.y - spacing * .52 &&
        e.bounds.center.dy > rows.first.y - spacing * 1.45 &&
        RegExp(r'^[今一二三四五六日天1-7]{1,2}$').hasMatch(label);
  }).toList()..sort((a, b) => a.bounds.center.dx.compareTo(b.bounds.center.dx));
  final columns = <double>[];
  for (final cell in header) {
    if (columns.isEmpty ||
        cell.bounds.center.dx - columns.last > spacing * .22) {
      columns.add(cell.bounds.center.dx);
    }
  }
  final dayCount = columns.length >= 5 ? columns.length.clamp(5, 7) : 7;
  final inferredDayWidth = (width - left) / dayCount;
  final groups = <String, List<OcrCell>>{};
  for (final cell in cells) {
    if (cell.bounds.left < left ||
        cell.bounds.top < rows.first.y - spacing * .60 ||
        cell.bounds.top > rows.last.y + spacing * .35) {
      continue;
    }
    final x = cell.bounds.center.dx;
    var day = 1;
    if (columns.length >= 5) {
      var closest = double.infinity;
      for (var i = 0; i < dayCount; i++) {
        final distance = (x - columns[i]).abs();
        if (distance < closest) {
          closest = distance;
          day = i + 1;
        }
      }
    } else {
      day = ((x - left) / inferredDayWidth).floor().clamp(0, 6) + 1;
    }
    var row = 0;
    var closest = double.infinity;
    for (var i = 0; i < rows.length; i++) {
      final distance = (cell.bounds.center.dy - rows[i].y).abs();
      if (distance < closest) {
        closest = distance;
        row = i;
      }
    }
    if (closest > spacing * .56) continue;
    groups.putIfAbsent('$day:$row', () => []).add(cell);
  }
  final output = <Lesson>[];
  for (var day = 1; day <= dayCount; day++) {
    String? pendingName;
    var pendingRoom = '';
    var firstRow = 0;
    var lastRow = 0;
    void flush() {
      if (pendingName == null || pendingName.length < 2) return;
      final name = pendingName.replaceAll(RegExp(r'[|丨\s]'), '');
      output.add(
        Lesson(
          id: 'ocr_${DateTime.now().microsecondsSinceEpoch}_${output.length}',
          name: name,
          room: pendingRoom,
          weekday: day,
          start: rows[firstRow].start,
          end: rows[lastRow].end,
          weeks: '1-20',
          color: name.runes.fold<int>(0, (sum, rune) => sum + rune) % 6,
        ),
      );
    }

    for (var row = 0; row < rows.length; row++) {
      final items = groups['$day:$row'];
      if (items == null) continue;
      items.sort((a, b) => a.bounds.top.compareTo(b.bounds.top));
      final nameParts = <String>[];
      final roomParts = <String>[];
      for (final item in items) {
        final parts = item.text
            .split('\n')
            .map((raw) => raw.trim().replaceAll(RegExp(r'^[|丨]'), '').trim())
            .where(
              (part) => part.isNotEmpty && !RegExp(r'^\d{1,2}$').hasMatch(part),
            )
            .toList();
        final marker = RegExp(
          r'楼|教室|校区|东区|西区|南区|北区|礼堂|泳池|座位|球馆|^[A-Za-z]\d|^\d{2,}|[A-Za-z]\d{2,}|[-－]$',
        );
        final roomIndex = parts.indexWhere(marker.hasMatch);
        if (roomIndex < 0) {
          nameParts.addAll(parts);
        } else if (roomIndex == 0 || parts.length <= 2) {
          roomParts.addAll(parts);
        } else {
          nameParts.addAll(parts.take(roomIndex));
          roomParts.addAll(parts.skip(roomIndex));
        }
      }
      final name = nameParts.join('').replaceAll(RegExp(r'[|丨\s]'), '');
      final room = roomParts.join('').replaceAll(RegExp(r'\s'), '');
      if (name.isNotEmpty && name.length >= 2) {
        if (pendingName == name &&
            row == lastRow + 1 &&
            (pendingRoom.isEmpty || room.isEmpty || pendingRoom == room)) {
          lastRow = row;
          if (room.isNotEmpty) pendingRoom = room;
        } else {
          flush();
          pendingName = name;
          pendingRoom = room;
          firstRow = row;
          lastRow = row;
        }
      } else if (room.isNotEmpty && pendingName != null && row <= lastRow + 1) {
        pendingRoom = room;
        lastRow = row;
      }
    }
    flush();
  }
  return output;
}

double mathMax(double a, double b) => a > b ? a : b;
