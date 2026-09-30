import 'package:flutter/material.dart';
import 'app_theme.dart';
import 'schedule.dart';
import 'schedule_store.dart';

class WeekdaySettings extends StatefulWidget {
  const WeekdaySettings({super.key, required this.store});
  final ScheduleStore store;

  @override
  State<WeekdaySettings> createState() => _WeekdaySettingsState();
}

class _WeekdaySettingsState extends State<WeekdaySettings> {
  late final selected = widget.store.value.visibleWeekdays.toSet();

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('显示的星期')),
    body: SafeArea(child: Column(children: [
      Expanded(child: ListView(padding: const EdgeInsets.all(20), children: [
        const Text('选择要显示的日期', style: TextStyle(color: ink, fontSize: 27, fontWeight: FontWeight.w800)),
        const SizedBox(height: 7),
        const Text('课表中只隐藏未选中的星期，课程仍保留在当前学期。', style: TextStyle(color: muted)),
        const SizedBox(height: 22),
        Wrap(spacing: 9, runSpacing: 9, children: [
          for (var day = 1; day <= 7; day++)
            FilterChip(
              label: Text('周${weekdayNames[day - 1]}'),
              selected: selected.contains(day),
              onSelected: (yes) => setState(() {
                if (yes) {
                  selected.add(day);
                } else if (selected.length > 1) {
                  selected.remove(day);
                }
              }),
            ),
        ]),
        const SizedBox(height: 18),
        Wrap(spacing: 8, children: [
          TextButton(onPressed: () => setState(() { selected..clear()..addAll([1, 2, 3, 4, 5]); }), child: const Text('工作日')),
          TextButton(onPressed: () => setState(() { selected..clear()..addAll([1, 2, 3, 4, 5, 6, 7]); }), child: const Text('全部显示')),
        ]),
      ])),
      Padding(padding: const EdgeInsets.fromLTRB(20, 8, 20, 16), child: SizedBox(width: double.infinity, child: FilledButton(
        onPressed: () async {
          await widget.store.replace(widget.store.value.copyWith(visibleWeekdays: selected.toList()..sort()));
          if (context.mounted) Navigator.pop(context);
        },
        child: const Text('保存显示设置'),
      ))),
    ])),
  );
}

class PeriodSettings extends StatefulWidget {
  const PeriodSettings({super.key, required this.store});
  final ScheduleStore store;

  @override
  State<PeriodSettings> createState() => _PeriodSettingsState();
}

class _PeriodSettingsState extends State<PeriodSettings> {
  late List<PeriodSlot> slots = [...widget.store.value.periods];

  static const sections = [('morning', '上午'), ('afternoon', '下午'), ('evening', '晚间')];

  int _minutes(String value) {
    final parts = value.split(':').map(int.parse).toList();
    return parts[0] * 60 + parts[1];
  }

  String _clock(int minutes) => '${(minutes ~/ 60).toString().padLeft(2, '0')}:${(minutes % 60).toString().padLeft(2, '0')}';

  void changeCount(String section, int delta) {
    final matches = [for (var i = 0; i < slots.length; i++) if (slots[i].section == section) i];
    if (delta < 0) {
      if (matches.isEmpty || (section == 'morning' && matches.length == 1)) return;
      setState(() => slots.removeAt(matches.last));
      return;
    }
    if (matches.length >= 12 || slots.length >= 24) return;
    final start = matches.isEmpty
        ? section == 'morning' ? 8 * 60 : section == 'afternoon' ? 13 * 60 + 45 : 19 * 60
        : _minutes(slots[matches.last].end) + 5;
    if (start + 45 > 23 * 60 + 59) return;
    final firstEvening = slots.indexWhere((e) => e.section == 'evening');
    final insertAt = matches.isNotEmpty ? matches.last + 1 :
        section == 'morning' ? 0 : section == 'afternoon' ? (firstEvening < 0 ? slots.length : firstEvening) : slots.length;
    setState(() => slots.insert(insertAt, PeriodSlot(_clock(start), _clock(start + 45), section)));
  }

