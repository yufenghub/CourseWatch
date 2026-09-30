import 'dart:math' as math;
import 'package:flutter/material.dart';
import 'app_theme.dart';
import 'schedule.dart';

const gridBackground = canvas;
const gridLine = Color(0xFFE2E9E7);
int _minutes(String time) {
  final parts = time.split(':');
  return int.parse(parts[0]) * 60 + int.parse(parts[1]);
}

int _firstRow(Lesson lesson, List<PeriodSlot> slots) {
  final start = _minutes(lesson.start);
  for (var i = 0; i < slots.length; i++) {
    if (start < _minutes(slots[i].end)) {
      if (i > 0 && start < _minutes(slots[i].start)) {
        final previousGap = start - _minutes(slots[i - 1].end);
        final nextGap = _minutes(slots[i].start) - start;
        return previousGap <= nextGap ? i - 1 : i;
      }
      return i;
    }
  }
  return slots.length - 1;
}

int _lastRow(Lesson lesson, List<PeriodSlot> slots) {
  for (var i = slots.length - 1; i >= 0; i--) {
    if (_minutes(lesson.end) > _minutes(slots[i].start)) return i;
  }
  return 0;
}

class GridPlacement {
  const GridPlacement(
    this.lesson,
    this.first,
    this.last,
    this.lane,
    this.lanes,
  );
  final Lesson lesson;
  final int first;
  final int last;
  final int lane;
  final int lanes;
}

List<GridPlacement> layoutDay(
  List<Lesson> lessons, {
  List<PeriodSlot> slots = defaultPeriodSlots,
}) {
  final sorted = [...lessons]..sort((a, b) => a.start.compareTo(b.start));
  final results = <GridPlacement>[];
  var group = <(Lesson, int, int, int)>[];
  var laneEnds = <int>[];
  var groupEnd = -1;
  void flush() {
    for (final item in group) {
      results.add(
        GridPlacement(item.$1, item.$2, item.$3, item.$4, laneEnds.length),
      );
    }
    group = [];
    laneEnds = [];
    groupEnd = -1;
  }

  for (final lesson in sorted) {
    final begin = _minutes(lesson.start);
    final end = _minutes(lesson.end);
    if (group.isNotEmpty && begin >= groupEnd) flush();
    var lane = laneEnds.indexWhere((occupiedUntil) => occupiedUntil <= begin);
    if (lane < 0) {
      lane = laneEnds.length;
      laneEnds.add(end);
    } else {
      laneEnds[lane] = end;
    }
    final first = _firstRow(lesson, slots);
    group.add((lesson, first, math.max(first, _lastRow(lesson, slots)), lane));
    groupEnd = math.max(groupEnd, end);
  }
  if (group.isNotEmpty) flush();
  return results;
}

class WeekGrid extends StatelessWidget {
  const WeekGrid({
    super.key,
    required this.schedule,
    required this.monday,
    required this.semesterName,
    required this.onPrevious,
    required this.onNext,
    required this.onLesson,
    required this.onEmpty,
    required this.onCopy,
    required this.onConfigureTimes,
    required this.onConfigureDays,
    this.onFindCourses,
  });
  final Schedule schedule;
  final DateTime monday;
  final String semesterName;
  final VoidCallback onPrevious;
  final VoidCallback onNext;
  final ValueChanged<Lesson> onLesson;
  final void Function(int weekday, String start, String end) onEmpty;
  final ValueChanged<Lesson> onCopy;
  final VoidCallback onConfigureTimes;
  final VoidCallback onConfigureDays;
  final VoidCallback? onFindCourses;

