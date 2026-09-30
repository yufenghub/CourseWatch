import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';
import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:image_picker/image_picker.dart';
import 'app_theme.dart';
import 'calendar_export.dart';
import 'calendar_import.dart';
import 'lesson_editor.dart';
import 'main.dart' show LessonCard;
import 'schedule.dart';
import 'schedule_store.dart';
import 'public_online_import.dart';

class ImportScreen extends StatefulWidget {
  const ImportScreen({
    super.key,
    required this.store,
    this.startScreenshotImport = false,
  });
  final ScheduleStore store;
  final bool startScreenshotImport;
  @override
  State<ImportScreen> createState() => _ImportScreenState();
}

class _ImportScreenState extends State<ImportScreen> {
  bool busy = false;
  String? error;
  String progress = '正在读取课表，请稍候…';

  @override
  void initState() {
    super.initState();
    if (widget.startScreenshotImport) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) directOnlineScreenshot();
      });
    }
  }

  Future<void> directOnlineScreenshot() async {
    try {
      final file = await ImagePicker().pickImage(
        source: ImageSource.gallery,
        maxWidth: 3000,
        maxHeight: 4000,
        imageQuality: 95,
      );
      if (file == null) return;
      setState(() {
        busy = true;
        error = null;
      });
      final result = await recognizePublicOnlineSchedule(
        file.path,
        onProgress: (message) {
          if (mounted) setState(() => progress = message);
        },
      );
      if (!mounted) return;
      final saved = await Navigator.push<bool>(
        context,
        MaterialPageRoute(
          builder: (_) => DraftPage(
            store: widget.store,
            initial: result.lessons,
            source: '截图识别',
            screenshotPath: file.path,
            rawText: result.rawText,
            suggestedPeriods: result.suggestedPeriods,
          ),
        ),
      );
      if (saved == true && mounted) Navigator.pop(context, true);
    } catch (e) {
      if (mounted) setState(() => error = '导入失败：$e');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> importFile() async {
    try {
      final file = await FilePicker.pickFile(
        type: FileType.custom,
        allowedExtensions: ['md', 'json', 'ics'],
      );
      if (file == null) return;
      setState(() {
        busy = true;
        error = null;
      });
      final bytes = await file.readAsBytes();
      if (bytes.length > 1024 * 1024) throw const FormatException('文件超过 1 MB');
      final content = utf8
          .decode(bytes, allowMalformed: true)
          .replaceFirst('\uFEFF', '');
      final schedule = file.name.toLowerCase().endsWith('.ics')
          ? parseCalendarIcs(content)
          : parseScheduleFile(content);
      if (!mounted) return;
      final saved = await Navigator.push<bool>(
        context,
        MaterialPageRoute(
          builder: (_) => DraftPage(
            store: widget.store,
            initial: schedule.lessons,
            source: file.name,
            importedSchedule: schedule,
          ),
        ),
      );
      if (saved == true && mounted) Navigator.pop(context, true);
    } catch (e) {
      if (mounted) setState(() => error = '导入失败：$e');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> export(String format) async {
    if (widget.store.value.lessons.isEmpty) {
      setState(() => error = '请先添加课程再导出');
      return;
    }
    try {
      final text = format == 'json'
          ? const JsonEncoder.withIndent(
              '  ',
            ).convert(widget.store.value.toJson())
          : format == 'ics'
          ? widget.store.value.toCalendarIcs()
          : widget.store.value.toWatchMarkdown();
      final uri = await FilePicker.saveFile(
        fileName: format == 'json'
            ? 'coursewatch.json'
            : format == 'ics'
            ? 'coursewatch.ics'
            : 'schedule.md',
        bytes: Uint8List.fromList(utf8.encode(text)),
        mimeType: format == 'json'
            ? 'application/json'
            : format == 'ics'
            ? 'text/calendar'
            : 'text/markdown',
      );
      if (uri != null && mounted) {
        ScaffoldMessenger.of(
          context,
        ).showSnackBar(const SnackBar(content: Text('课表已导出')));
      }
    } catch (e) {
      if (mounted) setState(() => error = '导出失败：$e');
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('导入与备份')),
    body: SafeArea(
      child: ListView(
        padding: const EdgeInsets.fromLTRB(20, 9, 20, 30),
        children: [
          const Text('拍下或选择课表截图，识别课程后逐项确认。', style: TextStyle(color: muted)),
          const SizedBox(height: 24),
          if (busy) ...[
            const LinearProgressIndicator(),
            const SizedBox(height: 15),
            Text(progress, style: const TextStyle(color: muted)),
            const SizedBox(height: 18),
          ],
          if (error != null) ...[
            softCard(
              color: const Color(0xFFFFECE9),
              child: Text(
                error!,
                style: const TextStyle(color: Color(0xFF9D3B30)),
              ),
            ),
            const SizedBox(height: 15),
          ],
          _option(
            Icons.auto_fix_high_outlined,
            '一键导入课表',
            directOnlineScreenshot,
            color: ink,
            foreground: Colors.white,
          ),
          const SizedBox(height: 13),
          _option(Icons.file_open_outlined, '导入课表文件', importFile),
          const SizedBox(height: 29),
          sectionLabel('备份课程'),
          Row(
            children: [
              Expanded(
                child: OutlinedButton.icon(
                  onPressed: () => export('md'),
                  icon: const Icon(Icons.download_outlined),
                  label: const Text('导出 Markdown'),
                ),
              ),
              const SizedBox(width: 10),
              Expanded(
                child: OutlinedButton.icon(
                  onPressed: () => export('json'),
                  icon: const Icon(Icons.data_object),
                  label: const Text('导出 JSON'),
                ),
              ),
            ],
          ),
          const SizedBox(height: 10),
          SizedBox(
            width: double.infinity,
            child: OutlinedButton.icon(
              onPressed: () => export('ics'),
              icon: const Icon(Icons.event_available_outlined),
              label: const Text('导出通用日历 ICS'),
            ),
          ),
        ],
      ),
    ),
  );

  Widget _option(
    IconData icon,
    String title,
    VoidCallback onTap, {
    Color color = Colors.white,
    Color foreground = ink,
  }) => InkWell(
    onTap: busy ? null : onTap,
    borderRadius: BorderRadius.circular(23),
    child: Container(
      padding: const EdgeInsets.all(20),
      decoration: BoxDecoration(
        color: color,
        borderRadius: BorderRadius.circular(23),
        border: Border.all(color: color == Colors.white ? outline : color),
      ),
      child: Row(
        children: [
          Icon(icon, size: 29, color: foreground),
          const SizedBox(width: 17),
          Expanded(
            child: Text(
              title,
              style: TextStyle(
                color: foreground,
                fontSize: 17,
                fontWeight: FontWeight.w800,
              ),
            ),
          ),
          Icon(Icons.arrow_forward, color: foreground, size: 20),
        ],
      ),
    ),
  );
}

class DraftPage extends StatefulWidget {
  const DraftPage({
    super.key,
    required this.store,
    required this.initial,
    required this.source,
    this.importedSchedule,
    this.screenshotPath,
    this.rawText,
    this.suggestedPeriods,
  });
  final ScheduleStore store;
  final List<Lesson> initial;
  final String source;
  final Schedule? importedSchedule;
  final String? screenshotPath;
  final String? rawText;
  final List<PeriodSlot>? suggestedPeriods;
  @override
  State<DraftPage> createState() => _DraftPageState();
}

class _DraftPageState extends State<DraftPage> {
  late final List<Lesson> draft = [...widget.initial];
  bool replaceExisting = true;
  bool applySuggestedPeriods = true;
  late DateTime semesterStart =
      widget.importedSchedule?.semesterStart ??
      widget.store.value.semesterStart;

  Future<void> edit([Lesson? lesson]) async {
    final result = await Navigator.push<Object?>(
      context,
      MaterialPageRoute(
        builder: (_) => LessonEditor(
          initial: lesson,
          periods: applySuggestedPeriods
              ? widget.suggestedPeriods ?? widget.store.value.periods
              : widget.store.value.periods,
        ),
      ),
    );
    if (result is Lesson) {
      setState(() {
        final index = draft.indexWhere((e) => e.id == result.id);
        if (index < 0) {
          draft.add(result);
        } else {
          draft[index] = result;
        }
      });
    } else if (result == 'delete' && lesson != null) {
      setState(() => draft.removeWhere((e) => e.id == lesson.id));
    }
  }

  Future<void> confirm() async {
    if (draft.isEmpty) {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(const SnackBar(content: Text('请先添加至少一门课程')));
      return;
    }
    final current = widget.store.value;
    final combined = replaceExisting ? draft : [...current.lessons, ...draft];
    final unique = <String, Lesson>{};
    for (final lesson in combined) {
      unique['${lesson.weekday}|${lesson.start}|${lesson.name}|${lesson.weeks}'] =
          lesson;
    }
    await widget.store.replace(
      current.copyWith(
        semesterStart: semesterStart,
        visibleWeekdays: ({
          ...current.visibleWeekdays,
          ...draft.map((l) => l.weekday),
        }.toList()..sort()),
        reminderMinutes: widget.importedSchedule?.reminderMinutes,
        periods:
            widget.importedSchedule?.periods ??
            (applySuggestedPeriods ? widget.suggestedPeriods : null),
        lessons: unique.values.toList(),
      ),
    );
    if (!mounted) return;
    Navigator.pop(context, true);
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          '已保存 ${draft.map((e) => e.name.trim()).toSet().length} 门课程',
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('确认识别结果')),
    body: SafeArea(
      child: Column(
        children: [
          Expanded(
            child: ListView(
              padding: const EdgeInsets.fromLTRB(20, 8, 20, 20),
              children: [
                Text(
                  '找到 ${draft.map((e) => e.name.trim()).toSet().length} 门课程',
                  style: const TextStyle(
                    fontSize: 28,
                    fontWeight: FontWeight.w800,
                    color: ink,
                  ),
                ),
                const SizedBox(height: 6),
                Text(
                  '共 ${draft.length} 个上课时段 · 来自 ${widget.source} · 点课程可修改',
                  style: const TextStyle(color: muted),
                ),
                const SizedBox(height: 18),
                softCard(
                  child: Material(
                    color: Colors.transparent,
                    child: ListTile(
                      contentPadding: EdgeInsets.zero,
                      title: const Text('第一教学周开始日期'),
                      subtitle: Text(
                        '${isoDate(semesterStart)} · 用于计算课程周次和提醒日期',
                      ),
                      trailing: const Icon(Icons.calendar_month_outlined),
                      onTap: () async {
                        final picked = await showDatePicker(
                          context: context,
                          initialDate: semesterStart,
                          firstDate: DateTime(2020),
                          lastDate: DateTime(2040),
                          helpText: '选择第一教学周开始日期',
                        );
                        if (picked != null && mounted) {
                          setState(
                            () => semesterStart = Schedule.monday(picked),
                          );
                        }
                      },
                    ),
                  ),
                ),
                const SizedBox(height: 16),
                if (widget.screenshotPath != null) ...[
                  ClipRRect(
                    borderRadius: BorderRadius.circular(18),
                    child: Image.file(
                      File(widget.screenshotPath!),
                      height: 150,
                      width: double.infinity,
                      fit: BoxFit.cover,
                    ),
                  ),
                  const SizedBox(height: 16),
                ],
                softCard(
                  color: const Color(0xFFFFF0DA),
                  child: const Row(
                    children: [
                      Icon(Icons.fact_check_outlined, color: Color(0xFF9C6835)),
                      SizedBox(width: 11),
                      Expanded(
                        child: Text(
                          '保存前请检查星期、上下课时间、地点和周次。没有写明的内容会采用推测值。',
                          style: TextStyle(color: ink, height: 1.42),
                        ),
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 20),
                ...draft.map(
                  (e) => Padding(
                    padding: const EdgeInsets.only(bottom: 10),
                    child: LessonCard(lesson: e, onTap: () => edit(e)),
                  ),
                ),
                OutlinedButton.icon(
                  onPressed: () => edit(),
                  icon: const Icon(Icons.add),
                  label: const Text('补充一门课程'),
                ),
                if (draft.isEmpty && widget.rawText != null) ...[
                  const SizedBox(height: 16),
                  sectionLabel('识别出的文字'),
                  softCard(
                    child: SelectableText(
                      widget.rawText!.isEmpty
                          ? '没有识别到文字，请换一张清晰截图。'
                          : widget.rawText!,
                    ),
                  ),
                ],
                const SizedBox(height: 13),
                if (widget.suggestedPeriods != null)
                  SwitchListTile.adaptive(
                    value: applySuggestedPeriods,
                    onChanged: (v) => setState(() => applySuggestedPeriods = v),
                    title: Text(
                      '使用识别出的 ${widget.suggestedPeriods!.length} 节课时间表',
                    ),
                    subtitle: const Text('请核对每节课的钟点；截图没有写明时采用估计时间，可从课表左侧修改。'),
                    contentPadding: EdgeInsets.zero,
                  ),
                SwitchListTile.adaptive(
                  value: replaceExisting,
                  onChanged: (v) => setState(() => replaceExisting = v),
                  title: const Text('替换现有课程'),
                  subtitle: const Text('关闭时将识别结果合并到已有课表'),
                  contentPadding: EdgeInsets.zero,
                ),
              ],
            ),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(20, 7, 20, 12),
            child: SizedBox(
              width: double.infinity,
              child: FilledButton(
                onPressed: confirm,
                child: const Text('保存到我的课表'),
              ),
            ),
          ),
        ],
      ),
    ),
  );
}
