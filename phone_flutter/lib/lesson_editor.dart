import 'package:flutter/material.dart';
import 'app_theme.dart';
import 'schedule.dart';

const editorBackground = Colors.white;
const editorSurface = Color(0xFFF2F6F4);
const editorInk = Color(0xFF183239);
const editorMuted = Color(0xFF667C80);

class LessonEditor extends StatefulWidget {
  const LessonEditor({
    super.key,
    this.initial,
    this.periods = defaultPeriodSlots,
    this.prefillWeekday,
    this.prefillStart,
    this.prefillEnd,
  });
  final Lesson? initial;
  final List<PeriodSlot> periods;
  final int? prefillWeekday;
  final String? prefillStart;
  final String? prefillEnd;

  @override
  State<LessonEditor> createState() => _LessonEditorState();
}

class _LessonEditorState extends State<LessonEditor> {
  Widget weekButton(String label, bool selected, VoidCallback onTap) =>
      Material(
        color: selected ? const Color(0xFFD9F4EB) : editorSurface,
        borderRadius: BorderRadius.circular(12),
        child: InkWell(
          onTap: onTap,
          borderRadius: BorderRadius.circular(12),
          child: SizedBox(
            height: 44,
            child: Center(
              child: Text(
                label,
                style: TextStyle(
                  color: selected ? const Color(0xFF087E78) : editorInk,
                  fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
                ),
              ),
            ),
          ),
        ),
      );

  late final TextEditingController name;
  late final TextEditingController room;
  late final TextEditingController teacher;
  late Set<int> selectedWeeks;
  late int weekMode;
  late int weekday;
  late String start;
  late String end;
  late int color;

  @override
  void initState() {
    super.initState();
    final lesson = widget.initial;
    name = TextEditingController(text: lesson?.name ?? '');
    room = TextEditingController(text: lesson?.room ?? '');
    teacher = TextEditingController(text: lesson?.teacher ?? '');
    final sourceWeeks = lesson?.weeks ?? '1-20';
    selectedWeeks = {
      for (var i = 1; i <= 20; i++)
        if (occursInWeek(sourceWeeks, i)) i,
    };
    weekMode = sourceWeeks.contains('单')
        ? 1
        : sourceWeeks.contains('双')
        ? 2
        : selectedWeeks.length == 20
        ? 0
        : 3;
    weekday =
        lesson?.weekday ?? widget.prefillWeekday ?? DateTime.now().weekday;
    start = lesson?.start ?? widget.prefillStart ?? widget.periods.first.start;
    end =
        lesson?.end ??
        widget.prefillEnd ??
        (widget.periods.length > 1
            ? widget.periods[1].end
            : widget.periods.first.end);
    color = lesson?.color ?? 0;
  }

  @override
  void dispose() {
    for (final controller in [name, room, teacher]) {
      controller.dispose();
    }
    super.dispose();
  }

  Future<void> pickTime(bool isStart) async {
    final parts = (isStart ? start : end).split(':');
    final selected = await showTimePicker(
      context: context,
      initialTime: TimeOfDay(
        hour: int.parse(parts[0]),
        minute: int.parse(parts[1]),
      ),
      initialEntryMode: TimePickerEntryMode.dial,
    );
    if (selected == null) return;
    setState(() {
      final text =
          '${selected.hour.toString().padLeft(2, '0')}:'
          '${selected.minute.toString().padLeft(2, '0')}';
      if (isStart) {
        start = text;
      } else {
        end = text;
      }
    });
  }

