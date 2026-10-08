import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'app_theme.dart';
import 'grid_settings.dart';
import 'import_screen.dart';
import 'lesson_editor.dart';
import 'schedule.dart';
import 'schedule_store.dart';
import 'semester_screen.dart';
import 'transfer_screen.dart';
import 'week_grid.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  final store = ScheduleStore();
  runApp(CourseWatchApp(store: store));
  store.load();
}

class CourseWatchApp extends StatelessWidget {
  const CourseWatchApp({super.key, required this.store});
  final ScheduleStore store;
  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'CourseWatch 课表',
    debugShowCheckedModeBanner: false,
    theme: courseTheme(),
    home: CourseHome(store: store),
  );
}

class CourseHome extends StatefulWidget {
  const CourseHome({super.key, required this.store});
  final ScheduleStore store;
  @override
  State<CourseHome> createState() => _CourseHomeState();
}

class _CourseHomeState extends State<CourseHome> with WidgetsBindingObserver {
  int tab = 0;
  int weekOffset = 0;
  int selectedDay = DateTime.now().weekday;
  DateTime now = DateTime.now();
  Timer? timer;
  bool notificationSetupStarted = false;
  bool updatingHolidays = false;
  String displayedSemesterId = '';
  DateTime? displayedSemesterStart;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    widget.store.addListener(onStoreLoaded);
    onStoreLoaded();
    timer = Timer.periodic(const Duration(minutes: 1), (_) {
      if (mounted) setState(() => now = DateTime.now());
    });
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    widget.store.removeListener(onStoreLoaded);
    timer?.cancel();
    super.dispose();
  }

  void onStoreLoaded() {
    if (widget.store.loaded &&
        (displayedSemesterId != widget.store.activeSemesterId ||
            displayedSemesterStart != widget.store.value.semesterStart)) {
      displayedSemesterId = widget.store.activeSemesterId;
      displayedSemesterStart = widget.store.value.semesterStart;
      weekOffset = 0;
    }
    if (!widget.store.loaded || notificationSetupStarted) return;
    notificationSetupStarted = true;
    WidgetsBinding.instance.addPostFrameCallback((_) async {
      if (mounted) await widget.store.initializePhoneNotifications();
    });
  }

  Future<void> updateHolidays() async {
    if (updatingHolidays) return;
    setState(() => updatingHolidays = true);
    try {
      final changed = await widget.store.syncHolidays();
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(changed ? '节假日已更新' : '继续使用已保存的节假日数据')),
        );
      }
    } finally {
      if (mounted) setState(() => updatingHolidays = false);
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && mounted) {
      setState(() {
        now = DateTime.now();
        weekOffset = 0;
      });
    }
  }

  Future<void> showFloatingNotificationGuide() async {
    final open = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('开启悬浮通知'),
        content: const Text(
          '请在接下来打开的“手机课程通知”设置中开启“悬浮通知”或“在屏幕上弹出”。部分手机还需要开启应用的悬浮通知总开关。',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('稍后'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('去开启'),
          ),
        ],
      ),
    );
    if (open == true) await widget.store.openPhoneNotificationSettings();
  }

  Future<void> edit([
    Lesson? lesson,
    int? weekday,
    String? start,
    String? end,
  ]) async {
    final result = await Navigator.push<Object?>(
      context,
      MaterialPageRoute(
        builder: (_) => LessonEditor(
          initial: lesson,
          periods: widget.store.value.periods,
          prefillWeekday: weekday,
          prefillStart: start,
          prefillEnd: end,
        ),
      ),
    );
    if (result is Lesson) await widget.store.upsert(result);
    if (result == 'delete' && lesson != null) {
      await widget.store.remove(lesson.id);
    }
  }

  Future<void> openImport({bool screenshot = false}) async {
    final saved = await Navigator.push<bool>(
      context,
      MaterialPageRoute(
        builder: (_) => ImportScreen(
          store: widget.store,
          startScreenshotImport: screenshot,
        ),
      ),
    );
    if (saved != true || !mounted) return;
    setState(() {
      now = DateTime.now();
      weekOffset = 0;
      tab = 1;
    });
  }

  Future<void> openTransfer() async => Navigator.push(
    context,
    MaterialPageRoute(builder: (_) => TransferScreen(store: widget.store)),
  );
  Future<void> openSemesters() async => Navigator.push(
    context,
    MaterialPageRoute(builder: (_) => SemesterScreen(store: widget.store)),
  );

  @override
  Widget build(BuildContext context) => AnimatedBuilder(
    animation: widget.store,
    builder: (context, _) {
      final schedule = widget.store.value;
      return AnnotatedRegion<SystemUiOverlayStyle>(
        value: SystemUiOverlayStyle.dark.copyWith(statusBarColor: canvas),
        child: Scaffold(
          backgroundColor: canvas,
          body: SafeArea(
            child: !widget.store.loaded
                ? const Center(child: CircularProgressIndicator())
                : AnimatedSwitcher(
                    duration: const Duration(milliseconds: 240),
                    switchInCurve: Curves.easeOutCubic,
                    transitionBuilder: (child, animation) => FadeTransition(
                      opacity: animation,
                      child: SlideTransition(
                        position: Tween<Offset>(
                          begin: const Offset(.035, 0),
                          end: Offset.zero,
                        ).animate(animation),
                        child: child,
                      ),
                    ),
                    child: KeyedSubtree(
                      key: ValueKey(tab),
                      child: switch (tab) {
                        0 => _today(schedule),
                        1 => _week(schedule),
                        2 => _courses(schedule),
                        _ => _more(schedule),
                      },
                    ),
                  ),
          ),
          bottomNavigationBar: NavigationBar(
            selectedIndex: tab,
            height: 72,
            onDestinationSelected: (i) => setState(() {
              if (i == 1 && tab != 1) {
                now = DateTime.now();
                weekOffset = 0;
              }
              tab = i;
            }),
            destinations: const [
              NavigationDestination(
                icon: Icon(Icons.today_outlined),
                selectedIcon: Icon(Icons.today),
                label: '今天',
              ),
              NavigationDestination(
                icon: Icon(Icons.view_week_outlined),
                selectedIcon: Icon(Icons.view_week),
                label: '周课表',
              ),
              NavigationDestination(
                icon: Icon(Icons.menu_book_outlined),
                selectedIcon: Icon(Icons.menu_book),
                label: '课程',
              ),
              NavigationDestination(
                icon: Icon(Icons.grid_view_outlined),
                selectedIcon: Icon(Icons.grid_view),
                label: '更多',
              ),
            ],
          ),
          floatingActionButton: tab == 2
              ? FloatingActionButton.extended(
                  onPressed: () => edit(),
                  icon: const Icon(Icons.add),
                  label: const Text('添加课程'),
                )
              : null,
        ),
      );
    },
  );

  Widget _today(Schedule schedule) {
    final next = schedule.nextLesson(
      now,
      switchAfterStart: const Duration(minutes: 10),
    );
    final listDate = schedule.dailyListDate(now);
    final finishedToday = isoDate(listDate) != isoDate(now);
    final shownLessons = schedule.onDay(listDate);
    final week = schedule.weekFor(now);
    return ListView(
      padding: const EdgeInsets.fromLTRB(20, 18, 20, 28),
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                '${now.month}月${now.day}日 · 周${weekdayNames[now.weekday - 1]}',
                style: const TextStyle(
                  color: ink,
                  fontSize: 27,
                  fontWeight: FontWeight.w800,
                  letterSpacing: -.8,
                ),
              ),
            ),
            Text(
              '${now.hour.toString().padLeft(2, '0')}:${now.minute.toString().padLeft(2, '0')}',
              style: const TextStyle(
                color: sea,
                fontSize: 18,
                fontWeight: FontWeight.w700,
              ),
            ),
          ],
        ),
        const SizedBox(height: 5),
        Row(
          children: [
            Expanded(
              child: Text(
                widget.store.activeSemesterName,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: const TextStyle(color: muted, fontSize: 14),
              ),
            ),
            const SizedBox(width: 8),
            Text(
              week > 0 ? '第 $week 周' : '学期未开始',
              style: const TextStyle(color: muted, fontSize: 14),
            ),
          ],
        ),
        const SizedBox(height: 25),
        Container(
          padding: const EdgeInsets.all(23),
          decoration: BoxDecoration(
            color: ink,
            borderRadius: BorderRadius.circular(27),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    width: 7,
                    height: 7,
                    decoration: const BoxDecoration(
                      color: Color(0xFF85E3D6),
                      shape: BoxShape.circle,
                    ),
                  ),
                  const SizedBox(width: 9),
                  const Text(
                    '下一节课程',
                    style: TextStyle(
                      color: Color(0xFF9FD6CE),
                      fontSize: 13,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                  const Spacer(),
                  const Icon(
                    Icons.north_east,
                    color: Color(0xFF9FD6CE),
                    size: 19,
                  ),
                ],
              ),
              const SizedBox(height: 28),
              Text(
                next?.name ?? '课表还是空的',
                style: const TextStyle(
                  color: Colors.white,
                  fontSize: 27,
                  fontWeight: FontWeight.w800,
                ),
              ),
              const SizedBox(height: 7),
              Text(
                next == null
                    ? '添加课程，或从截图一键识别。'
                    : '${next.room.isEmpty ? '地点未填写' : next.room} · 周${weekdayNames[next.weekday - 1]}',
                style: const TextStyle(color: Color(0xFFC3D7D3), fontSize: 14),
              ),
              const SizedBox(height: 27),
              Row(
                children: [
                  const Icon(
                    Icons.schedule,
                    color: Color(0xFF85E3D6),
                    size: 18,
                  ),
                  const SizedBox(width: 8),
                  Text(
                    next == null ? '准备开始' : '${next.start} — ${next.end}',
                    style: const TextStyle(
                      color: Colors.white,
                      fontSize: 15,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                ],
              ),
            ],
          ),
        ),
        const SizedBox(height: 26),
        sectionLabel(
          finishedToday ? '明日课程' : '今日课程',
          trailing: '${shownLessons.length} 节',
        ),
        if (shownLessons.isEmpty)
          _empty(
            icon: Icons.wb_sunny_outlined,
            title: finishedToday ? '明天没有课程' : '今天没有课程',
            subtitle: schedule.lessons.isEmpty ? '从截图导入，或者添加第一门课。' : '留点时间给自己。',
            onTap: schedule.lessons.isEmpty ? openImport : null,
          )
        else
          ...shownLessons.map(
            (lesson) => Padding(
              padding: const EdgeInsets.only(bottom: 11),
              child: LessonCard(lesson: lesson, onTap: () => edit(lesson)),
            ),
          ),
        const SizedBox(height: 16),
        sectionLabel('快捷操作'),
        Row(
          children: [
            Expanded(
              child: _quick(
                Icons.document_scanner_outlined,
                '截图导入',
                openImport,
              ),
            ),
            const SizedBox(width: 12),
            Expanded(child: _quick(Icons.watch_outlined, '发送手表', openTransfer)),
          ],
        ),
      ],
    );
  }

  Widget _week(Schedule schedule) => WeekGrid(
    schedule: schedule,
    monday: Schedule.monday(now).add(Duration(days: weekOffset * 7)),
    semesterName: widget.store.activeSemesterName,
    onPrevious: () => setState(() => weekOffset--),
    onNext: () => setState(() => weekOffset++),
    onFindCourses: () {
      final today = Schedule.monday(now);
      final target = schedule.nearestPlannedMonday(today);
      if (target != null) {
        setState(() => weekOffset = target.difference(today).inDays ~/ 7);
      }
    },
    onLesson: (lesson) => edit(lesson),
    onEmpty: (day, start, end) => edit(null, day, start, end),
    onCopy: (lesson) => widget.store.upsert(lesson),
    onConfigureTimes: () => Navigator.push(
      context,
      MaterialPageRoute(builder: (_) => PeriodSettings(store: widget.store)),
    ),
    onConfigureDays: () => Navigator.push(
      context,
      MaterialPageRoute(builder: (_) => WeekdaySettings(store: widget.store)),
    ),
  );
  Widget _courses(Schedule schedule) {
    final sorted = [...schedule.lessons]
      ..sort((a, b) {
        final day = a.weekday.compareTo(b.weekday);
        return day == 0 ? a.start.compareTo(b.start) : day;
      });
    final groups = <String, List<Lesson>>{};
    for (final lesson in sorted) {
      groups.putIfAbsent(lesson.name.trim(), () => []).add(lesson);
    }
    return ListView(
      padding: const EdgeInsets.fromLTRB(20, 19, 20, 100),
      children: [
        Row(
          children: [
            const Expanded(
              child: Text(
                '所有课程',
                style: TextStyle(
                  color: ink,
                  fontSize: 29,
                  fontWeight: FontWeight.w800,
                ),
              ),
            ),
            TextButton.icon(
              onPressed: () => openImport(screenshot: true),
              icon: const Icon(Icons.document_scanner_outlined, size: 18),
              label: const Text('一键导入课表'),
            ),
          ],
        ),
        const SizedBox(height: 5),
        Text(
          '共 ${schedule.courseCount} 门课程 · ${sorted.length} 个上课时段',
          style: const TextStyle(color: muted),
        ),
        const SizedBox(height: 25),
        if (sorted.isEmpty)
          _empty(
            icon: Icons.auto_stories_outlined,
            title: '还没有课程',
            subtitle: '从截图导入，或者手动添加。',
            onTap: openImport,
          ),
        for (final group in groups.entries) ...[
          softCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    CircleAvatar(
                      backgroundColor:
                          lessonColors[group.value.first.color.clamp(
                            0,
                            lessonColors.length - 1,
                          )],
                      child: Icon(
                        Icons.auto_stories_outlined,
                        color:
                            lessonAccents[group.value.first.color.clamp(
                              0,
                              lessonAccents.length - 1,
                            )],
                      ),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Text(
                        group.key,
                        style: const TextStyle(
                          color: ink,
                          fontSize: 18,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                    ),
                    Text(
                      '${group.value.length} 个时段',
                      style: const TextStyle(color: muted),
                    ),
                  ],
                ),
                const SizedBox(height: 10),
                for (final lesson in group.value)
                  InkWell(
                    onTap: () => edit(lesson),
                    borderRadius: BorderRadius.circular(12),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(vertical: 11),
                      child: Row(
                        children: [
                          Expanded(
                            child: Text(
                              '周${weekdayNames[lesson.weekday - 1]}  ${lesson.start}–${lesson.end}',
                              style: const TextStyle(
                                color: ink,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                          ),
                          Flexible(
                            child: Text(
                              lesson.room.isEmpty ? '地点待填' : lesson.room,
                              overflow: TextOverflow.ellipsis,
                              style: const TextStyle(color: muted),
                            ),
                          ),
                          const SizedBox(width: 5),
                          const Icon(
                            Icons.chevron_right,
                            size: 20,
                            color: muted,
                          ),
                        ],
                      ),
                    ),
                  ),
              ],
            ),
          ),
          const SizedBox(height: 12),
        ],
      ],
    );
  }

  Widget _more(Schedule schedule) => ListView(
    padding: const EdgeInsets.fromLTRB(20, 18, 20, 30),
    children: [
      _action(
        Icons.document_scanner_outlined,
        '导入课程',
        '截图识别或导入 Markdown / JSON / ICS 文件',
        openImport,
      ),
      _action(
        Icons.watch_outlined,
        '发送到手表',
        '已配对蓝牙，或同一 Wi‑Fi 局域网',
        openTransfer,
      ),
      _action(
        Icons.layers_outlined,
        '选择学期',
        '${widget.store.activeSemesterName} · 共 ${widget.store.semesters.length} 个学期',
        openSemesters,
      ),
      _action(
        Icons.calendar_month_outlined,
        '第一教学周',
        '${isoDate(schedule.semesterStart)} · 周一',
        () async {
          final chosen = await showDatePicker(
            context: context,
            initialDate: schedule.semesterStart,
            firstDate: DateTime(2020),
            lastDate: DateTime(2040),
            helpText: '选择第一教学周的任意一天',
          );
          if (chosen != null) {
            await widget.store.replace(
              schedule.copyWith(semesterStart: Schedule.monday(chosen)),
            );
          }
        },
      ),
      _action(
        Icons.notifications_active_outlined,
        '提前提醒时间',
        '提前 ${schedule.reminderMinutes} 分钟 · 手机通知与手表默认值',
        () async {
          final value = await showModalBottomSheet<int>(
            context: context,
            showDragHandle: true,
            builder: (sheetContext) =>
                _ReminderSheet(initial: schedule.reminderMinutes),
          );
          if (value != null) {
            await widget.store.replace(
              schedule.copyWith(reminderMinutes: value),
            );
          }
        },
      ),
      Padding(
        padding: const EdgeInsets.only(bottom: 11),
        child: softCard(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              SwitchListTile.adaptive(
                contentPadding: EdgeInsets.zero,
                title: const Text(
                  '手机课程通知',
                  style: TextStyle(color: ink, fontWeight: FontWeight.w800),
                ),
                subtitle: const Text(
                  '上课前在屏幕顶部显示课程与地点',
                  style: TextStyle(color: muted),
                ),
                value: widget.store.phoneNotificationsEnabled,
                onChanged: (enabled) async {
                  final ok = await widget.store.setPhoneNotifications(enabled);
                  if (!ok && mounted) {
                    ScaffoldMessenger.of(context).showSnackBar(
                      const SnackBar(content: Text('请允许通知权限后再开启课程提醒')),
                    );
                  }
                  if (ok && enabled && mounted) {
                    await showFloatingNotificationGuide();
                  }
                },
              ),
              FutureBuilder<Map<String, dynamic>>(
                future: widget.store.phoneNotificationStatus(),
                builder: (context, snapshot) {
                  final status = snapshot.data;
                  if (status == null) return const SizedBox.shrink();
                  final nextAt = (status['nextAt'] as num?)?.toInt() ?? 0;
                  final next = nextAt > 0
                      ? DateTime.fromMillisecondsSinceEpoch(nextAt)
                      : null;
                  final text = status['permission'] != true
                      ? '系统通知未开启'
                      : status['headsUp'] != true
                      ? '系统已关闭此类通知的顶部弹出'
                      : !widget.store.phoneNotificationsEnabled
                      ? '课程提醒已关闭，仍可测试通知'
                      : next == null
                      ? '当前课表暂无待提醒课程，请核对学期日期、周数和休假设置'
                      : '下次提醒：${next.month}/${next.day} ${next.hour.toString().padLeft(2, '0')}:${next.minute.toString().padLeft(2, '0')}';
                  return Text(
                    text,
                    style: const TextStyle(color: muted, fontSize: 12),
                  );
                },
              ),
              const SizedBox(height: 6),
              Wrap(
                spacing: 8,
                children: [
                  TextButton.icon(
                    icon: const Icon(Icons.notifications_active_outlined),
                    label: const Text('测试手机通知'),
                    onPressed: () async {
                      final posted = await widget.store.testPhoneNotification();
                      if (mounted) {
                        setState(() {});
                        ScaffoldMessenger.of(context)
                          ..clearSnackBars()
                          ..showSnackBar(
                            SnackBar(
                              duration: const Duration(seconds: 3),
                              content: Text(
                                posted
                                    ? '测试通知已发送，请查看顶部弹出和通知栏'
                                    : '系统通知被关闭，请在系统通知设置中开启',
                              ),
                            ),
                          );
                      }
                    },
                  ),
                  TextButton(
                    onPressed: () async {
                      await widget.store.openPhoneNotificationSettings();
                    },
                    child: const Text('开启悬浮通知'),
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
      Padding(
        padding: const EdgeInsets.only(bottom: 11),
        child: softCard(
          child: SwitchListTile.adaptive(
            contentPadding: EdgeInsets.zero,
            title: Row(
              children: [
                const Expanded(
                  child: Text(
                    '法定节假日自动跳课',
                    style: TextStyle(color: ink, fontWeight: FontWeight.w800),
                  ),
                ),
                IconButton(
                  tooltip: '更新节假日',
                  onPressed: updatingHolidays ? null : updateHolidays,
                  icon: updatingHolidays
                      ? const SizedBox(
                          width: 18,
                          height: 18,
                          child: CircularProgressIndicator(strokeWidth: 2),
                        )
                      : const Icon(Icons.sync_outlined, size: 22, color: sea),
                ),
              ],
            ),
            subtitle: const Text(
              '同步休假日期到手表；学校补课安排需自行调整',
              style: TextStyle(color: muted),
            ),
            value: schedule.skipHolidays,
            onChanged: (enabled) =>
                widget.store.replace(schedule.copyWith(skipHolidays: enabled)),
          ),
        ),
      ),
      _action(Icons.widgets_outlined, '桌面小组件', '长按手机主界面空白处，选择安卓小部件。', () {
        showModalBottomSheet<void>(
          context: context,
          showDragHandle: true,
          builder: (_) => const Padding(
            padding: EdgeInsets.fromLTRB(25, 14, 25, 45),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Icon(Icons.widgets_outlined, size: 42, color: sea),
                SizedBox(height: 16),
                Text(
                  '把下一节课放在桌面',
                  style: TextStyle(
                    fontSize: 21,
                    fontWeight: FontWeight.w800,
                    color: ink,
                  ),
                ),
                SizedBox(height: 10),
                Text(
                  '长按手机桌面空白处，选择“小组件”，找到 CourseWatch。1×2 显示下一门课；2×2 和 2×4 显示接下来两门。',
                  textAlign: TextAlign.center,
                  style: TextStyle(color: muted),
                ),
              ],
            ),
          ),
        );
      }),
    ],
  );

  Widget _action(
    IconData icon,
    String title,
    String subtitle,
    VoidCallback onTap,
  ) => Padding(
    padding: const EdgeInsets.only(bottom: 11),
    child: InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(22),
      child: softCard(
        child: Row(
          children: [
            Container(
              width: 45,
              height: 45,
              decoration: BoxDecoration(
                color: mint,
                borderRadius: BorderRadius.circular(14),
              ),
              child: Icon(icon, color: sea, size: 22),
            ),
            const SizedBox(width: 14),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    title,
                    style: const TextStyle(
                      fontWeight: FontWeight.w800,
                      fontSize: 16,
                      color: ink,
                    ),
                  ),
                  const SizedBox(height: 3),
                  Text(
                    subtitle,
                    style: const TextStyle(color: muted, fontSize: 12),
                  ),
                ],
              ),
            ),
            const Icon(Icons.chevron_right, color: muted),
          ],
        ),
      ),
    ),
  );

  Widget _quick(IconData icon, String title, VoidCallback onTap) => InkWell(
    onTap: onTap,
    borderRadius: BorderRadius.circular(20),
    child: softCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(icon, color: sea, size: 25),
          const SizedBox(height: 16),
          Text(
            title,
            style: const TextStyle(
              color: ink,
              fontWeight: FontWeight.w700,
              fontSize: 15,
            ),
          ),
        ],
      ),
    ),
  );

  Widget _empty({
    required IconData icon,
    required String title,
    required String subtitle,
    VoidCallback? onTap,
  }) => softCard(
    padding: const EdgeInsets.all(23),
    child: Column(
      children: [
        Icon(icon, color: sea, size: 36),
        const SizedBox(height: 14),
        Text(
          title,
          style: const TextStyle(
            color: ink,
            fontWeight: FontWeight.w800,
            fontSize: 18,
          ),
        ),
        const SizedBox(height: 6),
        Text(
          subtitle,
          textAlign: TextAlign.center,
          style: const TextStyle(color: muted),
        ),
        if (onTap != null) ...[
          const SizedBox(height: 16),
          FilledButton.tonal(onPressed: onTap, child: const Text('开始添加')),
        ],
      ],
    ),
  );
}

