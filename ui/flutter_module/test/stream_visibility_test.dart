import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'runtime_fixture.dart';

void main() {
  for (final (name, label) in [('logs', '日志'), ('connections', '网络')]) {
    testWidgets(
      '$name stops on hide, resumes once and stays stopped after system back',
      (tester) async {
        final host = RuntimeFixture();
        await host.mount(tester);
        await host.open(tester, label);
        expect(host.count('$name.start'), 1);
        await host.lifecycle(tester, AppLifecycleState.inactive);
        await host.lifecycle(tester, AppLifecycleState.paused);
        expect(host.count('$name.stop'), 1);
        await host.lifecycle(tester, AppLifecycleState.resumed);
        expect(host.count('$name.start'), 2);
        await host.back(tester);
        expect(host.count('$name.stop'), 2);
        await host.lifecycle(tester, AppLifecycleState.paused);
        await host.lifecycle(tester, AppLifecycleState.resumed);
        expect(host.count('$name.start'), 2);
        await host.open(tester, label);
        await host.finish(tester);
        expect(host.count('$name.stop'), 3);
      },
    );
  }

  testWidgets('pausing a log view stops delivery and ignores late payloads', (
    tester,
  ) async {
    final host = RuntimeFixture();
    await host.mount(tester);
    await host.open(tester, '日志');
    await tester.tap(find.text('暂停').first);
    await tester.pump();
    expect(host.count('logs.stop'), 1);
    host.events.success({
      'schemaVersion': 1,
      'sequence': ++host.sequence,
      'event': 'logs.snapshot',
      'payload': {
        'defaultLevel': 'Info',
        'logs': [
          {
            'id': 1,
            'level': 'Info',
            'message': 'late-message',
            'receivedAt': 1000,
          },
        ],
      },
    });
    await tester.pump();
    expect(find.textContaining('late-message'), findsNothing);
    await tester.tap(find.text('继续').first);
    await tester.pump();
    expect(host.count('logs.start'), 2);
    await host.finish(tester);
  });
}
