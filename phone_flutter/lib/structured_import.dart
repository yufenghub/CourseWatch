import 'dart:convert';
import 'dart:io';

import 'package:http/http.dart' as http;

import 'schedule.dart';
import 'screenshot_import.dart';

const geminiScheduleModel = 'gemini-3.5-flash-lite';
const geminiScheduleEndpoint =
    'https://generativelanguage.googleapis.com/v1beta/models/$geminiScheduleModel:generateContent';

const scheduleJsonSchema = <String, Object>{
  'type': 'object',
  'properties': {
    'period_count': {'type': 'integer', 'description': '课表中显示的总节数，无法判断时填 0'},
    'courses': {
      'type': 'array',
      'items': {
        'type': 'object',
        'properties': {
          'name': {'type': 'string', 'description': '课程名称'},
          'room': {'type': 'string', 'description': '教室，未知时为空字符串'},
          'teacher': {'type': 'string', 'description': '教师，未知时为空字符串'},
          'weekday': {'type': 'integer', 'description': '周一为 1，周日为 7'},
          'first_period': {'type': 'integer', 'description': '开始节次，从 1 开始'},
          'last_period': {'type': 'integer', 'description': '结束节次，包含该节'},
          'weeks': {'type': 'string', 'description': '例如 3-18、4-18(双)、1-16(单) 或 3-10,12-18'},
        },
        'required': ['name', 'room', 'teacher', 'weekday', 'first_period', 'last_period', 'weeks'],
      },
    },
  },
  'required': ['period_count', 'courses'],
};

const scheduleExtractionPrompt = '''请将这张大学课程表图片转换为结构化课表 JSON。
一门课程在同一个星期、节次和周次范围内只输出一条，不要按每节重复。合并单元格中若有两个不同周次的课程，必须拆成两条。
准确抄录课程名称、星期、开始和结束节次、周次、教室、教师。单周写为 1-20(单)，双周写为 1-20(双)；若图片只写具体起止周，则原样写范围。未知教室、教师填空字符串，未知周次填空字符串。
不要把姓名、学号、学院、课表标题、时间轴、备注、空白单元格当作课程。无法看清的内容不要编造。只输出符合给定 JSON Schema 的数据。''';

Map<String, Object> structuredRequestBody(List<int> imageBytes, String mimeType) => {
  'contents': [{
    'parts': [
      {'inlineData': {'mimeType': mimeType, 'data': base64Encode(imageBytes)}},
      {'text': scheduleExtractionPrompt},
    ],
  }],
  'generationConfig': {
    'responseFormat': {
      'text': {'mimeType': 'application/json', 'schema': scheduleJsonSchema},
    },
  },
};

Future<ScreenshotDraft> recognizeStructuredSchedule(String path, String apiKey) async {
  if (apiKey.trim().isEmpty) throw const FormatException('请填写 Gemini API Key');
  final bytes = await File(path).readAsBytes();
  if (bytes.length > 12 * 1024 * 1024) {
    throw const FormatException('图片超过 12 MB，请选择较小的课表截图');
  }
  final mimeType = bytes.length > 3 && bytes[0] == 0x89 && bytes[1] == 0x50
      ? 'image/png' : bytes.length > 2 && bytes[0] == 0xFF && bytes[1] == 0xD8
      ? 'image/jpeg' : null;
  if (mimeType == null) throw const FormatException('目前支持 JPG 和 PNG 截图');

  ScreenshotDraft? local;
  try {
    local = await recognizeScreenshot(path);
  } catch (_) {
    // Cloud extraction can still proceed if the device's OCR is unavailable.
  }
  final response = await http.post(Uri.parse(geminiScheduleEndpoint),
    headers: {'x-goog-api-key': apiKey.trim(), 'Content-Type': 'application/json'},
    body: jsonEncode(structuredRequestBody(bytes, mimeType)),
  ).timeout(const Duration(seconds: 90));
  final payload = jsonDecode(response.body);
  if (response.statusCode != 200) {
    final message = payload is Map && payload['error'] is Map
        ? '${(payload['error'] as Map)['message'] ?? '请求失败'}' : '请求失败';
    throw FormatException('Gemini HTTP ${response.statusCode}：$message');
  }
  try {
    return chooseStructuredDraft(draftFromGeminiResponse(payload), local);
  } on FormatException {
    if (local == null || local.lessons.isEmpty) rethrow;
    return ScreenshotDraft(local.lessons, local.rawText,
      suggestedPeriods: local.suggestedPeriods, usedLocalFallback: true);
  }
}