class LessonCard extends StatelessWidget {
  const LessonCard({super.key, required this.lesson, this.onTap});
  final Lesson lesson;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) {
    final index = lesson.color.clamp(0, lessonColors.length - 1);
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(22),
      child: softCard(
        color: lessonColors[index],
        child: Row(
          children: [
            Container(
              width: 4,
              height: 70,
              decoration: BoxDecoration(
                color: lessonAccents[index],
                borderRadius: BorderRadius.circular(5),
              ),
            ),
            const SizedBox(width: 15),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    lesson.name,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                      color: ink,
                      fontWeight: FontWeight.w800,
                      fontSize: 17,
                    ),
                  ),
                  const SizedBox(height: 8),
                  Text(
                    lesson.room.isEmpty ? '地点未填写' : lesson.room,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(color: muted, fontSize: 13),
                  ),
                  const SizedBox(height: 5),
                  Text(
                    '${lesson.start}—${lesson.end} · ${formatWeeks(lesson.weeks)} 周',
                    style: TextStyle(
                      color: lessonAccents[index],
                      fontSize: 12,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                ],
              ),
            ),
            if (onTap != null)
              Icon(Icons.chevron_right, color: lessonAccents[index]),
          ],
        ),
      ),
    );
  }
}

class _ReminderSheet extends StatefulWidget {
  const _ReminderSheet({required this.initial});
  final int initial;
  @override
  State<_ReminderSheet> createState() => _ReminderSheetState();
}

class _ReminderSheetState extends State<_ReminderSheet> {
  late int value = widget.initial;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.fromLTRB(24, 10, 24, 35),
    child: Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        const Text(
          '手表默认提醒时间',
          style: TextStyle(
            fontSize: 21,
            fontWeight: FontWeight.w800,
            color: ink,
          ),
        ),
        const SizedBox(height: 10),
        Text(
          '提前 $value 分钟',
          style: const TextStyle(
            color: sea,
            fontSize: 27,
            fontWeight: FontWeight.w800,
          ),
        ),
        Slider(
          value: value.toDouble(),
          min: 0,
          max: 180,
          divisions: 180,
          onChanged: (v) => setState(() => value = v.round()),
        ),
        const Text(
          '手表上单独设置的提醒时间优先。',
          style: TextStyle(color: muted, fontSize: 12),
        ),
        const SizedBox(height: 14),
        SizedBox(
          width: double.infinity,
          child: FilledButton(
            onPressed: () => Navigator.pop(context, value),
            child: const Text('保存'),
          ),
        ),
      ],
    ),
  );
}
