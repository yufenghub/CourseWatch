import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:coursewatch_phone/schedule_store.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('coursewatch/native');
  test('首次授权后启用提醒并开始顶部通知设置，只执行一次', () async {
    SharedPreferences.setMockInitialValues({});
    final calls = <String>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          calls.add(call.method);
          return call.method == 'requestNotificationPermission' ? true : null;
        });
    final store = ScheduleStore();
    await store.initializePhoneNotifications();
    expect(store.phoneNotificationsEnabled, isTrue);
    expect(calls, contains('confirmPhoneNotification'));
    expect(calls, isNot(contains('openPhoneNotificationSettings')));
    await store.initializePhoneNotifications();
    expect(
      calls.where((m) => m == 'requestNotificationPermission'),
      hasLength(1),
    );
    expect(calls.where((m) => m == 'confirmPhoneNotification'), hasLength(1));
    store.dispose();
  });
  test('拒绝权限及旧版明确关闭时，不强行开启', () async {
    for (final saved in [
      <String, Object>{},
      <String, Object>{'phone_notifications_enabled': false},
    ]) {
      SharedPreferences.setMockInitialValues(saved);
      final calls = <String>[];
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
            calls.add(call.method);
            return false;
          });
      final store = ScheduleStore();
      await store.initializePhoneNotifications();
      expect(store.phoneNotificationsEnabled, isFalse);
      expect(calls, isNot(contains('confirmPhoneNotification')));
      store.dispose();
    }
  });
}
