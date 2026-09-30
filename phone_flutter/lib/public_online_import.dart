import 'dart:convert';
import 'dart:io';
import 'dart:ui';

import 'package:http/http.dart' as http;

import 'screenshot_import.dart';
import 'table_geometry.dart';
import 'boxed_courses.dart';
import 'schedule.dart';

const publicOcrEndpoint = 'https://api.ocr.space/parse/image';
const _publicDemoKey = 'helloworld';

/// No account is needed. The public OCR response is converted into the same
/// editable course format as local OCR, then checked against the local result.
Future<ScreenshotDraft> recognizePublicOnlineSchedule(
  String path, {
  void Function(String)? onProgress,
}) async {
  final local = await recognizeScreenshot(path, onProgress: onProgress);
  if (local.usedBoxRecognition) return local;
  if (local.suggestedPeriods != null && local.lessons.length >= 5) {
    return _localFallback(local);
  }
  final file = File(path);
  if (await file.length() > 1024 * 1024) {
    return _localFallback(local);
  }
  try {
    final bytes = await file.readAsBytes();
    final codec = await instantiateImageCodec(bytes);
    final frame = await codec.getNextFrame();
    final width = frame.image.width.toDouble();
    final height = frame.image.height.toDouble();
    frame.image.dispose();
    codec.dispose();

    final client = http.Client();
    try {
      final request =
          http.MultipartRequest('POST', Uri.parse(publicOcrEndpoint))
            ..headers['apikey'] = _publicDemoKey
            ..fields['language'] = 'chs'
            ..fields['isOverlayRequired'] = 'true'
            ..fields['isTable'] = 'true'
            ..fields['OCREngine'] = '2'
            ..files.add(
              http.MultipartFile.fromBytes(
                'file',
                bytes,
                filename: path.toLowerCase().endsWith('.png')
                    ? 'schedule.png'
                    : 'schedule.jpg',
              ),
            );
      final response = await client
          .send(request)
          .timeout(const Duration(seconds: 30));
      if (response.statusCode != 200) return _localFallback(local);
      final online = draftFromPublicOcrResponse(
        jsonDecode(await response.stream.bytesToString()),
        width,
        height,
        geometry: local.tableGeometry,
      );
      return choosePublicOnlineDraft(online, local);
    } finally {
      client.close();
    }
  } catch (_) {
    return _localFallback(local);
  }
}

ScreenshotDraft draftFromPublicOcrResponse(
  Object? response,
  double width,
  double height, {
  TableGeometry? geometry,
}) {
  if (response is! Map ||
      response['IsErroredOnProcessing'] == true ||
      response['ParsedResults'] is! List) {
    throw const FormatException('在线 OCR 结果无效');
  }
  final pages = response['ParsedResults'] as List;
  final rawText = pages
      .whereType<Map>()
      .map((e) => '${e['ParsedText'] ?? ''}')
      .join('\n');
  final universityGrid = rawText.contains('学生个人课程表');
  final cells = <OcrCell>[];
  for (final page in pages.whereType<Map>()) {
    final overlay = page['TextOverlay'];
    if (overlay is! Map || overlay['Lines'] is! List) continue;
    for (final line in (overlay['Lines'] as List).whereType<Map>()) {
      final words = line['Words'];
      if (words is! List) continue;
      final groups = <int, List<Map>>{};
      for (final word in words.whereType<Map>()) {
        if ('${word['WordText'] ?? ''}'.trim().isEmpty) continue;
        final x = _number(word['Left']);
        final bounds = Rect.fromLTWH(
          x,
          _number(word['Top']),
          _number(word['Width']),
          _number(word['Height']),
        );
        final column = geometry != null
            ? geometry.boxes.indexWhere(
                (box) => box.bounds.contains(bounds.center),
              )
            : universityGrid && x >= width * .07
            ? ((x - width * .07) / (width * .9 / 5)).floor().clamp(0, 4) + 1
            : 0;
        if (column < 0) continue;
        groups.putIfAbsent(column, () => []).add(word);
      }
      for (final group in groups.values) {
        group.sort((a, b) => _number(a['Left']).compareTo(_number(b['Left'])));
        final left = group
            .map((e) => _number(e['Left']))
            .reduce((a, b) => a < b ? a : b);
        final top = group
            .map((e) => _number(e['Top']))
            .reduce((a, b) => a < b ? a : b);
        final right = group
            .map((e) => _number(e['Left']) + _number(e['Width']))
            .reduce((a, b) => a > b ? a : b);
        final bottom = group
            .map((e) => _number(e['Top']) + _number(e['Height']))
            .reduce((a, b) => a > b ? a : b);
        final text = group.map((e) => '${e['WordText']}').join('').trim();
        if (right > left && bottom > top) {
          cells.add(OcrCell(text, Rect.fromLTRB(left, top, right, bottom)));
        }
      }
    }
  }
  if (cells.isEmpty) throw const FormatException('在线 OCR 没有返回文字坐标');
  if (geometry != null) {
    final periods = periodSlotsFromTable(geometry);
    final lessons = <Lesson>[];
    var occupied = 0;
    for (final box in geometry.boxes) {
      final inside = cells
          .where((cell) => box.bounds.contains(cell.bounds.center))
          .map((cell) => GridText(cell.text, cell.bounds))
          .toList();
      final parsed = lessonsFromBox(inside, box, periods);
      if (parsed.isNotEmpty) occupied++;
      lessons.addAll(parsed);
    }
    if (lessons.isNotEmpty) {
      return ScreenshotDraft(
        mergeBoxLessons(lessons, periods),
        rawText,
        suggestedPeriods: periods,
        usedBoxRecognition: true,
        recognizedBoxes: occupied,
        tableGeometry: geometry,
      );
    }
  }
  return draftFromCells(cells, width, height, rawText);
}

ScreenshotDraft choosePublicOnlineDraft(
  ScreenshotDraft online,
  ScreenshotDraft local,
) {
  if (local.usedBoxRecognition) return local;
  if (local.lessons.isEmpty) return online;
  // The university-grid parser uses column and merged-cell positions to
  // separate overlapping week ranges. The online OCR returns mostly lines,
  // so its plausible-looking course count can still contain wrong cells.
  if (local.suggestedPeriods != null && local.lessons.length >= 5) {
    return _localFallback(local);
  }
  final manyFalseCourses =
      local.lessons.length >= 5 &&
      online.lessons.length > local.lessons.length * 1.5;
  final localNames = local.lessons.map((lesson) => lesson.name.trim()).toSet();
  final onlineNames = online.lessons
      .map((lesson) => lesson.name.trim())
      .toSet();
  final extraNames =
      localNames.length >= 5 && onlineNames.length > localNames.length + 1;
  final lostGrid =
      local.suggestedPeriods != null && online.suggestedPeriods == null;
  if (online.lessons.isEmpty || manyFalseCourses || extraNames || lostGrid) {
    return _localFallback(local);
  }
  return online;
}

ScreenshotDraft _localFallback(ScreenshotDraft local) => ScreenshotDraft(
  local.lessons,
  local.rawText,
  suggestedPeriods: local.suggestedPeriods,
  usedLocalFallback: true,
  usedBoxRecognition: local.usedBoxRecognition,
  recognizedBoxes: local.recognizedBoxes,
  tableGeometry: local.tableGeometry,
);

double _number(Object? value) => double.tryParse('$value') ?? 0;
