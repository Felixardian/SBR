import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/system_settings_page.dart';
import 'runtime_fixture.dart';

void main() {
  testWidgets(
    'battery status follows return from settings after a long delay',
    (tester) async {
      final host = RuntimeFixture();
      await host.mount(tester, height: 2050);
      await host.open(tester, '工具');
      await host.open(tester, '设置');
      expect(find.text('未豁免'), findsOneWidget);
      final observer = tester.state(find.byType(SystemSettingsPage));
      await host.open(tester, '忽略电池优化');
      expect(host.count('app.batteryRequest'), 1);
      await tester.pump(const Duration(seconds: 10));
      host.batteryIgnored = true;
      if (observer is WidgetsBindingObserver) {
        (observer as WidgetsBindingObserver).didChangeAppLifecycleState(
          AppLifecycleState.resumed,
        );
      }
      await tester.pump();
      await tester.pump();
      expect(find.text('已豁免'), findsOneWidget);
      await host.finish(tester);
    },
  );
}
