import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'runtime_fixture.dart';

void main() {
  testWidgets('system back stops all 30 potential memory samples in a minute', (
    tester,
  ) async {
    final host = RuntimeFixture();
    await host.mount(tester);
    await host.open(tester, '内存信息');
    final before = host.count('app.memory');
    await tester.pump(const Duration(seconds: 2));
    expect(host.count('app.memory'), before + 1);
    await host.back(tester);
    final atExit = host.count('app.memory');
    for (var i = 0; i < 30; i++) {
      await tester.pump(const Duration(seconds: 2));
    }
    expect(host.count('app.memory') - atExit, 0);
    await host.finish(tester);
  });

  testWidgets('pause suspends memory monitoring and resume starts one timer', (
    tester,
  ) async {
    final host = RuntimeFixture();
    await host.mount(tester);
    await host.open(tester, '内存信息');
    await host.lifecycle(tester, AppLifecycleState.paused);
    final before = host.count('app.memory');
    await tester.pump(const Duration(seconds: 6));
    expect(host.count('app.memory'), before);
    await host.lifecycle(tester, AppLifecycleState.resumed);
    await tester.pump(const Duration(seconds: 2));
    expect(host.count('app.memory'), before + 1);
    await host.finish(tester);
  });
}