  void save() {
    if (name.text.trim().isEmpty) {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(const SnackBar(content: Text('请填写课程名称')));
      return;
    }
    if (!validTime(start, end)) {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(const SnackBar(content: Text('下课时间必须晚于上课时间')));
      return;
    }
    if (selectedWeeks.isEmpty) {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(const SnackBar(content: Text('周次格式示例：1-16 或 1-16(单)')));
      return;
    }
    Navigator.pop(
      context,
      Lesson(
        id: widget.initial?.id ?? '${DateTime.now().microsecondsSinceEpoch}',
        name: name.text.trim(),
        room: room.text.trim(),
        teacher: teacher.text.trim(),
        weekday: weekday,
        start: start,
        end: end,
        weeks: weekMode == 0
            ? '1-20'
            : weekMode == 1
            ? '1-20(单)'
            : weekMode == 2
            ? '1-20(双)'
            : formatWeeks((selectedWeeks.toList()..sort()).join(',')),
        color: color,
      ),
    );
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: editorBackground,
    appBar: AppBar(
      backgroundColor: editorBackground,
      foregroundColor: editorInk,
      title: Text(widget.initial == null ? '添加课程' : '编辑课程'),
      actions: widget.initial == null
          ? null
          : [
              IconButton(
                tooltip: '删除课程',
                icon: const Icon(Icons.delete_outline),
                onPressed: () async {
                  final yes = await showDialog<bool>(
                    context: context,
                    builder: (context) => AlertDialog(
                      title: const Text('删除这门课程？'),
                      content: const Text('删除后会从手机课表中移除。'),
                      actions: [
                        TextButton(
                          onPressed: () => Navigator.pop(context, false),
                          child: const Text('取消'),
                        ),
                        FilledButton(
                          onPressed: () => Navigator.pop(context, true),
                          child: const Text('删除'),
                        ),
                      ],
                    ),
                  );
                  if (yes == true && context.mounted) {
                    Navigator.pop(context, 'delete');
                  }
                },
              ),
            ],
    ),
    body: SafeArea(
      child: Column(
        children: [
          Expanded(
            child: ListView(
              padding: const EdgeInsets.fromLTRB(20, 8, 20, 20),
              children: [
                const Text(
                  '课程信息',
                  style: TextStyle(
                    fontSize: 27,
                    fontWeight: FontWeight.w800,
                    color: editorInk,
                  ),
                ),
                const SizedBox(height: 7),
                const Text(
                  '同名课程归为一门，时段可分别安排。',
                  style: TextStyle(color: editorMuted),
                ),
                const SizedBox(height: 26),
                _field('课程名称', name, hint: '例如：高等数学'),
                const SizedBox(height: 17),
                _field('上课地点', room, hint: '例如：教学楼 A201'),
                const SizedBox(height: 17),
                _field('教师（可选）', teacher, hint: '例如：王老师'),
                const SizedBox(height: 22),
                const Text(
                  '星期',
                  style: TextStyle(
                    fontWeight: FontWeight.w700,
                    color: editorInk,
                  ),
                ),
                const SizedBox(height: 11),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: List.generate(7, (i) {
                    final day = i + 1;
                    return ChoiceChip(
                      label: Text('周${weekdayNames[i]}'),
                      showCheckmark: false,
                      selected: weekday == day,
                      selectedColor: const Color(0xFFD9F4EB),
                      backgroundColor: editorSurface,
                      labelStyle: const TextStyle(color: editorInk),
                      onSelected: (_) => setState(() => weekday = day),
                    );
                  }),
                ),
                const SizedBox(height: 22),
                const Text(
                  '上课时间',
                  style: TextStyle(
                    fontWeight: FontWeight.w700,
                    color: editorInk,
                  ),
                ),
                const SizedBox(height: 11),
                Row(
                  children: [
                    Expanded(
                      child: _timeCard('开始', start, () => pickTime(true)),
                    ),
                    const Padding(
                      padding: EdgeInsets.symmetric(horizontal: 10),
                      child: Icon(
                        Icons.arrow_forward_rounded,
                        color: editorMuted,
                      ),
                    ),
                    Expanded(
                      child: _timeCard('结束', end, () => pickTime(false)),
                    ),
                  ],
                ),
                const SizedBox(height: 11),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    for (
                      var first = 0;
                      first < widget.periods.length;
                      first++
                    ) ...[
                      ActionChip(
                        label: Text('第${first + 1}节'),
                        backgroundColor: editorSurface,
                        labelStyle: const TextStyle(color: editorInk),
                        onPressed: () => setState(() {
                          start = widget.periods[first].start;
                          end = widget.periods[first].end;
                        }),
                      ),
                      if (first + 1 < widget.periods.length &&
                          widget.periods[first].section ==
                              widget.periods[first + 1].section)
                        ActionChip(
                          label: Text('第${first + 1}–${first + 2}节'),
                          backgroundColor: editorSurface,
                          labelStyle: const TextStyle(color: editorInk),
                          onPressed: () => setState(() {
                            start = widget.periods[first].start;
                            end = widget.periods[first + 1].end;
                          }),
                        ),
                    ],
                  ],
                ),
                const SizedBox(height: 19),
                const Text(
                  '上课周数',
                  style: TextStyle(
                    fontWeight: FontWeight.w700,
                    color: editorInk,
                  ),
                ),
                const SizedBox(height: 10),
                Row(
                  children: [
                    for (final (index, label) in [
                      (0, '全部'),
                      (1, '单周'),
                      (2, '双周'),
                      (3, '自选'),
                    ]) ...[
                      if (index > 0) const SizedBox(width: 8),
                      Expanded(
                        child: weekButton(
                          label,
                          weekMode == index,
                          () => setState(() {
                            weekMode = index;
                            if (index == 0) {
                              selectedWeeks = {for (var i = 1; i <= 20; i++) i};
                            }
                            if (index == 1) {
                              selectedWeeks = {
                                for (var i = 1; i <= 20; i += 2) i,
                              };
                            }
                            if (index == 2) {
                              selectedWeeks = {
                                for (var i = 2; i <= 20; i += 2) i,
                              };
                            }
                          }),
                        ),
                      ),
                    ],
                  ],
                ),
                const SizedBox(height: 11),
                Column(
                  children: [
                    for (var row = 0; row < 4; row++) ...[
                      if (row > 0) const SizedBox(height: 7),
                      Row(
                        children: [
                          for (var column = 0; column < 5; column++) ...[
                            if (column > 0) const SizedBox(width: 7),
                            Expanded(
                              child: Builder(
                                builder: (context) {
                                  final week = row * 5 + column + 1;
                                  return weekButton(
                                    '$week',
                                    selectedWeeks.contains(week),
                                    () => setState(() {
                                      weekMode = 3;
                                      if (selectedWeeks.contains(week)) {
                                        selectedWeeks.remove(week);
                                      } else {
                                        selectedWeeks.add(week);
                                      }
                                    }),
                                  );
                                },
                              ),
                            ),
                          ],
                        ],
                      ),
                    ],
                  ],
                ),
                const SizedBox(height: 22),
                const Text(
                  '课程颜色',
                  style: TextStyle(
                    fontWeight: FontWeight.w700,
                    color: editorInk,
                  ),
                ),
                const SizedBox(height: 10),
                Column(
                  children: [
                    for (var row = 0; row < 2; row++) ...[
                      if (row > 0) const SizedBox(height: 20),
                      Row(
                        mainAxisAlignment: MainAxisAlignment.spaceBetween,
                        children: [
                          for (var column = 0; column < 6; column++)
                            Builder(
                              builder: (context) {
                                final i = row * 6 + column;
                                return InkWell(
                                  onTap: () => setState(() => color = i),
                                  borderRadius: BorderRadius.circular(30),
                                  child: Container(
                                    width: 42,
                                    height: 42,
                                    decoration: BoxDecoration(
                                      color: lessonAccents[i],
                                      shape: BoxShape.circle,
                                      border: Border.all(
                                        color: color == i
                                            ? const Color(0xFF8DE8D8)
                                            : Colors.transparent,
                                        width: 3,
                                      ),
                                    ),
                                    child: color == i
                                        ? const Icon(
                                            Icons.check,
                                            color: Colors.white,
                                            size: 20,
                                          )
                                        : null,
                                  ),
                                );
                              },
                            ),
                        ],
                      ),
                    ],
                  ],
                ),
              ],
            ),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(20, 8, 20, 12),
            child: SizedBox(
              width: double.infinity,
              child: FilledButton(
                onPressed: save,
                style: FilledButton.styleFrom(
                  backgroundColor: const Color(0xFF087E78),
                  foregroundColor: Colors.white,
                ),
                child: const Text('保存课程'),
              ),
            ),
          ),
        ],
      ),
    ),
  );

  Widget _field(
    String label,
    TextEditingController controller, {
    required String hint,
  }) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(
        label,
        style: const TextStyle(fontWeight: FontWeight.w700, color: editorInk),
      ),
      const SizedBox(height: 9),
      TextField(
        controller: controller,
        style: const TextStyle(color: editorInk),
        cursorColor: const Color(0xFF087E78),
        textInputAction: TextInputAction.next,
        decoration: InputDecoration(
          hintText: hint,
          hintStyle: const TextStyle(color: editorMuted),
          filled: true,
          fillColor: editorSurface,
          enabledBorder: OutlineInputBorder(
            borderRadius: BorderRadius.circular(17),
            borderSide: const BorderSide(color: Color(0xFFE1E9E5)),
          ),
          focusedBorder: OutlineInputBorder(
            borderRadius: BorderRadius.circular(17),
            borderSide: const BorderSide(color: Color(0xFF087E78), width: 2),
          ),
        ),
      ),
    ],
  );

  Widget _timeCard(String label, String value, VoidCallback onTap) => InkWell(
    onTap: onTap,
    borderRadius: BorderRadius.circular(16),
    child: softCard(
      color: editorSurface,
      padding: const EdgeInsets.symmetric(horizontal: 15, vertical: 13),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label, style: const TextStyle(color: editorMuted, fontSize: 12)),
          const SizedBox(height: 4),
          Text(
            value,
            style: const TextStyle(
              color: editorInk,
              fontSize: 20,
              fontWeight: FontWeight.w800,
            ),
          ),
        ],
      ),
    ),
  );
}
