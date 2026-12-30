import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/main.dart';
import 'runtime_fixture.dart';

void main() {
  testWidgets(
    'pressure discards inactive samples, never clears logs or restarts streams',
    (tester) async {
      final host = RuntimeFixture();
      await host.mount(tester);
      await host.open(tester, '内存信息');
      await tester.pump(const Duration(seconds: 4));
      await tester.pump();
      await host.back(tester);
      final observer =
          tester.state(find.byType(SbrHomePage)) as WidgetsBindingObserver;
      observer.didHaveMemoryPressure();
      final count = host.count('app.memory');
      await tester.pump(const Duration(seconds: 5));
      expect(host.count('app.memory'), count);
      expect(host.count('app.memoryClear'), 0);
      expect(host.count('logs.clear'), 0);
      expect(host.count('connections.start'), 0);
      await host.open(tester, '内存信息');
      final curve = tester
          .widgetList<CustomPaint>(find.byType(CustomPaint))
          .singleWhere(
            (paint) =>
                paint.painter.runtimeType.toString() == '_MemoryCurvePainter',
          );
      expect((curve.painter as dynamic).samples, [host.memory['pss']]);
      await host.finish(tester);
    },
  );
}
