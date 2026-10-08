import 'package:flutter_test/flutter_test.dart';
import 'package:coursewatch_phone/schedule.dart';

void main() {
  test('existing selected week list displays as 3-18', () {
    final weeks = List.generate(16, (i) => i + 3).join(',');
    expect(formatWeeks(weeks), '3-18');
  });

  test(
    'sorting, duplicates and overlapping ranges do not alter attendance',
    () {
      for (final source in [
        '18,3-8,7-17,3',
        '3,4,5,7,8,11',
        '3-6，8、9-12,15',
        '3',
        '25,26,27',
        '3-1000000000',
      ]) {
        final formatted = formatWeeks(source);
        for (var week = 1; week <= 30; week++) {
          expect(
            occursInWeek(formatted, week),
            occursInWeek(source, week),
            reason: '$source / week $week',
          );
        }
      }
      expect(formatWeeks('3,4,5,7,8,11'), '3-5,7-8,11');
    },
  );

  test('odd/even and mixed rules keep their original meaning', () {
    for (final source in ['4-18(双)', '3-17(单)', '3-10,12-18(双)']) {
      expect(formatWeeks(source), source);
    }
  });

  test('empty and invalid input are retained', () {
    for (final source in ['', '待确认', '0-18', '18-3', '3,']) {
      expect(formatWeeks(source), source);
    }
  });
}
