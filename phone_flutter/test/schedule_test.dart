import 'dart:convert';
import 'dart:io';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter/material.dart';
import 'package:coursewatch_phone/schedule.dart';
import 'package:coursewatch_phone/screenshot_import.dart';
import 'package:coursewatch_phone/structured_import.dart';
import 'package:coursewatch_phone/public_online_import.dart';
import 'package:coursewatch_phone/calendar_export.dart';
import 'package:coursewatch_phone/calendar_import.dart';
import 'package:coursewatch_phone/week_grid.dart';
import 'package:coursewatch_phone/watch_qr_scan.dart';
import 'package:coursewatch_phone/schedule_store.dart';

void main() {
  test('当天全部下课后显示明日课程，跨午夜恢复今日课程', () {
    final schedule = Schedule(
      semesterStart: DateTime(2026, 8, 31),
      skipHolidays: false,
      lessons: const [
        Lesson(
          id: 'monday',
          name: '周一课',
          room: 'A101',
          weekday: 1,
          start: '08:00',
          end: '09:35',
          weeks: '1-20',
        ),
        Lesson(
          id: 'tuesday',
          name: '周二课',
          room: 'A102',
          weekday: 2,
          start: '09:50',
          end: '10:35',
          weeks: '1-20',
        ),
      ],
    );
    expect(
      schedule.dailyListDate(DateTime(2026, 8, 31, 9, 34)),
      DateTime(2026, 8, 31),
    );
    expect(
      schedule.dailyListDate(DateTime(2026, 8, 31, 9, 35)),
      DateTime(2026, 9, 1),
    );
    expect(
      schedule.dailyListDate(DateTime(2026, 9, 1, 0, 0)),
      DateTime(2026, 9, 1),
    );
    expect(
      schedule.onDay(schedule.dailyListDate(DateTime(2026, 9, 1, 0))).single.id,
      'tuesday',
    );
  });
  test('首页在开课十分钟后切换下一节，其他查询仍可显示当前课程', () {
    final schedule = Schedule(
      semesterStart: DateTime(2026, 8, 31),
      skipHolidays: false,
      lessons: const [
        Lesson(
          id: 'first',
          name: '第一节',
          room: 'A101',
          weekday: 1,
          start: '08:00',
          end: '09:35',
          weeks: '1-20',
        ),
        Lesson(
          id: 'second',
          name: '第二节',
          room: 'A102',
          weekday: 1,
          start: '09:50',
          end: '10:35',
          weeks: '1-20',
        ),
      ],
    );
    expect(
      schedule
          .nextLesson(
            DateTime(2026, 8, 31, 8, 9),
            switchAfterStart: const Duration(minutes: 10),
          )
          ?.id,
      'first',
    );
    expect(
      schedule
          .nextLesson(
            DateTime(2026, 8, 31, 8, 10),
            switchAfterStart: const Duration(minutes: 10),
          )
          ?.id,
      'second',
    );
    expect(schedule.nextLesson(DateTime(2026, 8, 31, 8, 10))?.id, 'first');
  });
  test('法定假期跳课与手表同步信息', () {
    final lesson = Lesson(
      id: 'holiday',
      name: '实验课',
      room: 'A101',
      weekday: 4,
      start: '08:00',
      end: '09:35',
      weeks: '5-5',
    );
    final schedule = Schedule(
      semesterStart: DateTime(2026, 8, 31),
      lessons: [lesson],
    );
    expect(schedule.onDay(DateTime(2026, 10, 1)), isEmpty);
    expect(widgetEventsForSchedule(schedule, DateTime(2026, 9, 28)), isEmpty);
    expect(
      schedule.toCalendarIcs(teachingWeeks: 5),
      isNot(contains('SUMMARY:实验课')),
    );
    final watch = schedule.toWatchMarkdown();
    expect(watch, contains('skip_holidays: true'));
    expect(watch, contains('2026-10-01'));
    expect(parseScheduleFile(watch).onDay(DateTime(2026, 10, 1)), isEmpty);
    expect(
      schedule.copyWith(skipHolidays: false).onDay(DateTime(2026, 10, 1)),
      hasLength(1),
    );
  });
  test('桌面卡片事件按时间排序并遵守单双周', () {
    final schedule = Schedule(
      semesterStart: DateTime(2026, 8, 31),
      skipHolidays: false,
      lessons: const [
        Lesson(
          id: 'one',
          name: '第一门',
          room: '教4-413',
          weekday: 1,
          start: '08:00',
          end: '09:35',
          weeks: '5-5',
        ),
        Lesson(
          id: 'two',
          name: '第二门',
          room: '教4-414',
          weekday: 2,
          start: '09:00',
          end: '09:45',
          weeks: '5-6(双)',
        ),
      ],
    );
    final events = widgetEventsForSchedule(schedule, DateTime(2026, 9, 28, 7));
    expect(events.map((event) => event['title']), ['第一门', '第二门']);
    expect(
      DateTime.fromMillisecondsSinceEpoch(events[1]['startsAt']! as int),
      DateTime(2026, 10, 6, 9),
    );
  });

  test('周次单双周与课表日期一致', () {
    final start = DateTime(2026, 9, 21);
    final schedule = Schedule(
      semesterStart: start,
      skipHolidays: false,
      lessons: const [
        Lesson(
          id: 'a',
          name: '通信原理',
          room: 'A201',
          weekday: 1,
          start: '08:00',
          end: '09:35',
          weeks: '1-16(单)',
        ),
      ],
    );
    expect(schedule.weekFor(start), 1);
    expect(schedule.onDay(start).length, 1);
    expect(schedule.onDay(start.add(const Duration(days: 7))), isEmpty);
    expect(schedule.onDay(start.add(const Duration(days: 14))).length, 1);
  });

  test('手表 Markdown 导出可由手机重新导入', () {
    final schedule = Schedule(
      semesterStart: DateTime(2026, 9, 21),
      lessons: const [
        Lesson(
          id: '1',
          name: '离散数学',
          room: '教2-301',
          weekday: 3,
          start: '14:00',
          end: '15:35',
          weeks: '1-16',
        ),
      ],
    );
    final parsed = parseScheduleFile(schedule.toWatchMarkdown());
    expect(parsed.lessons.single.name, '离散数学');
    expect(parsed.lessons.single.weekday, 3);
    expect(parsed.lessons.single.room, '教2-301');
    expect(isoDate(parsed.semesterStart), '2026-09-21');
  });

  test('截图网格识别出星期、课程、地点、节次', () {
    final cells = [
      const OcrCell('周一', Rect.fromLTRB(10, 10, 60, 35)),
      const OcrCell('周二', Rect.fromLTRB(110, 10, 160, 35)),
      const OcrCell(
        '高等数学\n教学楼A201\n第1-2节\n1-16周',
        Rect.fromLTRB(8, 80, 95, 190),
      ),
    ];
    final lessons = draftFromOcr(cells, 200, 500);
    expect(lessons, hasLength(1));
    expect(lessons.single.weekday, 1);
    expect(lessons.single.name, '高等数学');
    expect(lessons.single.room, '教学楼A201');
    expect(lessons.single.start, '08:00');
    expect(lessons.single.end, '09:35');
    expect(lessons.single.weeks, '1-16');
  });

  test('第一张真实截图的 OCR 分块合并成 10 门课程', () {
    final raw =
        jsonDecode(File('test/fixtures/reference_ocr.json').readAsStringSync())
            as List;
    final cells = raw.map((item) {
      final value = Map<String, dynamic>.from(item as Map);
      return OcrCell(
        '${value['text']}',
        Rect.fromLTRB(
          (value['left'] as num).toDouble(),
          (value['top'] as num).toDouble(),
          (value['right'] as num).toDouble(),
          (value['bottom'] as num).toDouble(),
        ),
      );
    }).toList();
    final lessons = draftFromOcr(cells, 1050, 1920);
    expect(lessons, hasLength(10));
    expect(
      lessons.where((e) => e.weekday == 4 && e.name == '数字信号处理').single.start,
      '08:00',
    );
    expect(
      lessons.where((e) => e.weekday == 4 && e.name == '数字信号处理').single.end,
      '09:35',
    );
    expect(
      lessons.where((e) => e.weekday == 1 && e.name == '数字信号处理').single.room,
      '4-413',
    );
    expect(
      lessons.where((e) => e.weekday == 5 && e.name == '毛概').single.end,
      '17:10',
    );
  });

  test('WakeUp 周课表截图按列和节次识别课程', () {
    final raw =
        jsonDecode(File('test/fixtures/wakeup_ocr.json').readAsStringSync())
            as List;
    final cells = raw.map((item) {
      final value = Map<String, dynamic>.from(item as Map);
      return OcrCell(
        '${value['text']}',
        Rect.fromLTRB(
          (value['left'] as num).toDouble(),
          (value['top'] as num).toDouble(),
          (value['right'] as num).toDouble(),
          (value['bottom'] as num).toDouble(),
        ),
      );
    }).toList();
    final lessons = draftFromOcr(cells, 1080, 1920);
    expect(lessons.length, inInclusiveRange(12, 18));
    expect(lessons.where((e) => e.name.contains('植物保护学')).single.weekday, 1);
    expect(lessons.where((e) => e.name.contains('植物保护学')).single.end, '09:40');
    expect(lessons.where((e) => e.name.contains('面向对象')).single.weekday, 2);
    expect(
      lessons.any((e) => e.name.contains('公共体育') && e.weekday == 6),
      isTrue,
    );
  });

  test('教务系统截图按合并格识别课程及周次', () {
    final raw =
        jsonDecode(File('test/fixtures/njupt_ocr.json').readAsStringSync())
            as List;
    final cells = raw.map((item) {
      final value = Map<String, dynamic>.from(item as Map);
      return OcrCell(
        '${value['text']}',
        Rect.fromLTRB(
          (value['left'] as num).toDouble(),
          (value['top'] as num).toDouble(),
          (value['right'] as num).toDouble(),
          (value['bottom'] as num).toDouble(),
        ),
      );
    }).toList();
    final lessons = draftFromOcr(cells, 864, 1920);
    expect(lessons, hasLength(12));
    expect(lessons.map((e) => e.name).toSet(), hasLength(7));
    expect(
      lessons.map(
        (e) =>
            '${e.weekday}|${e.start}|${e.end}|${e.name}|${e.room}|${e.weeks}',
      ),
      containsAll([
        '1|09:50|11:25|信号分析与处理实验||15-18',
        '1|13:45|15:20|通信原理(混合式)|教4-406|3-18',
        '1|15:35|17:10|信息论基础(双语)|教4-415|3-18',
        '2|13:45|15:20|习近平新时代中国特色社会主义思想概论|教3-413|11-18',
        '2|13:45|15:20|毛泽东思想和中国特色社会主义理论体系概论|教3-413|3-10',
        '2|15:35|17:10|电磁场理论B|教3-213|3-18',
        '4|08:00|09:35|信号分析与处理实验||15-18',
        '4|09:50|11:25|信息论基础(双语)|教4-414|4-18(双)',
        '4|13:45|15:20|就业指导|教3-308|5-8',
        '4|15:35|17:10|通信原理(混合式)|教4-413|3-18',
        '5|15:35|17:10|毛泽东思想和中国特色社会主义理论体系概论|教3-413|3-10',
        '5|15:35|17:10|习近平新时代中国特色社会主义思想概论|教3-413|11-18',
      ]),
    );
    expect(
      lessons
          .where((e) => e.weekday == 4 && e.name == '信息论基础(双语)')
          .single
          .weeks,
      '4-18(双)',
    );
    expect(
      lessons.where((e) => e.weekday == 4 && e.name == '就业指导').single.room,
      '教3-308',
    );
    expect(
      lessons
          .where((e) => e.weekday == 2 && e.name.startsWith('习近平'))
          .single
          .weeks,
      '11-18',
    );
    expect(
      lessons
          .where((e) => e.weekday == 5 && e.name.startsWith('毛泽东'))
          .single
          .weeks,
      '3-10',
    );
    final draft = draftFromCells(cells, 864, 1920, '');
    expect(draft.suggestedPeriods, hasLength(12));
    expect(draft.suggestedPeriods![5].section, 'afternoon');
  });

  test('联网模型强制输出结构化课程 JSON 并映射成标准课表', () {
    final request = structuredRequestBody([0xFF, 0xD8, 0xFF], 'image/jpeg');
    final config = request['generationConfig'] as Map;
    final format = config['responseFormat'] as Map;
    expect((format['text'] as Map)['mimeType'], 'application/json');
    final data = {
      'period_count': 12,
      'courses': [
        {
          'name': '信息论基础(双语)',
          'room': '教4-414',
          'teacher': '李威',
          'weekday': 4,
          'first_period': 3,
          'last_period': 4,
          'weeks': '4-18(双)',
        },
        {
          'name': '毛泽东思想和中国特色社会主义理论体系概论',
          'room': '教3-413',
          'teacher': '',
          'weekday': 5,
          'first_period': 8,
          'last_period': 9,
          'weeks': '3-10',
        },
        {
          'name': '姓名丁一',
          'room': '',
          'teacher': '',
          'weekday': 1,
          'first_period': 1,
          'last_period': 1,
          'weeks': '1-20',
        },
      ],
    };
    final result = draftFromGeminiResponse({
      'candidates': [
        {
          'content': {
            'parts': [
              {'text': jsonEncode(data)},
            ],
          },
        },
      ],
    });
    expect(result.lessons, hasLength(2));
    expect(result.suggestedPeriods, hasLength(12));
    expect(
      result.lessons
          .where((e) => e.weekday == 4 && e.name == '信息论基础(双语)')
          .single
          .weeks,
      '4-18(双)',
    );
    final exported = Schedule(
      semesterStart: DateTime(2026, 8, 31),
      lessons: result.lessons,
    ).toJson();
    expect((exported['courses'] as List), hasLength(2));
  });

  test('免密钥在线 OCR 坐标转换为同一课表草稿', () {
    final raw =
        jsonDecode(File('test/fixtures/njupt_ocr.json').readAsStringSync())
            as List;
    final lines = raw.map((item) {
      final value = Map<String, dynamic>.from(item as Map);
      return {
        'Words': [
          {
            'WordText': value['text'],
            'Left': value['left'],
            'Top': value['top'],
            'Width': (value['right'] as num) - (value['left'] as num),
            'Height': (value['bottom'] as num) - (value['top'] as num),
          },
        ],
      };
    }).toList();
    final online = draftFromPublicOcrResponse(
      {
        'IsErroredOnProcessing': false,
        'ParsedResults': [
          {
            'ParsedText': '学生个人课程表',
            'TextOverlay': {'Lines': lines},
          },
        ],
      },
      864,
      1920,
    );
    expect(online.lessons, hasLength(12));
    expect(online.lessons.map((e) => e.name).toSet(), hasLength(7));
    expect(online.suggestedPeriods, hasLength(12));
  });

  test('联网解析混入大量伪课程时保留本地校准结果', () {
    const lesson = Lesson(
      id: 'a',
      name: '通信原理',
      room: '教4-413',
      weekday: 1,
      start: '13:45',
      end: '15:20',
      weeks: '3-18',
    );
    final local = ScreenshotDraft(
      List.filled(12, lesson),
      '',
      suggestedPeriods: universityPeriodSlots,
    );
    final online = ScreenshotDraft(List.filled(37, lesson), '');
    final chosen = chooseStructuredDraft(online, local);
    expect(chosen.lessons, hasLength(12));
    expect(chosen.usedLocalFallback, isTrue);
    expect(chosen.suggestedPeriods, hasLength(12));
    final direct = choosePublicOnlineDraft(online, local);
    expect(direct.lessons, hasLength(12));
    expect(direct.usedLocalFallback, isTrue);
  });

  test('联网 OCR 识别出额外课程名称时采用已校准的教务表格', () {
    final local = ScreenshotDraft(
      List.generate(
        7,
        (index) => Lesson(
          id: 'local$index',
          name: '课程$index',
          room: '',
          weekday: 1,
          start: '08:00',
          end: '08:45',
          weeks: '1-18',
        ),
      ),
      '',
      suggestedPeriods: universityPeriodSlots,
    );
    final online = ScreenshotDraft(
      List.generate(
        10,
        (index) => Lesson(
          id: 'online$index',
          name: '课程$index',
          room: '',
          weekday: 1,
          start: '08:00',
          end: '08:45',
          weeks: '1-18',
        ),
      ),
      '',
      suggestedPeriods: universityPeriodSlots,
    );
    final chosen = choosePublicOnlineDraft(online, local);
    expect(chosen.lessons, hasLength(7));
    expect(chosen.usedLocalFallback, isTrue);
  });

  test('课程可导出标准 ICS，单双周展开为实际日期并使用 UTC+8', () {
    final schedule = Schedule(
      semesterStart: DateTime(2026, 8, 31),
      lessons: const [
        Lesson(
          id: 'a',
          name: '信息论基础（双语）',
          room: '教4-414',
          weekday: 4,
          start: '08:00',
          end: '09:35',
          weeks: '4-8(双)',
        ),
      ],
    );
    final ics = schedule.toCalendarIcs(
      teachingWeeks: 8,
      generatedAt: DateTime.utc(2026, 8, 30),
    );
    expect('BEGIN:VEVENT'.allMatches(ics), hasLength(3));
    expect(ics, contains('DTSTART:20260924T000000Z'));
    expect(ics, contains('DTEND:20260924T013500Z'));
    expect(ics, contains('LOCATION:教4-414'));
    expect(ics, endsWith('END:VCALENDAR\r\n'));
    expect(
      ics.split('\r\n').every((line) => utf8.encode(line).length <= 75),
      isTrue,
    );
  });

  test('重叠课程并排布局，二维码解析手表地址', () {
    const courses = [
      Lesson(
        id: 'a',
        name: '通信原理',
        room: 'A',
        weekday: 1,
        start: '13:45',
        end: '15:20',
        weeks: '1-20',
      ),
      Lesson(
        id: 'b',
        name: '毛概',
        room: 'B',
        weekday: 1,
        start: '13:45',
        end: '15:20',
        weeks: '1-20',
      ),
    ];
    final placed = layoutDay(courses);
    expect(placed.map((e) => e.lane).toSet(), {0, 1});
    expect(placed.every((e) => e.lanes == 2), isTrue);
    expect(
      watchAddressFromQr('http://192.168.1.20:8765'),
      'http://192.168.1.20:8765',
    );
    expect(watchAddressFromQr('https://example.com:1234'), isNull);
  });

  test('同名课只计一门，学期节次和可见星期可保存恢复', () {
    final schedule = Schedule(
      semesterStart: DateTime(2026, 8, 31),
      periods: const [
        PeriodSlot('09:00', '09:45', 'morning'),
        PeriodSlot('14:00', '14:45', 'afternoon'),
      ],
      visibleWeekdays: const [1, 3, 5],
      lessons: const [
        Lesson(
          id: '1',
          name: '高等数学',
          room: 'A',
          weekday: 1,
          start: '09:00',
          end: '09:45',
          weeks: '1-20',
        ),
        Lesson(
          id: '2',
          name: '高等数学',
          room: 'B',
          weekday: 3,
          start: '09:00',
          end: '09:45',
          weeks: '1-20',
        ),
      ],
    );
    expect(schedule.courseCount, 1);
    final restored = Schedule.fromJson(schedule.toJson());
    expect(restored.courseCount, 1);
    expect(restored.periods.map((e) => e.start), ['09:00', '14:00']);
    expect(restored.visibleWeekdays, [1, 3, 5]);
  });

  test('缩减节数后旧课程仍落在有效格子', () {
    const slots = [
      PeriodSlot('08:00', '08:45', 'morning'),
      PeriodSlot('09:50', '10:35', 'morning'),
      PeriodSlot('13:45', '14:30', 'afternoon'),
    ];
    const lesson = Lesson(
      id: '1',
      name: '实验',
      room: '',
      weekday: 1,
      start: '10:40',
      end: '11:25',
      weeks: '1-20',
    );
    final placement = layoutDay([lesson], slots: slots).single;
    expect(placement.first, 1);
    expect(placement.last, 1);
  });

  test('ICS 导入合并具体日期并展开每周重复课程', () {
    const ics = '''BEGIN:VCALENDAR
VERSION:2.0
BEGIN:VEVENT
DTSTART;TZID=Asia/Shanghai:20260831T080000
DTEND;TZID=Asia/Shanghai:20260831T093500
SUMMARY:通信原理
LOCATION:教4-406
DESCRIPTION:第1周
END:VEVENT
BEGIN:VEVENT
DTSTART;TZID=Asia/Shanghai:20260914T080000
DTEND;TZID=Asia/Shanghai:20260914T093500
SUMMARY:通信原理
LOCATION:教4-406
DESCRIPTION:第3周
END:VEVENT
BEGIN:VEVENT
DTSTART;TZID=Asia/Shanghai:20260908T135500
DTEND;TZID=Asia/Shanghai:20260908T144000
SUMMARY:实验课
LOCATION:实验楼
RRULE:FREQ=WEEKLY;COUNT=3
END:VEVENT
END:VCALENDAR''';
    final schedule = parseCalendarIcs(ics);
    expect(isoDate(schedule.semesterStart), '2026-08-31');
    expect(schedule.lessons, hasLength(2));
    final first = schedule.lessons.where((e) => e.name == '通信原理').single;
    expect(first.weeks, '1,3');
    expect(first.room, '教4-406');
    final recurring = schedule.lessons.where((e) => e.name == '实验课').single;
    expect(recurring.weekday, 2);
    expect(recurring.start, '13:55');
    expect(recurring.weeks, '2-4');
  });

  testWidgets('周课表长按拖到另一格复制课程', (tester) async {
    const original = Lesson(
      id: 'original',
      name: '数学',
      room: 'A101',
      weekday: 1,
      start: '08:00',
      end: '09:35',
      weeks: '1-20',
    );
    final schedule = Schedule(
      semesterStart: DateTime(2026, 9, 28),
      lessons: const [original],
    );
    Lesson? copied;
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: WeekGrid(
            schedule: schedule,
            monday: DateTime(2026, 9, 28),
            semesterName: '测试学期',
            onPrevious: () {},
            onNext: () {},
            onLesson: (_) {},
            onEmpty: (_, _, _) {},
            onCopy: (lesson) => copied = lesson,
            onConfigureTimes: () {},
            onConfigureDays: () {},
          ),
        ),
      ),
    );
    final start = tester.getCenter(find.text('数学'));
    final gesture = await tester.startGesture(start);
    await tester.pump(const Duration(milliseconds: 700));
    await gesture.moveTo(start + const Offset(150, 0));
    await tester.pump();
    await gesture.up();
    await tester.pump();
    expect(copied?.weekday, 2);
    expect(copied?.start, '08:00');
    expect(copied?.end, '09:35');
    expect(copied?.id, isNot(original.id));
  });
}
