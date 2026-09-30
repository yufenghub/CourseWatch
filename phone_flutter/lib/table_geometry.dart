import 'dart:math' as math;
import 'dart:typed_data';
import 'dart:ui';

class GridText {
  const GridText(this.text, this.bounds);
  final String text;
  final Rect bounds;
}

class TablePeriod {
  const TablePeriod(this.top, this.bottom, this.start, this.end);
  final double top, bottom;
  final String start, end;
}

class CourseBox {
  const CourseBox(this.bounds, this.weekday, this.first, this.last);
  final Rect bounds;
  final int weekday, first, last;
}

class TableGeometry {
  const TableGeometry(this.periods, this.boxes, {required this.hasClockTimes});
  final List<TablePeriod> periods;
  final List<CourseBox> boxes;
  final bool hasClockTimes;
}

/// Reads continuous border strokes, not text bounding boxes. Horizontal edges
/// are measured separately in each column so a merged cell stays one region.
TableGeometry? detectCourseTable(
  Uint8List rgba,
  int width,
  int height,
  List<GridText> text,
) {
  if (width < 100 || height < 100 || rgba.length < width * height * 4) {
    return null;
  }
  final pixels = _Pixels(rgba, width, height);
  final headers = <(int, Rect)>[];
  final dayPattern = RegExp(r'(?:星期|周)([一二三四五六日天1-7])');
  for (final item in text) {
    final value = item.text.replaceAll(RegExp(r'\s'), '');
    if (value.contains('节') || value.length > 45) continue;
    for (final match in dayPattern.allMatches(value)) {
      final mark = match.group(1)!;
      final day =
          int.tryParse(mark) ??
          '一二三四五六日'.indexOf(mark.replaceAll('天', '日')) + 1;
      final bounds = Rect.fromLTRB(
        item.bounds.left + item.bounds.width * match.start / value.length,
        item.bounds.top,
        item.bounds.left + item.bounds.width * match.end / value.length,
        item.bounds.bottom,
      );
      if (day >= 1 && day <= 7) headers.add((day, bounds));
    }
  }
  // A date or course detail can contain a weekday too. Only retain a header row.
  if (headers.isNotEmpty) {
    final counts = headers
        .map(
          (h) => headers
              .where((e) => (e.$2.center.dy - h.$2.center.dy).abs() < 20)
              .length,
        )
        .toList();
    final anchor = counts.indexOf(counts.reduce(math.max));
    final y = headers[anchor].$2.center.dy;
    headers.removeWhere((h) => (h.$2.center.dy - y).abs() >= 20);
    headers.sort((a, b) => a.$2.center.dx.compareTo(b.$2.center.dx));
  }
  final clocks = <GridText>[];
  final clockPattern = RegExp(r'^\d{1,2}[:：]\d{2}$');
  for (final item in text) {
    if (item.bounds.right < width * .27 &&
        clockPattern.hasMatch(item.text.trim())) {
      clocks.add(item);
    }
  }
  clocks.sort((a, b) => a.bounds.center.dy.compareTo(b.bounds.center.dy));
  if (headers.length < 2 && clocks.length < 8) return null;

  final headerBottom = headers.isEmpty
      ? 0.0
      : headers.map((h) => h.$2.bottom).reduce(math.max);
  final footer = text
      .where(
        (t) =>
            t.bounds.top > headerBottom &&
            RegExp(r'停.?补.?课|实践课.*信息').hasMatch(t.text),
      )
      .map((t) => t.bounds.top)
      .toList();
  final bottom = footer.isEmpty ? height - 1.0 : footer.reduce(math.min) - 2;
  final scanTop = headers.isEmpty ? 0 : headerBottom.round();
  final vertical = pixels.edges(
    true,
    0,
    width - 1,
    scanTop,
    bottom.round(),
    .48,
  );
  // A screenshot can end exactly on the rightmost border. There is no pixel
  // outside the image to compare against, so complete that edge only when it
  // continues the regular spacing of at least four detected day boundaries.
  if (vertical.length >= 4) {
    final spacing = vertical.last - vertical[vertical.length - 2];
    if ((width - 1 - vertical.last - spacing).abs() < spacing * .12 &&
        vertical[vertical.length - 2] - vertical[vertical.length - 3] >
            spacing * .88) {
      vertical.add(width - 1.0);
    }
  }
  final boundaries = <double>[];
  final days = <int>[];
  if (headers.length >= 2) {
    final mapped = <int, int>{};
    for (final header in headers) {
      final index = vertical.indexWhere((x) => x > header.$2.center.dx) - 1;
      if (index < 0 || index + 1 >= vertical.length) continue;
      final span = vertical[index + 1] - vertical[index];
      if (span < width * .055) continue;
      if (mapped.containsKey(index) && mapped[index] != header.$1) return null;
      mapped[index] = header.$1;
    }
    if (mapped.length < 2) return null;
    final indices = mapped.keys.toList()..sort();
    var first = indices.first, last = indices.last;
    final widths = indices.map((i) => vertical[i + 1] - vertical[i]).toList()
      ..sort();
    final spacing = widths[widths.length ~/ 2];
    bool isDayColumn(int i) =>
        i >= 0 &&
        i + 1 < vertical.length &&
        ((vertical[i + 1] - vertical[i]) - spacing).abs() < spacing * .18;
    while (isDayColumn(first - 1)) {
      first--;
    }
    while (isDayColumn(last + 1)) {
      last++;
    }
    final anchor = indices.first;
    int inferred(int column) => (mapped[anchor]! - 1 + column - anchor) % 7 + 1;
    final sequential = mapped.entries.every((e) => e.value == inferred(e.key));
    for (var column = first; column <= last; column++) {
      final day = mapped[column] ?? (sequential ? inferred(column) : 0);
      if (day == 0) {
        return null; // Never invent a day in a custom weekday order.
      }
      if (!isDayColumn(column)) return null;
      boundaries.add(vertical[column]);
      days.add(day);
    }
    boundaries.add(vertical[last + 1]);
  } else {
    final clockRight = clocks.map((t) => t.bounds.right).reduce(math.max);
    final edges = vertical.where((x) => x >= clockRight - 4).toList();
    // Headerless screenshots need five or seven genuinely regular day columns.
    for (final count in [7, 5]) {
      for (var offset = 0; offset + count < edges.length; offset++) {
        final run = edges.sublist(offset, offset + count + 1);
        final spacing = (run.last - run.first) / count;
        if (spacing < width * .07 ||
            run.first > width * .29 ||
            run.last < width * .85) {
          continue;
        }
        if (List.generate(
          count,
          (i) => ((run[i + 1] - run[i]) - spacing).abs(),
        ).every((error) => error < spacing * .12)) {
          boundaries.addAll(run);
          days.addAll(List.generate(count, (i) => i + 1));
          break;
        }
      }
      if (boundaries.isNotEmpty) break;
    }
    if (boundaries.isEmpty) return null;
  }
  final left = boundaries.first;
  if (left < 12) return null;
  final labelLeft = math.max(2, (left * .48).round());
  final horizontal = pixels.edges(
    false,
    scanTop,
    bottom.round(),
    labelLeft,
    left.round() - 3,
    .75,
  );
  final periods = <TablePeriod>[];
  final hasClocks = clocks.length >= 8;
  if (hasClocks) {
    if (clocks.length.isOdd) return null;
    for (var i = 0; i + 1 < clocks.length; i += 2) {
      final start = clocks[i].text.trim().replaceAll('：', ':').padLeft(5, '0');
      final end = clocks[i + 1].text
          .trim()
          .replaceAll('：', ':')
          .padLeft(5, '0');
      if (start.compareTo(end) >= 0) return null;
      final y =
          (clocks[i].bounds.center.dy + clocks[i + 1].bounds.center.dy) / 2;
      final above = horizontal.where((edge) => edge < y).toList();
      final below = horizontal.where((edge) => edge > y).toList();
      if (above.isEmpty || below.isEmpty) return null;
      if (periods.isNotEmpty && above.last < periods.last.bottom - 4) {
        return null;
      }
      periods.add(TablePeriod(above.last, below.first, start, end));
    }
  } else {
    final morning = text
        .where((t) => t.text.trim() == '早晨' && t.bounds.left < left)
        .firstOrNull;
    final firstLabel = text
        .where(
          (t) =>
              t.bounds.left < left &&
              RegExp(r'第\s*1\s*节').hasMatch(t.text.replaceAll('\n', '')),
        )
        .firstOrNull;
    if (morning == null && firstLabel == null) return null;
    final firstY = morning?.bounds.bottom ?? firstLabel!.bounds.top;
    final startEdges = horizontal.where((edge) => edge >= firstY - 5).toList();
    if (startEdges.length < 5 || startEdges.length > 13) return null;
    for (var i = 0; i + 1 < startEdges.length; i++) {
      if (startEdges[i + 1] - startEdges[i] < 20) continue;
      periods.add(TablePeriod(startEdges[i], startEdges[i + 1], '', ''));
    }
  }
  if (periods.length < 4 || periods.length > 24) return null;
  final boxes = <CourseBox>[];
  for (var column = 0; column < days.length; column++) {
    final x1 = boundaries[column], x2 = boundaries[column + 1];
    final edges = pixels.edges(
      false,
      periods.first.top.round(),
      periods.last.bottom.round(),
      x1.round() + 5,
      x2.round() - 5,
      .80,
    );
    var first = 0;
    for (var row = 0; row < periods.length; row++) {
      final boundary = periods[row].bottom;
      final separated =
          row == periods.length - 1 ||
          edges.any((y) => (y - boundary).abs() <= 4) ||
          periods[row + 1].top - boundary > 8;
      if (!separated) continue;
      boxes.add(
        CourseBox(
          Rect.fromLTRB(x1, periods[first].top, x2, boundary),
          days[column],
          first,
          row,
        ),
      );
      first = row + 1;
    }
  }
  return TableGeometry(periods, boxes, hasClockTimes: hasClocks);
}

