import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:coursewatch_phone/main.dart';
import 'package:coursewatch_phone/import_screen.dart';
import 'package:coursewatch_phone/schedule.dart';
import 'package:coursewatch_phone/schedule_store.dart';
import 'package:coursewatch_phone/week_grid.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const native = MethodChannel('coursewatch/native');
  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (_) async => null);
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, null);
  });

  testWidgets('重启默认当前周，动态按学期日期计算；重新进入及修改日期后回到当前周', (tester) async {
    final today = Schedule.monday(DateTime.now());
    final schedule = Schedule(
      semesterStart: today.subtract(const Duration(days: 28)),
      lessons: const [
        Lesson(
          id: 'later',
          name: '当前周课程',
          room: 'A101',
          weekday: 1,
          start: '08:00',
          end: '09:35',
          weeks: '3-18',
        ),
      ],
    );
    SharedPreferences.setMockInitialValues({
      'notification_setup_v1': true,
      'semesters_v2': jsonEncode({
        'active': 'a',
        'items': [SemesterEntry('a', '学期 A', schedule).toJson()],
      }),
    });
    final first = ScheduleStore();
    await first.load();
    expect(first.value.plannedOnDay(today).single.id, 'later');
    first.dispose();

    // A new store/home represents the process recreated after an APK update.
    final restored = ScheduleStore();
    await restored.load();
    expect(restored.value.lessons.single.id, 'later');
    await tester.pumpWidget(CourseWatchApp(store: restored));
    await tester.tap(find.text('周课表'));
    await tester.pumpAndSettle();
    expect(tester.widget<WeekGrid>(find.byType(WeekGrid)).monday, today);
    expect(find.text('第 5 周'), findsOneWidget);
    expect(find.text('当前周课程'), findsOneWidget);
    await tester.tap(find.byIcon(Icons.arrow_forward_ios));
    await tester.pumpAndSettle();
    expect(
      tester.widget<WeekGrid>(find.byType(WeekGrid)).monday,
      today.add(const Duration(days: 7)),
    );
    await tester.tap(find.text('课程'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('周课表'));
    await tester.pumpAndSettle();
    expect(tester.widget<WeekGrid>(find.byType(WeekGrid)).monday, today);
    await tester.tap(find.byIcon(Icons.arrow_forward_ios));
    await tester.pumpAndSettle();
    await restored.replace(restored.value.copyWith(semesterStart: today));
    await tester.pumpAndSettle();
    expect(tester.widget<WeekGrid>(find.byType(WeekGrid)).monday, today);
    expect(find.text('第 1 周'), findsOneWidget);
    // Courses starting in week 3 must not be shifted into the actual week 1.
    expect(find.text('当前周课程'), findsNothing);
    expect(restored.value.lessons.single.id, 'later');
    await restored.replace(
      restored.value.copyWith(
        semesterStart: today.subtract(const Duration(days: 28)),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('第 5 周'), findsOneWidget);
    expect(find.text('当前周课程'), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
    restored.dispose();
  });

  testWidgets('课程页导入按钮在标题右侧，点击直接启动截图选择', (tester) async {
    SharedPreferences.setMockInitialValues({'notification_setup_v1': true});
    final store = ScheduleStore()..loaded = true;
    const picker = MethodChannel('plugins.flutter.io/image_picker');
    var calls = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(picker, (call) async {
          calls++;
          return null; // User cancels the gallery, no upload.
        });
    await tester.pumpWidget(CourseWatchApp(store: store));
    await tester.tap(find.text('课程'));
    await tester.pumpAndSettle();
    final title = find.text('所有课程');
    final button = find.widgetWithText(TextButton, '一键导入课表');
    expect(
      tester.getCenter(button).dx,
      greaterThan(tester.getCenter(title).dx),
    );
    expect(tester.getCenter(button).dy, closeTo(tester.getCenter(title).dy, 1));
    await tester.tap(button);
    await tester.pumpAndSettle();
    expect(find.byType(ImportScreen), findsOneWidget);
    expect(
      tester
          .widget<ImportScreen>(find.byType(ImportScreen))
          .startScreenshotImport,
      isTrue,
    );
    expect(calls, 1);
    await tester.pumpWidget(const SizedBox());
    store.dispose();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(picker, null);
  });
}
