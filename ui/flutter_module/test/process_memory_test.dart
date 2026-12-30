import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'runtime_fixture.dart';

void main() {
  testWidgets(
    'UI total PSS drives card, curve and details independently of core RSS',
    (tester) async {
      final host = RuntimeFixture();
      host.memory.addAll({'core_pss': 31 << 20, 'core_rss': 128 << 20});
      await host.mount(tester, height: 2000);
      expect(find.text('界面 PSS'), findsOneWidget);
      expect(find.text('46.0 MB'), findsOneWidget);
      await host.open(tester, '内存信息');
      expect(find.text('界面进程 PSS'), findsOneWidget);
      final curve = tester
          .widgetList<CustomPaint>(find.byType(CustomPaint))
          .singleWhere(
            (paint) =>
                paint.painter.runtimeType.toString() == '_MemoryCurvePainter',
          );
      expect((curve.painter as dynamic).samples, everyElement(46 << 20));
      expect(find.text('46.0 MB', findRichText: true), findsWidgets);
      expect(find.text('服务进程 · :core'), findsOneWidget);
      expect(find.text('31.0 MB'), findsOneWidget);
      expect(find.text('128.0 MB'), findsOneWidget);
      expect(find.text('PSS'), findsNWidgets(2));
      expect(find.text('RSS'), findsNWidgets(2));
      host.memory = {'pss': 12 << 20, 'rss': 98 << 20};
      await tester.pump(const Duration(seconds: 2));
      await tester.pump();
      expect(find.text('服务进程 · :core'), findsNothing);
      expect(find.text('12.0 MB', findRichText: true), findsWidgets);
      await host.finish(tester);
    },
  );
}