  Future<void> pick(int index, bool beginning) async {
    final current = beginning ? slots[index].start : slots[index].end;
    final parts = current.split(':').map(int.parse).toList();
    final chosen = await showTimePicker(
      context: context,
      initialTime: TimeOfDay(hour: parts[0], minute: parts[1]),
      builder: (context, child) => MediaQuery(data: MediaQuery.of(context).copyWith(alwaysUse24HourFormat: true), child: child!),
    );
    if (chosen == null) return;
    final value = '${chosen.hour.toString().padLeft(2, '0')}:${chosen.minute.toString().padLeft(2, '0')}';
    setState(() => slots[index] = beginning ? slots[index].copyWith(start: value) : slots[index].copyWith(end: value));
  }

  Future<void> save() async {
    if (slots.any((slot) => !validTime(slot.start, slot.end)) ||
        [for (var i = 1; i < slots.length; i++) _minutes(slots[i].start) < _minutes(slots[i - 1].end)].contains(true)) {
      ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('请检查节次时间：结束须晚于开始，节次须按时间先后排列。')));
      return;
    }
    final current = widget.store.value;
    String updatedTime(String value, bool isStart) {
      for (final section in sections) {
        final old = current.periods.where((e) => e.section == section.$1).toList();
        final next = slots.where((e) => e.section == section.$1).toList();
        for (var i = 0; i < old.length && i < next.length; i++) {
          if ((isStart ? old[i].start : old[i].end) == value) return isStart ? next[i].start : next[i].end;
        }
      }
      return value;
    }
    final lessons = current.lessons.map((e) => e.copyWith(start: updatedTime(e.start, true), end: updatedTime(e.end, false))).toList();
    await widget.store.replace(current.copyWith(periods: slots, lessons: lessons));
    if (mounted) Navigator.pop(context);
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('节次和时间')),
    body: SafeArea(child: Column(children: [
      Expanded(child: ListView(padding: const EdgeInsets.fromLTRB(20, 12, 20, 25), children: [
        const Text('编辑上课时间', style: TextStyle(color: ink, fontSize: 27, fontWeight: FontWeight.w800)),
        const SizedBox(height: 7),
        const Text('调整上午、下午或晚间节数，并点时间修改。与旧节次完全对应的课程时间会同步更新。', style: TextStyle(color: muted)),
        const SizedBox(height: 19),
        for (final section in sections) ...[
          Row(children: [
            Expanded(child: Text(section.$2, style: const TextStyle(color: ink, fontSize: 20, fontWeight: FontWeight.w800))),
            IconButton(onPressed: () => changeCount(section.$1, -1), icon: const Icon(Icons.remove_circle_outline)),
            Text('${slots.where((e) => e.section == section.$1).length} 节', style: const TextStyle(color: ink, fontWeight: FontWeight.w700)),
            IconButton(onPressed: () => changeCount(section.$1, 1), icon: const Icon(Icons.add_circle_outline)),
          ]),
          for (var index = 0; index < slots.length; index++)
            if (slots[index].section == section.$1)
              Padding(padding: const EdgeInsets.only(bottom: 8), child: softCard(child: Row(children: [
                SizedBox(width: 54, child: Text('第 ${index + 1} 节', style: const TextStyle(color: ink, fontWeight: FontWeight.w700))),
                Expanded(child: TextButton(onPressed: () => pick(index, true), child: Text(slots[index].start))),
                const Text('—', style: TextStyle(color: muted)),
                Expanded(child: TextButton(onPressed: () => pick(index, false), child: Text(slots[index].end))),
              ]))),
          const SizedBox(height: 13),
        ],
      ])),
      Padding(padding: const EdgeInsets.fromLTRB(20, 8, 20, 16), child: SizedBox(width: double.infinity, child: FilledButton(onPressed: save, child: const Text('保存时间表')))),
    ])),
  );
}

