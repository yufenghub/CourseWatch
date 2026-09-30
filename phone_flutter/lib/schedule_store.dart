import 'dart:convert';
import 'dart:async';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'schedule.dart';
import 'holiday_calendar.dart';

class ScheduleStore extends ChangeNotifier {
  static const _channel = MethodChannel('coursewatch/native');
  static const _key = 'schedule_v1';
  static const _semestersKey = 'semesters_v2';
  static const _phoneNotificationsKey = 'phone_notifications_enabled';
  static const _notificationSetupKey = 'notification_setup_v1';
  static const _holidayCacheKey = 'holiday_off_dates';

  Schedule value = Schedule.empty();
  List<SemesterEntry> semesters = [];
  String activeSemesterId = '';
  bool loaded = false;
  bool phoneNotificationsEnabled = false;
  Set<String> holidayOffDates = {...builtIn2026OffDays};

  Future<void> load() async {
    final prefs = await SharedPreferences.getInstance();
    phoneNotificationsEnabled = prefs.getBool(_phoneNotificationsKey) ?? false;
    holidayOffDates.addAll(prefs.getStringList(_holidayCacheKey) ?? []);
    final savedSemesters = prefs.getString(_semestersKey);
    if (savedSemesters != null) {
      try {
        final data = Map<String, dynamic>.from(
          jsonDecode(savedSemesters) as Map,
        );
        semesters = (data['items'] as List)
            .map(
              (e) =>
                  SemesterEntry.fromJson(Map<String, dynamic>.from(e as Map)),
            )
            .toList();
        activeSemesterId = '${data['active'] ?? ''}';
        if (semesters.isNotEmpty) {
          final active = semesters.where((e) => e.id == activeSemesterId);
          final chosen = active.isEmpty ? semesters.first : active.first;
          activeSemesterId = chosen.id;
          value = chosen.schedule;
        }
      } catch (_) {
        semesters = [];
      }
    }
    final saved = prefs.getString(_key);
    if (semesters.isEmpty && saved != null) {
      try {
        value = Schedule.fromJson(
          Map<String, dynamic>.from(jsonDecode(saved) as Map),
        );
      } catch (_) {
        value = Schedule.empty();
      }
    }
    if (semesters.isEmpty) {
      final id = DateTime.now().microsecondsSinceEpoch.toString();
      semesters = [
        SemesterEntry(id, defaultSemesterName(value.semesterStart), value),
      ];
      activeSemesterId = id;
      await _persist();
    }
    _applyHolidayDates();
    loaded = true;
    notifyListeners();
    await _refreshWidget();
    unawaited(syncHolidays());
  }

  void _applyHolidayDates() {
    semesters = semesters
        .map(
          (entry) => SemesterEntry(
            entry.id,
            entry.name,
            entry.schedule.copyWith(holidayOffDates: holidayOffDates),
          ),
        )
        .toList();
    final active = semesters.where((entry) => entry.id == activeSemesterId);
    if (active.isNotEmpty) value = active.first.schedule;
  }

  Future<bool> syncHolidays() async {
    final years = {
      DateTime.now().year,
      value.semesterStart.year,
      value.semesterStart.year + 1,
    };
    var changed = false;
    for (final year in years) {
      final fetched = await fetchHolidayOffDays(year);
      if (fetched.isEmpty) continue;
      final previous = holidayOffDates
          .where((day) => day.startsWith('$year-'))
          .toSet();
      if (previous.length == fetched.length && previous.containsAll(fetched)) {
        continue;
      }
      holidayOffDates.removeWhere((day) => day.startsWith('$year-'));
      holidayOffDates.addAll(fetched);
      changed = true;
    }
    if (changed) {
      _applyHolidayDates();
      final prefs = await SharedPreferences.getInstance();
      await prefs.setStringList(
        _holidayCacheKey,
        holidayOffDates.toList()..sort(),
      );
      await _persist();
      notifyListeners();
      await _refreshWidget();
    }
    return changed;
  }

  Future<void> replace(Schedule schedule) async {
    value = schedule.copyWith(
      holidayOffDates: {...holidayOffDates, ...schedule.holidayOffDates},
    );
    semesters = semesters
        .map(
          (e) =>
              e.id == activeSemesterId ? SemesterEntry(e.id, e.name, value) : e,
        )
        .toList();
    notifyListeners();
    await _persist();
    await _refreshWidget();
  }

  Future<void> _persist() async {
    final prefs = await SharedPreferences.getInstance();
    await prefs.setString(
      _semestersKey,
      jsonEncode({
        'active': activeSemesterId,
        'items': semesters.map((e) => e.toJson()).toList(),
      }),
    );
  }

  Future<void> addSemester(String name, DateTime start) async {
    final schedule = Schedule(
      semesterStart: Schedule.monday(start),
      lessons: const [],
    );
    final entry = SemesterEntry(
      DateTime.now().microsecondsSinceEpoch.toString(),
      name.trim(),
      schedule,
    );
    semesters = [...semesters, entry];
    activeSemesterId = entry.id;
    value = schedule;
    notifyListeners();
    await _persist();
    await _refreshWidget();
  }

