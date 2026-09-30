// Device-only QA entry point. The release app still uses lib/main.dart.
import 'dart:convert';
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:coursewatch_phone/screenshot_import.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(
    const MaterialApp(
      home: Scaffold(body: Center(child: Text('正在验证截图识别'))),
    ),
  );
  WidgetsBinding.instance.addPostFrameCallback((_) async {
    const folder =
        '/sdcard/Android/data/com.fengyu.coursewatch.phone/files/ocr-qa';
    final results = <String, Object>{};
    for (final name in ['njupt', 'reference']) {
      final boxes = <Object>[];
      final layout = <String, Object?>{};
      try {
        final clock = Stopwatch()..start();
        final result = await recognizeScreenshot(
          '$folder/$name.jpg',
          onLayoutDetected: (table, lines) {
            layout['found'] = table != null;
            layout['lines'] = lines
                .map(
                  (l) => {
                    'text': l.text,
                    'left': l.bounds.left,
                    'top': l.bounds.top,
                    'right': l.bounds.right,
                    'bottom': l.bounds.bottom,
                  },
                )
                .toList();
          },
          onBoxRecognized: (box, lines) => boxes.add({
            'weekday': box.weekday,
            'first': box.first + 1,
            'last': box.last + 1,
            'bounds': [
              box.bounds.left,
              box.bounds.top,
              box.bounds.right,
              box.bounds.bottom,
            ],
            'text': lines.map((l) => l.text).toList(),
          }),
        );
        results[name] = {
          'boxed': result.usedBoxRecognition,
          'recognizedBoxes': result.recognizedBoxes,
          'milliseconds': clock.elapsedMilliseconds,
          'lessons': result.lessons.map((l) => l.toJson()).toList(),
          'boxes': boxes,
          'raw': result.rawText,
          'layout': layout,
        };
      } catch (error, stack) {
        results[name] = {'error': '$error', 'stack': '$stack', 'boxes': boxes};
      }
    }
    await File(
      '$folder/result.json',
    ).writeAsString(const JsonEncoder.withIndent('  ').convert(results));
    runApp(
      const MaterialApp(
        home: Scaffold(body: Center(child: Text('截图识别验证完成'))),
      ),
    );
  });
}