  @override
  Widget build(BuildContext context) {
    final week = schedule.weekFor(monday);
    final slots = schedule.periods;
    final days = schedule.visibleWeekdays;
    final screen = MediaQuery.sizeOf(context).width;
    const labelWidth = 47.0;
    final dayWidth = math.max(
      60.0,
      (screen - labelWidth) / math.min(5, days.length),
    );
    const rowHeight = 66.0;
    const headerHeight = 50.0;
    const breakHeight = 20.0;
    double rowTop(int row) {
      var breaks = 0;
      for (var i = 1; i <= row; i++) {
        if (slots[i].section != slots[i - 1].section) breaks++;
      }
      return headerHeight + row * rowHeight + breaks * breakHeight;
    }

    final totalWidth = labelWidth + dayWidth * days.length;
    final totalHeight = rowTop(slots.length - 1) + rowHeight;
    return ColoredBox(
      color: gridBackground,
      child: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(14, 11, 14, 12),
            child: Row(
              children: [
                IconButton(
                  onPressed: onPrevious,
                  icon: const Icon(
                    Icons.arrow_back_ios_new,
                    color: Color(0xFF667C80),
                  ),
                ),
                Expanded(
                  child: Column(
                    children: [
                      Text(
                        week > 0 ? '第 $week 周' : '学期前',
                        style: const TextStyle(
                          color: Color(0xFF183239),
                          fontSize: 21,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                      Text(
                        '$semesterName  ·  ${monday.month}/${monday.day} — ${monday.add(const Duration(days: 6)).month}/${monday.add(const Duration(days: 6)).day}',
                        style: const TextStyle(
                          color: Color(0xFF667C80),
                          fontSize: 11,
                        ),
                      ),
                    ],
                  ),
                ),
                IconButton(
                  onPressed: onNext,
                  icon: const Icon(
                    Icons.arrow_forward_ios,
                    color: Color(0xFF667C80),
                  ),
                ),
              ],
            ),
          ),
          if (schedule.lessons.isNotEmpty &&
              !days.any(
                (day) => schedule
                    .plannedOnDay(monday.add(Duration(days: day - 1)))
                    .isNotEmpty,
              ))
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 14),
              child: Row(
                children: [
                  const Expanded(
                    child: Text(
                      '本周没有安排课程，请核对第一教学周日期和上课周数。',
                      style: TextStyle(color: muted, fontSize: 12),
                    ),
                  ),
                  if (onFindCourses != null)
                    TextButton(
                      onPressed: onFindCourses,
                      child: const Text('查看有课周'),
                    ),
                ],
              ),
            ),
          Expanded(
            child: SingleChildScrollView(
              scrollDirection: Axis.horizontal,
              child: SingleChildScrollView(
                child: SizedBox(
                  width: totalWidth,
                  height: totalHeight,
                  child: Stack(
                    children: [
                      for (var column = 0; column < days.length; column++)
                        Positioned(
                          left: labelWidth + column * dayWidth,
                          top: 0,
                          width: dayWidth,
                          height: headerHeight,
                          child: InkWell(
                            onTap: onConfigureDays,
                            child: Container(
                              decoration: const BoxDecoration(
                                border: Border(
                                  left: BorderSide(color: gridLine),
                                  bottom: BorderSide(color: gridLine),
                                ),
                              ),
                              child: Column(
                                mainAxisAlignment: MainAxisAlignment.center,
                                children: [
                                  Text(
                                    '周${weekdayNames[days[column] - 1]}',
                                    style: TextStyle(
                                      color:
                                          monday
                                                      .add(
                                                        Duration(
                                                          days:
                                                              days[column] - 1,
                                                        ),
                                                      )
                                                      .day ==
                                                  DateTime.now().day &&
                                              monday
                                                      .add(
                                                        Duration(
                                                          days:
                                                              days[column] - 1,
                                                        ),
                                                      )
                                                      .month ==
                                                  DateTime.now().month
                                          ? const Color(0xFF087E78)
                                          : const Color(0xFF183239),
                                      fontSize: 13,
                                      fontWeight: FontWeight.w700,
                                    ),
                                  ),
                                  Text(
                                    '${monday.add(Duration(days: days[column] - 1)).month}/${monday.add(Duration(days: days[column] - 1)).day}',
                                    style: const TextStyle(
                                      color: Color(0xFF667C80),
                                      fontSize: 11,
                                    ),
                                  ),
                                  if (schedule.isHoliday(
                                    monday.add(
                                      Duration(days: days[column] - 1),
                                    ),
                                  ))
                                    const Text(
                                      '休假',
                                      style: TextStyle(
                                        color: muted,
                                        fontSize: 9,
                                      ),
                                    ),
                                ],
                              ),
                            ),
                          ),
                        ),
                      for (var row = 0; row < slots.length; row++) ...[
                        Positioned(
                          left: 0,
                          top: rowTop(row),
                          width: labelWidth,
                          height: rowHeight,
                          child: InkWell(
                            onTap: onConfigureTimes,
                            child: Container(
                              decoration: const BoxDecoration(
                                border: Border(
                                  bottom: BorderSide(color: gridLine),
                                ),
                              ),
                              padding: const EdgeInsets.symmetric(
                                horizontal: 2,
                              ),
                              child: Column(
                                mainAxisAlignment: MainAxisAlignment.center,
                                children: [
                                  Text(
                                    '${row + 1}',
                                    style: const TextStyle(
                                      color: Color(0xFF183239),
                                      fontSize: 13,
                                      fontWeight: FontWeight.w700,
                                      height: 1,
                                    ),
                                  ),
                                  Text(
                                    slots[row].start,
                                    style: const TextStyle(
                                      color: Color(0xFF667C80),
                                      fontSize: 9,
                                      height: 1.1,
                                    ),
                                  ),
                                  Text(
                                    slots[row].end,
                                    style: const TextStyle(
                                      color: Color(0xFF667C80),
                                      fontSize: 9,
                                      height: 1.1,
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          ),
                        ),
                        for (var column = 0; column < days.length; column++)
                          Positioned(
                            left: labelWidth + column * dayWidth,
                            top: rowTop(row),
                            width: dayWidth,
                            height: rowHeight,
                            child: DragTarget<Lesson>(
                              onAcceptWithDetails: (details) {
                                final source = details.data;
                                if (source.weekday == days[column] &&
                                    source.start == slots[row].start) {
                                  return;
                                }
                                final placement = layoutDay([
                                  source,
                                ], slots: slots).single;
                                final last = math.min(
                                  slots.length - 1,
                                  row + placement.last - placement.first,
                                );
                                onCopy(
                                  source.copyWith(
                                    id: '${DateTime.now().microsecondsSinceEpoch}',
                                    weekday: days[column],
                                    start: slots[row].start,
                                    end: slots[last].end,
                                  ),
                                );
                                ScaffoldMessenger.of(context).showSnackBar(
                                  SnackBar(
                                    content: Text(
                                      '已复制到周${weekdayNames[days[column] - 1]}第 ${row + 1} 节',
                                    ),
                                  ),
                                );
                              },
                              builder: (context, candidates, _) => InkWell(
                                onTap: () => onEmpty(
                                  days[column],
                                  slots[row].start,
                                  slots[row].end,
                                ),
                                child: Container(
                                  decoration: BoxDecoration(
                                    color: candidates.isEmpty
                                        ? gridBackground
                                        : const Color(0xFFD9F4EB),
                                    border: const Border(
                                      left: BorderSide(color: gridLine),
                                      bottom: BorderSide(color: gridLine),
                                    ),
                                  ),
                                ),
                              ),
                            ),
                          ),
                        if (row > 0 &&
                            slots[row].section != slots[row - 1].section)
                          Positioned(
                            left: 0,
                            top: rowTop(row) - breakHeight,
                            width: totalWidth,
                            height: breakHeight,
                            child: ColoredBox(
                              color: const Color(0xFFF0F4F2),
                              child: Center(
                                child: Text(
                                  slots[row].section == 'afternoon'
                                      ? '午休'
                                      : '晚间',
                                  style: const TextStyle(
                                    color: Color(0xFF667C80),
                                    fontSize: 10,
                                  ),
                                ),
                              ),
                            ),
                          ),
                      ],
                      for (var column = 0; column < days.length; column++)
                        for (final placement in layoutDay(
                          schedule.plannedOnDay(
                            monday.add(Duration(days: days[column] - 1)),
                          ),
                          slots: slots,
                        ))
                          Positioned(
                            left:
                                labelWidth +
                                column * dayWidth +
                                1 +
                                placement.lane *
                                    (dayWidth - 2) /
                                    placement.lanes,
                            top: rowTop(placement.first) + 1,
                            width: (dayWidth - 2) / placement.lanes - 1,
                            height:
                                rowTop(placement.last) +
                                rowHeight -
                                rowTop(placement.first) -
                                2,
                            child: LongPressDraggable<Lesson>(
                              data: placement.lesson,
                              feedback: Material(
                                color: Colors.transparent,
                                child: SizedBox(
                                  width: dayWidth - 8,
                                  height: math.min(
                                    110,
                                    (placement.last - placement.first + 1) *
                                            rowHeight -
                                        6,
                                  ),
                                  child: IgnorePointer(
                                    child: _CourseBlock(
                                      lesson: placement.lesson,
                                      onTap: () {},
                                    ),
                                  ),
                                ),
                              ),
                              childWhenDragging: Opacity(
                                opacity: .25,
                                child: _CourseBlock(
                                  lesson: placement.lesson,
                                  onTap: () {},
                                ),
                              ),
                              child: _CourseBlock(
                                lesson: placement.lesson,
                                onTap: () => onLesson(placement.lesson),
                              ),
                            ),
                          ),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _CourseBlock extends StatelessWidget {
  const _CourseBlock({required this.lesson, required this.onTap});
  final Lesson lesson;
  final VoidCallback onTap;
  @override
  Widget build(BuildContext context) {
    final accent =
        lessonAccents[lesson.color.clamp(0, lessonAccents.length - 1)];
    return Material(
      color: Color.lerp(gridBackground, accent, .16),
      borderRadius: BorderRadius.circular(3),
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(3),
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 2, vertical: 2),
          child: Column(
            mainAxisAlignment: MainAxisAlignment.center,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Text(
                lesson.name,
                textAlign: TextAlign.center,
                maxLines: 3,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(
                  color: Color.lerp(accent, const Color(0xFF183239), .36),
                  fontSize: 11.5,
                  fontWeight: FontWeight.w800,
                  height: 1.12,
                ),
              ),
              const SizedBox(height: 3),
              Text(
                lesson.room.isEmpty ? '地点待填' : '@${lesson.room}',
                textAlign: TextAlign.center,
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(
                  color: Color.lerp(accent, const Color(0xFF183239), .44),
                  fontSize: 9.5,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