class _Pixels {
  _Pixels(this.rgba, this.width, this.height);
  final Uint8List rgba;
  final int width, height;
  int light(int x, int y) {
    final i = (y * width + x) * 4;
    return (rgba[i] * 77 + rgba[i + 1] * 150 + rgba[i + 2] * 29) >> 8;
  }

  List<double> edges(
    bool vertical,
    int from,
    int to,
    int spanFrom,
    int spanTo,
    double fraction,
  ) {
    final size = vertical ? width : height;
    final spanSize = vertical ? height : width;
    from = from.clamp(1, size - 2);
    to = to.clamp(from, size - 2);
    spanFrom = spanFrom.clamp(0, spanSize - 1);
    spanTo = spanTo.clamp(spanFrom, spanSize - 1);
    final step = math.max(1, (spanTo - spanFrom) ~/ 500);
    final hits = <int>[];
    for (var p = from; p <= to; p++) {
      var count = 0, total = 0;
      final lo = math.max(0, p - 4), hi = math.min(size - 1, p + 4);
      for (var s = spanFrom; s <= spanTo; s += step) {
        final center = vertical ? light(p, s) : light(s, p);
        final before = vertical ? light(lo, s) : light(s, lo);
        final after = vertical ? light(hi, s) : light(s, hi);
        if ((!vertical && (before - after).abs() >= 18) ||
            ((center - before).abs() >= 18 &&
                (center - after).abs() >= 18 &&
                (center - before) * (center - after) > 0)) {
          count++;
        }
        total++;
      }
      if (count >= total * fraction) hits.add(p);
    }
    final output = <double>[];
    for (var i = 0; i < hits.length; i++) {
      final first = hits[i];
      var last = first;
      while (i + 1 < hits.length && hits[i + 1] - last <= 7) {
        last = hits[++i];
      }
      output.add((first + last) / 2);
    }
    return output;
  }
}
