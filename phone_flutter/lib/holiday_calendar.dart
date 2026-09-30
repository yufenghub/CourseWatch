import 'dart:convert';
import 'dart:io';

// Kept locally so the current academic year also works without a connection.
// Dates follow the 2026 State Council holiday notice, including adjacent days off.
const builtIn2026OffDays = <String>{
  '2026-01-01', '2026-01-02', '2026-01-03',
  '2026-02-15', '2026-02-16', '2026-02-17', '2026-02-18',
  '2026-02-19', '2026-02-20', '2026-02-21', '2026-02-22', '2026-02-23',
  '2026-04-04', '2026-04-05', '2026-04-06',
  '2026-05-01', '2026-05-02', '2026-05-03', '2026-05-04', '2026-05-05',
  '2026-06-19', '2026-06-20', '2026-06-21',
  '2026-09-25', '2026-09-26', '2026-09-27',
  '2026-10-01', '2026-10-02', '2026-10-03', '2026-10-04',
  '2026-10-05', '2026-10-06', '2026-10-07',
};

Future<Set<String>> fetchHolidayOffDays(int year) async {
  final urls = [
    'https://cdn.jsdelivr.net/gh/NateScarlet/holiday-cn@master/$year.json',
    'https://raw.githubusercontent.com/NateScarlet/holiday-cn/master/$year.json',
  ];
  for (final url in urls) {
    final client = HttpClient()..connectionTimeout = const Duration(seconds: 5);
    try {
      final request = await client.getUrl(Uri.parse(url)).timeout(const Duration(seconds: 6));
      final response = await request.close().timeout(const Duration(seconds: 6));
      if (response.statusCode != 200) continue;
      final data = jsonDecode(await utf8.decoder.bind(response).join()) as Map;
      if (data['year'] != year || data['days'] is! List) continue;
      final off = <String>{};
      for (final day in data['days'] as List) {
        if (day is! Map || day['isOffDay'] != true) continue;
        final date = '${day['date']}';
        if (date.startsWith('$year-') && DateTime.tryParse(date) != null) off.add(date);
      }
      if (off.isNotEmpty) return off;
    } catch (_) {
      // Keep the bundled/cached calendar when the network is unavailable.
    } finally {
      client.close(force: true);
    }
  }
  return {};
}
