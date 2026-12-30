// ignore: deprecated_member_use
import 'package:flutter/material.dart' show Icons;
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'runtime_fixture.dart';

List<int> curve(WidgetTester tester) {
  final paint = tester
      .widgetList<CustomPaint>(find.byType(CustomPaint))
      .singleWhere(
        (p) => p.painter.runtimeType.toString() == '_MemoryCurvePainter',
      );
  return (paint.painter as dynamic).samples as List<int>;
}

void main() {
  testWidgets('subtract Graphics once in home, detail, history and cleanup', (
    t,
  ) async {
    final h = RuntimeFixture();
    h.memory.addAll({
      'pss': 594 << 20,
      'graphics': 400 << 20,
      'rss': 302 << 20 | 1 << 19,
      'swap': 13 << 20,
      'pssNative': 51 << 20,
      'pssDalvik': 17 << 20,
      'pssOther': 526 << 20,
      'core_pss': 31 << 20,
      'core_rss': 128 << 20,
    });
    await h.mount(t, height: 2600);
    expect(find.text('194.0 MB'), findsOneWidget);
    expect(find.text('PSS − 图形'), findsOneWidget);
    expect(find.text('RSS 302.5 MB'), findsOneWidget);
    await h.open(t, '内存信息');
    expect(find.text('界面 PSS（已扣 Graphics）'), findsOneWidget);
    expect(curve(t), isNotEmpty);
    expect(curve(t), everyElement(194 << 20));
    expect(find.text('194.0 MB', findRichText: true), findsNWidgets(2));
    for (final row in {
      'TOTAL PSS': '594.0 MB',
      'Graphics': '400.0 MB',
      'Swap': '13.0 MB',
      'PSS · Native': '51.0 MB',
      'PSS · Dalvik': '17.0 MB',
      'PSS · Other': '526.0 MB',
    }.entries) {
      final line = find
          .ancestor(of: find.text(row.key), matching: find.byType(Row))
          .first;
      expect(
        find.descendant(of: line, matching: find.text(row.value)),
        findsOneWidget,
      );
    }
    expect(find.text('服务进程 · :core'), findsOneWidget);
    for (final text in ['31.0 MB', '128.0 MB', '302.5 MB']) {
      expect(find.text(text), findsOneWidget);
    }
    await t.tap(find.byIcon(Icons.cleaning_services_rounded));
    await t.pump();
    h.memory = {'pss': 200 << 20, 'graphics': 25 << 20, 'rss': 98 << 20};
    await t.pump(const Duration(milliseconds: 700));
    await t.pump();
    expect(find.textContaining('PSS − 图形 194.0 MB → 175.0 MB'), findsOneWidget);
    expect(curve(t).last, 175 << 20);
    expect(find.text('服务进程 · :core'), findsNothing);
    await h.back(t);
    expect(find.text('175.0 MB'), findsOneWidget);
    await h.finish(t);
  });

  testWidgets('missing or inconsistent counters never become raw history', (
    t,
  ) async {
    final h = RuntimeFixture()..memory = {'pss': 12 << 20};
    await h.mount(t, height: 2300);
    expect(find.text('12.0 MB'), findsNothing);
    await h.open(t, '内存信息');
    expect(find.text('12.0 MB'), findsOneWidget);
    expect(curve(t), isEmpty);
    for (final g in [-1, 13 << 20, 12 << 20, 0]) {
      h.memory['graphics'] = g;
      await t.pump(const Duration(seconds: 2));
      await t.pump();
      if (g < 0 || g > (12 << 20)) expect(curve(t), isEmpty);
    }
    expect(curve(t), [0, 12 << 20]);
    h.memory = {'pss': 1500 << 20, 'graphics': 100 << 20};
    await t.pump(const Duration(seconds: 2));
    await t.pump();
    expect(find.text('1400.0 MB', findRichText: true), findsNWidgets(2));
    await h.back(t);
    expect(find.text('1400.0 MB'), findsOneWidget);
    await h.finish(t);
  });
}
