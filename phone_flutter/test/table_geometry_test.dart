import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';
import 'dart:ui';
import 'package:flutter_test/flutter_test.dart';
import 'package:coursewatch_phone/boxed_courses.dart';
import 'package:coursewatch_phone/schedule.dart';
import 'package:coursewatch_phone/screenshot_import.dart';
import 'package:coursewatch_phone/table_geometry.dart';
import 'package:coursewatch_phone/public_online_import.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  for (final dark in [false, true]) {
    test('实际像素边框划分${dark ? '深' : '浅'}色表格，保留跨两节合并格', () {
      const width = 600, height = 800;
      final rgba = Uint8List(width * height * 4);
      for (var i = 0; i < rgba.length; i += 4) {
        rgba[i] = rgba[i + 1] = rgba[i + 2] = dark ? 0 : 255;
        rgba[i + 3] = 255;
      }
      void stroke(int x, int y) {
        final i = (y * width + x) * 4;
        rgba[i] = rgba[i + 1] = rgba[i + 2] = dark ? 80 : 0;
      }

      for (final x in [60, 160, 260, 360, 460, 560]) {
        for (var y = 60; y <= 760; y++) {
          stroke(x, y);
        }
      }
      for (var row = 0; row <= 6; row++) {
        for (var x = 2; x <= 560; x++) {
          if (row == 1 && x > 60 && x < 160) continue;
          stroke(x, 100 + row * 100);
        }
      }
      final text = <GridText>[
        for (var i = 0; i < 5; i++)
          GridText('星期${'一二三四五'[i]}', Rect.fromLTWH(90 + i * 100, 65, 40, 15)),
        for (var row = 0; row < 6; row++) ...[
          GridText('${8 + row}:00', Rect.fromLTWH(4, 115 + row * 100, 40, 16)),
          GridText('${8 + row}:45', Rect.fromLTWH(4, 150 + row * 100, 40, 16)),
        ],
      ];
      final table = detectCourseTable(rgba, width, height, text)!;
      expect(table.periods, hasLength(6));
      expect(table.boxes.where((b) => b.weekday == 1).first.last, 1);
      expect(table.boxes.where((b) => b.weekday == 2).first.last, 0);
      expect(table.boxes, hasLength(29));
      // Removing Wednesday's OCR header must not shift Thursday's column.
      final missing = detectCourseTable(
        rgba,
        width,
        height,
        text.where((t) => t.text != '星期三').toList(),
      )!;
      expect(missing.boxes.map((b) => b.weekday).toSet(), {1, 2, 3, 4, 5});
      expect(missing.boxes.firstWhere((b) => b.bounds.left > 350).weekday, 4);
      final custom = detectCourseTable(rgba, width, height, [
        for (final t in text)
          GridText(
            t.text == '星期二'
                ? '星期五'
                : t.text == '星期五'
                ? '星期二'
                : t.text,
            t.bounds,
          ),
      ])!;
      expect(custom.boxes.firstWhere((b) => b.bounds.left > 150).weekday, 5);
      expect(custom.boxes.firstWhere((b) => b.bounds.left > 450).weekday, 2);
      final combined = detectCourseTable(rgba, width, height, [
        const GridText('周一周二周三周四周五', Rect.fromLTWH(60, 65, 500, 15)),
        ...text.where((t) => !t.text.startsWith('星期')),
      ])!;
      expect(combined.boxes.map((b) => b.weekday).toSet(), {1, 2, 3, 4, 5});
    });
  }
  test('同一方框的不同周次课程各自保留，星期节次来自方框', () {
    const box = CourseBox(Rect.fromLTWH(0, 0, 200, 400), 2, 5, 6);
    const text = [
      GridText('习近平新时代中国特色', Rect.fromLTWH(0, 0, 180, 20)),
      GridText('社会主义思想概论', Rect.fromLTWH(0, 25, 180, 20)),
      GridText('周二第6,7节(第11-18周)', Rect.fromLTWH(0, 50, 180, 20)),
      GridText('刘双双/张家维', Rect.fromLTWH(0, 80, 180, 20)),
      GridText('教3-413', Rect.fromLTWH(0, 105, 180, 20)),
      GridText('毛泽东思想和中国特色', Rect.fromLTWH(0, 180, 180, 20)),
      GridText('社会主义理论体系概论', Rect.fromLTWH(0, 205, 180, 20)),
      GridText('周二第6,7节(第3-10周)', Rect.fromLTWH(0, 230, 180, 20)),
      GridText('刘双双/张家维', Rect.fromLTWH(0, 260, 180, 20)),
      GridText('教3-413', Rect.fromLTWH(0, 285, 180, 20)),
    ];
    final lessons = lessonsFromBox(text, box, universityPeriodSlots);
    expect(lessons, hasLength(2));
    expect(lessons.map((e) => e.weeks), ['11-18', '3-10']);
    expect(
      lessons.every(
        (e) => e.weekday == 2 && e.start == '13:45' && e.end == '15:20',
      ),
      isTrue,
    );
    expect(
      lessons.every((e) => e.teacher == '刘双双/张家维' && e.room == '教3-413'),
      isTrue,
    );
  });
  test('OCR 未识别出节次也不向邻格借节次，单双周不会混入名字', () {
    const box = CourseBox(Rect.fromLTWH(0, 0, 200, 300), 4, 2, 3);
    final lessons = lessonsFromBox(
      const [
        GridText('信息论基础(双语)', Rect.fromLTWH(0, 0, 160, 20)),
        GridText('第4-18周(双周)', Rect.fromLTWH(0, 25, 160, 20)),
        GridText('教4-414', Rect.fromLTWH(0, 55, 160, 20)),
      ],
      box,
      universityPeriodSlots,
    );
    expect(lessons.single.name, '信息论基础(双语)');
    expect(lessons.single.weeks, '4-18(双)');
    expect(lessons.single.start, '09:50');
    expect(lessons.single.end, '11:25');
  });
  test('教室号码不会当成上课周数，连续相同课程合并为一次课', () {
    final lessons = [
      for (final row in [0, 1])
        ...lessonsFromBox(
          const [
            GridText('数字信号', Rect.fromLTWH(0, 0, 160, 20)),
            GridText('处理', Rect.fromLTWH(0, 25, 160, 20)),
            GridText('@4-413', Rect.fromLTWH(0, 55, 160, 20)),
          ],
          CourseBox(Rect.fromLTWH(0, 0, 200, 200), 4, row, row),
          universityPeriodSlots,
        ),
    ];
    final merged = mergeBoxLessons(lessons, universityPeriodSlots);
    expect(merged, hasLength(1));
    expect(merged.single.name, '数字信号处理');
    expect(merged.single.weeks, '1-20');
    expect(merged.single.room, '4-413');
    expect(merged.single.end, '09:35');
  });
  test('合并格内四字课程名不会当作前一门课的老师', () {
    final lessons = lessonsFromBox(
      const [
        GridText('高等数学', Rect.fromLTWH(0, 0, 160, 20)),
        GridText('周一第1,2节(第1-8周)', Rect.fromLTWH(0, 25, 160, 20)),
        GridText('李老师', Rect.fromLTWH(0, 55, 160, 20)),
        GridText('就业指导', Rect.fromLTWH(0, 125, 160, 20)),
        GridText('周一第1,2节(第9-16周)', Rect.fromLTWH(0, 150, 160, 20)),
        GridText('王老师', Rect.fromLTWH(0, 175, 160, 20)),
      ],
      const CourseBox(Rect.fromLTWH(0, 0, 200, 300), 1, 0, 1),
      universityPeriodSlots,
    );
    expect(lessons.map((e) => e.name), ['高等数学', '就业指导']);
    expect(lessons.map((e) => e.teacher), ['李老师', '王老师']);
    expect(lessons.map((e) => e.weeks), ['1-8', '9-16']);
  });
  test('课名的单字换行不丢失', () {
    final lessons = lessonsFromBox(
      const [
        GridText('信息论基', Rect.fromLTWH(0, 0, 160, 20)),
        GridText('础', Rect.fromLTWH(0, 25, 160, 20)),
        GridText('@4-414', Rect.fromLTWH(0, 55, 160, 20)),
      ],
      const CourseBox(Rect.fromLTWH(0, 0, 200, 300), 4, 2, 3),
      universityPeriodSlots,
    );
    expect(lessons.single.name, '信息论基础');
  });
  test('三个识别结果仅按一致结果纠字，不跨周次借用课程', () {
    const primary = Lesson(
      id: 'a',
      name: '通信原理(湿合式)',
      room: '教4-413',
      teacher: '何雪云',
      weekday: 4,
      start: '15:35',
      end: '17:10',
      weeks: '3-18',
    );
    final correct = primary.copyWith(name: '通信原理(混合式)');
    final result = reconcileBoxReadings([primary], [correct], [correct]);
    expect(result.single.name, correct.name);
    final differentWeeks = correct.copyWith(weeks: '1-2');
    expect(
      reconcileBoxReadings([primary], [differentWeeks], [correct]).single.name,
      primary.name,
    );
  });
  test('联网同一文字行横跨两列时，按方框归类课程及时间', () {
    Map<String, Object> word(String value, int x, int y) => {
      'WordText': value,
      'Left': x,
      'Top': y,
      'Width': 80,
      'Height': 15,
    };
    final response = {
      'ParsedResults': [
        {
          'ParsedText': '高等数学 大学英语',
          'TextOverlay': {
            'Lines': [
              {
                'Words': [word('高等数学', 10, 10), word('大学英语', 110, 10)],
              },
              {
                'Words': [word('@A-201', 10, 35), word('@B-302', 110, 35)],
              },
              {
                'Words': [word('1-16周', 10, 60), word('2-18周(双)', 110, 60)],
              },
            ],
          },
        },
      ],
    };
    final geometry = TableGeometry(
      const [
        TablePeriod(0, 100, '08:00', '08:45'),
        TablePeriod(100, 200, '08:50', '09:35'),
      ],
      const [
        CourseBox(Rect.fromLTWH(0, 0, 100, 200), 1, 0, 1),
        CourseBox(Rect.fromLTWH(100, 0, 100, 100), 2, 0, 0),
      ],
      hasClockTimes: true,
    );
    final result = draftFromPublicOcrResponse(
      response,
      200,
      200,
      geometry: geometry,
    );
    expect(result.usedBoxRecognition, isTrue);
    expect(result.lessons.map((l) => l.name), ['高等数学', '大学英语']);
    expect(result.lessons.map((l) => l.room), ['A-201', 'B-302']);
    expect(result.lessons.map((l) => l.end), ['09:35', '08:45']);
    expect(result.lessons.last.weeks, '2-18(双)');
  });
  test('原图重复课名与另一个格子的识别共同校正单字变体', () {
    const correct = Lesson(
      id: 'a',
      name: '信号分析与处理实验',
      room: '',
      weekday: 4,
      start: '08:00',
      end: '09:35',
      weeks: '15-18',
    );
    final variant = correct.copyWith(name: '信号分析祈与处理实验', weekday: 1);
    final result = harmonizeBoxNames([variant, correct], [correct, correct]);
    expect(result.map((l) => l.name).toSet(), {correct.name});
    expect(
      harmonizeBoxNames([variant], [correct, correct]).single.name,
      variant.name,
    );
  });
  for (final sample in [
    ('njupt', 'E:/下载/1D5F70E7B562FEA07E82004BAE31B1B0.jpg', 12),
    ('njupt_lines', 'E:/下载/1D5F70E7B562FEA07E82004BAE31B1B0.jpg', 12),
    (
      'reference',
      'E:/OneDrive/文档/MuMu共享文件夹/Download/70AF66AC1057995A46F22F652759F053.jpg',
      8,
    ),
  ]) {
    test(
      '用户原图 ${sample.$1} 的像素边框与节数',
      () async {
        final codec = await instantiateImageCodec(
          await File(sample.$2).readAsBytes(),
        );
        final image = (await codec.getNextFrame()).image;
        codec.dispose();
        try {
          final rgba = await image.toByteData(format: ImageByteFormat.rawRgba);
          final raw =
              jsonDecode(
                    File(
                      'test/fixtures/${sample.$1}_ocr.json',
                    ).readAsStringSync(),
                  )
                  as List;
          final text = raw
              .map(
                (dynamic v) => GridText(
                  v['text'] as String,
                  Rect.fromLTRB(
                    (v['left'] as num).toDouble(),
                    (v['top'] as num).toDouble(),
                    (v['right'] as num).toDouble(),
                    (v['bottom'] as num).toDouble(),
                  ),
                ),
              )
              .toList();
          final table = detectCourseTable(
            rgba!.buffer.asUint8List(),
            image.width,
            image.height,
            text,
          );
          expect(table, isNotNull);
          expect(table!.periods, hasLength(sample.$3));
          for (var row = 1; row < table.periods.length; row++) {
            expect(
              table.periods[row].top,
              greaterThanOrEqualTo(table.periods[row - 1].bottom - 4),
            );
          }
          if (sample.$1.startsWith('njupt')) {
            final box = table.boxes
                .where((b) => b.weekday == 2 && b.first == 5)
                .single;
            expect(box.last, 6);
            final friday = table.boxes
                .where((b) => b.weekday == 5 && b.first == 7)
                .single;
            expect(friday.last, 8);
          }
        } finally {
          image.dispose();
        }
      },
      skip: !File(sample.$2).existsSync() ? '原图未在本机提供' : false,
    );
  }
}