  Future<void> selectSemester(String id) async {
    final matches = semesters.where((e) => e.id == id);
    if (matches.isEmpty) return;
    activeSemesterId = id;
    value = matches.first.schedule;
    notifyListeners();
    await _persist();
    await _refreshWidget();
  }

  Future<void> renameSemester(String id, String name) async {
    semesters = semesters
        .map(
          (e) => e.id == id ? SemesterEntry(e.id, name.trim(), e.schedule) : e,
        )
        .toList();
    notifyListeners();
    await _persist();
    await _refreshWidget();
  }

  Future<void> deleteSemester(String id) async {
    if (semesters.length < 2) return;
    semesters = semesters.where((e) => e.id != id).toList();
    if (activeSemesterId == id) {
      activeSemesterId = semesters.first.id;
      value = semesters.first.schedule;
    }
    notifyListeners();
    await _persist();
    await _refreshWidget();
  }

  String get activeSemesterName =>
      semesters
          .where((e) => e.id == activeSemesterId)
          .map((e) => e.name)
          .firstOrNull ??
      '';

  Future<bool> setPhoneNotifications(bool enabled) async {
    if (enabled) {
      final granted =
          await _channel.invokeMethod<bool>('requestNotificationPermission') ??
          false;
      if (!granted) return false;
    }
    phoneNotificationsEnabled = enabled;
    notifyListeners();
    final prefs = await SharedPreferences.getInstance();
    await prefs.setBool(_phoneNotificationsKey, enabled);
    await _refreshWidget();
    return true;
  }

  Future<void> initializePhoneNotifications() async {
    final prefs = await SharedPreferences.getInstance();
    if (prefs.getBool(_notificationSetupKey) == true) return;
    await prefs.setBool(_notificationSetupKey, true);
    // Preserve an explicit opt-out from an older installation.
    if (prefs.getBool(_phoneNotificationsKey) == false) return;
    if (await setPhoneNotifications(true)) {
      await _channel.invokeMethod('confirmPhoneNotification');
    }
  }

  Future<Map<String, dynamic>> phoneNotificationStatus() async =>
      Map<String, dynamic>.from(
        await _channel.invokeMethod('phoneNotificationStatus') as Map,
      );

  Future<bool> testPhoneNotification() async {
    final granted =
        await _channel.invokeMethod<bool>('requestNotificationPermission') ??
        false;
    return granted &&
        (await _channel.invokeMethod<bool>('testPhoneNotification') ?? false);
  }

  Future<void> openPhoneNotificationSettings() async =>
      _channel.invokeMethod('openPhoneNotificationSettings');

  Future<void> upsert(Lesson lesson) async {
    final next = [...value.lessons];
    final index = next.indexWhere((e) => e.id == lesson.id);
    if (index < 0) {
      next.add(lesson);
    } else {
      next[index] = lesson;
    }
    await replace(value.copyWith(lessons: next));
  }

  Future<void> remove(String id) async => replace(
    value.copyWith(lessons: value.lessons.where((e) => e.id != id).toList()),
  );

  Future<void> _refreshWidget() async {
    final now = DateTime.now();
    final next = value.nextLesson(now);
    try {
      await _channel.invokeMethod<void>('updateWidget', {
        'title': next?.name ?? '暂无课程',
        'semester': activeSemesterName,
        'semesterStart': isoDate(value.semesterStart),
        'events': jsonEncode(widgetEventsForSchedule(value, now)),
        'reminderMinutes': value.reminderMinutes,
        'notificationsEnabled': phoneNotificationsEnabled,
      });
    } catch (_) {
      // The schedule remains usable even if a launcher does not support widgets.
    }
  }
}

List<Map<String, Object>> widgetEventsForSchedule(
  Schedule schedule,
  DateTime from,
) {
  final events = <Map<String, Object>>[];
  final today = DateTime(from.year, from.month, from.day);
  for (var offset = 0; offset < 160; offset++) {
    final date = today.add(Duration(days: offset));
    for (final lesson in schedule.onDay(date)) {
      final startParts = lesson.start.split(':').map(int.parse).toList();
      final endParts = lesson.end.split(':').map(int.parse).toList();
      final start = DateTime(
        date.year,
        date.month,
        date.day,
        startParts[0],
        startParts[1],
      );
      final end = DateTime(
        date.year,
        date.month,
        date.day,
        endParts[0],
        endParts[1],
      );
      if (!end.isAfter(from)) continue;
      events.add({
        'id': lesson.id,
        'title': lesson.name,
        'room': lesson.room,
        'teacher': lesson.teacher,
        'color': lesson.color,
        'startsAt': start.millisecondsSinceEpoch,
        'endsAt': end.millisecondsSinceEpoch,
      });
    }
  }
  return events;
}

String defaultSemesterName(DateTime date) =>
    '${date.year} ${date.month < 7 ? '春季' : '秋季'}';

class SemesterEntry {
  const SemesterEntry(this.id, this.name, this.schedule);
  final String id;
  final String name;
  final Schedule schedule;

  Map<String, dynamic> toJson() => {
    'id': id,
    'name': name,
    'schedule': schedule.toJson(),
  };

  factory SemesterEntry.fromJson(Map<String, dynamic> data) => SemesterEntry(
    '${data['id']}',
    '${data['name']}',
    Schedule.fromJson(Map<String, dynamic>.from(data['schedule'] as Map)),
  );
}
