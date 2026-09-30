import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:coursewatch_phone/import_screen.dart';
import 'package:coursewatch_phone/schedule.dart';
import 'package:coursewatch_phone/schedule_store.dart';
import 'package:coursewatch_phone/week_grid.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('周课表保留休假课程，但通知排期仍跳过；无课周能定位有课周', () {
    const lesson = Lesson(
      id: 'new',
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
    expect(schedule.plannedOnDay(DateTime(2026, 10, 1)).single.id, 'new');
    expect(widgetEventsForSchedule(schedule, DateTime(2026, 9, 28)), isEmpty);
    expect(
      schedule.nearestPlannedMonday(DateTime(2026, 8, 31)),
      DateTime(2026, 9, 28),
    );
  });

  testWidgets('识图替换后移除旧课，更新节次并补齐星期，周课表显示新课', (tester) async {
    SharedPreferences.setMockInitialValues({});
    const channel = MethodChannel('coursewatch/native');
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async => null);
    final store = ScheduleStore();
    store.value = Schedule(
      semesterStart: DateTime(2026, 9, 28),
      visibleWeekdays: [1, 2, 3, 4, 5],
      lessons: const [
        Lesson(
          id: 'old',
          name: '旧课程',
          room: 'B101',
          weekday: 1,
          start: '08:00',
          end: '09:35',
          weeks: '1-20',
        ),
      ],
    );
    store.activeSemesterId = 'test';
    store.semesters = [SemesterEntry('test', '测试学期', store.value)];
    const newLesson = Lesson(
      id: 'new',
      name: '新课程',
      room: 'A101',
      weekday: 6,
      start: '09:00',
      end: '09:45',
      weeks: '3-18',
    );
    final navigator = GlobalKey<NavigatorState>();
    await tester.pumpWidget(
      MaterialApp(navigatorKey: navigator, home: const Scaffold()),
    );
    final saved = navigator.currentState!.push<bool>(
      MaterialPageRoute(
        builder: (_) => DraftPage(
          store: store,
          initial: [newLesson],
          source: '截图识别',
          suggestedPeriods: [PeriodSlot('09:00', '09:45', 'morning')],
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('第一教学周开始日期'), findsOneWidget);
    await tester.scrollUntilVisible(find.text('替换现有课程'), 180);
    expect(
      tester
          .widget<SwitchListTile>(find.widgetWithText(SwitchListTile, '替换现有课程'))
          .value,
      isTrue,
    );
    await tester.pumpAndSettle();
    await tester.tap(find.text('保存到我的课表'));
    await tester.pumpAndSettle();
    expect(await saved, isTrue);
    expect(store.value.lessons.map((l) => l.id), ['new']);
    expect(store.value.visibleWeekdays, contains(6));
    expect(store.value.periods.single.start, '09:00');
    final target = store.value.nearestPlannedMonday(DateTime(2026, 9, 28))!;
    expect(target, DateTime(2026, 10, 12));
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: WeekGrid(
            schedule: store.value,
            monday: target,
            semesterName: '测试学期',
            onPrevious: () {},
            onNext: () {},
            onLesson: (_) {},
            onEmpty: (_, _, _) {},
            onCopy: (_) {},
            onConfigureTimes: () {},
            onConfigureDays: () {},
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    // Saturday is horizontally off-screen, but its course is built in the grid.
    expect(find.text('新课程'), findsOneWidget);
    expect(find.text('旧课程'), findsNothing);
    store.dispose();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });
}
