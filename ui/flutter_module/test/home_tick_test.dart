import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'runtime_fixture.dart';

void main() {
  testWidgets(
    'three ticks update traffic and uptime without rebuilding static content',
    (tester) async {
      final host = RuntimeFixture();
      await host.mount(tester, running: true);
      final status = tester.widget<Text>(find.text('已连接').first);
      final uptime = find.byWidgetPredicate(
        (w) => w is Text && RegExp(r'^\d\d:\d\d$').hasMatch(w.data ?? ''),
      );
      final label = tester.widget<Text>(uptime);
      for (var i = 0; i < 3; i++) {
        await tester.pump(const Duration(seconds: 1));
        await tester.pump();
      }
      expect(
        identical(status, tester.widget<Text>(find.text('已连接').first)),
        isTrue,
      );
      expect(identical(label, tester.widget<Text>(uptime)), isFalse);
      expect(host.count('traffic.todayBytes'), 3);
      expect(host.count('traffic.snapshot'), 1);
      expect(find.textContaining('今天 12'), findsOneWidget);
      await host.open(tester, '网络');
      final before = host.count('traffic.todayBytes');
      await tester.pump(const Duration(seconds: 5));
      expect(host.count('traffic.todayBytes'), before);
      await host.finish(tester);
    },
  );
}