ScreenshotDraft draftFromGeminiResponse(Object? response) {
  if (response is! Map || response['candidates'] is! List) {
    throw const FormatException('结构化服务没有返回课程数据');
  }
  final candidates = response['candidates'] as List;
  if (candidates.isEmpty) throw const FormatException('结构化服务没有返回课程数据');
  final content = candidates.first is Map ? (candidates.first as Map)['content'] : null;
  final parts = content is Map ? content['parts'] : null;
  if (parts is! List) throw const FormatException('结构化服务没有返回 JSON');
  final resultText = parts.whereType<Map>().map((e) => e['text']).whereType<String>().join('\n');
  if (resultText.isEmpty) throw const FormatException('结构化服务没有返回 JSON');
  return draftFromStructuredJson(jsonDecode(resultText));
}

ScreenshotDraft draftFromStructuredJson(Object? value) {
  if (value is! Map || value['courses'] is! List) {
    throw const FormatException('课程 JSON 缺少 courses 数组');
  }
  final data = value['courses'] as List;
  final count = int.tryParse('${value['period_count']}') ?? 0;
  final maxPeriod = data.whereType<Map>().map((e) => int.tryParse('${e['last_period']}') ?? 0)
      .fold<int>(0, (a, b) => a > b ? a : b);
  final useTwelvePeriods = count >= 11 || maxPeriod >= 11;
  final periods = useTwelvePeriods ? universityPeriodSlots : defaultPeriodSlots;
  final lessons = <Lesson>[];
  final seen = <String>{};
  for (final item in data.whereType<Map>()) {
    final name = '${item['name'] ?? ''}'.trim();
    final room = '${item['room'] ?? ''}'.trim();
    final teacher = '${item['teacher'] ?? ''}'.trim();
    final day = int.tryParse('${item['weekday']}') ?? 0;
    final first = int.tryParse('${item['first_period']}') ?? 0;
    final last = int.tryParse('${item['last_period']}') ?? 0;
    final rawWeeks = '${item['weeks'] ?? ''}'.trim();
    final weeks = rawWeeks.isEmpty ? '1-20' : rawWeeks
        .replaceAll('周', '').replaceAll('（', '(').replaceAll('）', ')')
        .replaceAll('－', '-').replaceAll('～', '-').replaceAll('，', ',');
    if (name.length < 2 || name.length > 60 ||
        RegExp(r'学号|姓名|个人课程表|行政班|^\d{4}[-－]\d{4}').hasMatch(name) ||
        day < 1 || day > 7 || first < 1 || last < first || last > periods.length ||
        !List.generate(20, (i) => i + 1).any((week) => occursInWeek(weeks, week))) {
      continue;
    }
    final key = '$day|$first|$last|$name|$weeks';
    if (!seen.add(key)) continue;
    lessons.add(Lesson(
      id: 'structured_${DateTime.now().microsecondsSinceEpoch}_${lessons.length}',
      name: name,
      room: room,
      teacher: teacher,
      weekday: day,
      start: periods[first - 1].start,
      end: periods[last - 1].end,
      weeks: weeks,
      color: name.runes.fold<int>(0, (sum, rune) => sum + rune) % 6,
    ));
  }
  if (lessons.isEmpty) throw const FormatException('结构化结果中没有有效课程，请换清晰截图');
  return ScreenshotDraft(lessons, jsonEncode(value),
    suggestedPeriods: useTwelvePeriods ? universityPeriodSlots : null);
}

ScreenshotDraft chooseStructuredDraft(ScreenshotDraft structured, ScreenshotDraft? local) {
  if (local == null || local.lessons.length < 5) return structured;
  final suspiciouslyMany = structured.lessons.length > local.lessons.length * 1.5;
  final lostTwelvePeriodGrid = local.suggestedPeriods != null && structured.suggestedPeriods == null;
  if (!suspiciouslyMany && !lostTwelvePeriodGrid) return structured;
  return ScreenshotDraft(local.lessons, local.rawText,
    suggestedPeriods: local.suggestedPeriods, usedLocalFallback: true);
}
