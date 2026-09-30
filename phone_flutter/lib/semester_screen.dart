import 'package:flutter/material.dart';
import 'app_theme.dart';
import 'schedule.dart';
import 'schedule_store.dart';

class SemesterScreen extends StatefulWidget {
  const SemesterScreen({super.key, required this.store});
  final ScheduleStore store;

  @override
  State<SemesterScreen> createState() => _SemesterScreenState();
}

class _SemesterScreenState extends State<SemesterScreen> {
  Future<void> add() async {
    var start = Schedule.monday(DateTime.now());
    final baseName = defaultSemesterName(start);
    var suggestedName = baseName;
    for (
      var number = 2;
      widget.store.semesters.any((entry) => entry.name == suggestedName);
      number++
    ) {
      suggestedName = '$baseName $number';
    }
    final name = TextEditingController(text: suggestedName);
    try {
      final result = await showDialog<bool>(
        context: context,
        builder: (dialogContext) => StatefulBuilder(
          builder: (context, refresh) => AlertDialog(
            title: const Text('新建学期'),
            content: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                TextField(
                  controller: name,
                  decoration: const InputDecoration(labelText: '学期名称'),
                ),
                const SizedBox(height: 15),
                ListTile(
                  contentPadding: EdgeInsets.zero,
                  leading: const Icon(Icons.event_outlined),
                  title: const Text('第一教学周'),
                  subtitle: Text('${isoDate(start)} · 周一'),
                  onTap: () async {
                    final chosen = await showDatePicker(
                      context: dialogContext,
                      initialDate: start,
                      firstDate: DateTime(2020),
                      lastDate: DateTime(2040),
                    );
                    if (chosen != null) {
                      refresh(() => start = Schedule.monday(chosen));
                    }
                  },
                ),
              ],
            ),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(context, false),
                child: const Text('取消'),
              ),
              FilledButton(
                onPressed: () => Navigator.pop(context, true),
                child: const Text('创建'),
              ),
            ],
          ),
        ),
      );
      if (result == true && name.text.trim().isNotEmpty) {
        await widget.store.addSemester(name.text.trim(), start);
      }
    } finally {
      name.dispose();
    }
  }

  Future<void> rename(SemesterEntry entry) async {
    final controller = TextEditingController(text: entry.name);
    try {
      final result = await showDialog<String>(
        context: context,
        builder: (context) => AlertDialog(
          title: const Text('重命名学期'),
          content: TextField(controller: controller, autofocus: true),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(context, controller.text),
              child: const Text('保存'),
            ),
          ],
        ),
      );
      if (result != null && result.trim().isNotEmpty) {
        await widget.store.renameSemester(entry.id, result);
      }
    } finally {
      controller.dispose();
    }
  }

  Future<void> delete(SemesterEntry entry) async {
    if (widget.store.semesters.length < 2) return;
    final yes = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text('删除“${entry.name}”？'),
        content: const Text('该学期内的课程会一同删除。'),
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
    if (yes == true) await widget.store.deleteSemester(entry.id);
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('选择学期')),
    body: SafeArea(
      child: AnimatedBuilder(
        animation: widget.store,
        builder: (context, _) => ListView(
          padding: const EdgeInsets.fromLTRB(20, 12, 20, 40),
          children: [
            const Text(
              '切换后，今日课程、小组件和发送到手表都会使用当前学期。',
              style: TextStyle(color: muted),
            ),
            const SizedBox(height: 25),
            for (final entry in widget.store.semesters) ...[
              InkWell(
                onTap: () => widget.store.selectSemester(entry.id),
                borderRadius: BorderRadius.circular(22),
                child: softCard(
                  color: entry.id == widget.store.activeSemesterId
                      ? mint
                      : Colors.white,
                  child: Row(
                    children: [
                      Icon(
                        entry.id == widget.store.activeSemesterId
                            ? Icons.check_circle
                            : Icons.radio_button_unchecked,
                        color: sea,
                      ),
                      const SizedBox(width: 14),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              entry.name,
                              style: const TextStyle(
                                fontSize: 18,
                                fontWeight: FontWeight.w800,
                                color: ink,
                              ),
                            ),
                            const SizedBox(height: 5),
                            Text(
                              '第 1 周 ${isoDate(entry.schedule.semesterStart)} · ${entry.schedule.courseCount} 门课程',
                              style: const TextStyle(color: muted),
                            ),
                          ],
                        ),
                      ),
                      PopupMenuButton<String>(
                        tooltip: '学期操作',
                        onSelected: (choice) =>
                            choice == 'rename' ? rename(entry) : delete(entry),
                        itemBuilder: (_) => [
                          const PopupMenuItem(
                            value: 'rename',
                            child: Text('重命名'),
                          ),
                          if (widget.store.semesters.length > 1)
                            const PopupMenuItem(
                              value: 'delete',
                              child: Text('删除学期'),
                            ),
                        ],
                      ),
                    ],
                  ),
                ),
              ),
              const SizedBox(height: 11),
            ],
            const SizedBox(height: 10),
            FilledButton.icon(
              onPressed: add,
              icon: const Icon(Icons.add),
              label: const Text('新建学期'),
            ),
          ],
        ),
      ),
    ),
  );
}
