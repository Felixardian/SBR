import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';

import 'runtime_fixture.dart';

void main() {
  testWidgets('an inactive mount stays idle until resume, then pauses again', (
    tester,
  ) async {
    final fixture = RuntimeFixture();
    final binding = tester.binding;
    binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    // Inactive engines still render frames. A paused binding cannot
    // mount the test tree. Exercise pause after the first real resume.
    addTearDown(() {
      binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    });
    await fixture.mount(tester, running: true);
    await tester.pump(const Duration(seconds: 6));
    expect(fixture.count('dashboard.metrics'), 0);
    await fixture.lifecycle(tester, AppLifecycleState.resumed);
    await tester.pump(const Duration(seconds: 2));
    final reads = fixture.count('dashboard.metrics');
    expect(reads, greaterThan(0));
    await fixture.lifecycle(tester, AppLifecycleState.paused);
    await tester.pump(const Duration(minutes: 1));
    expect(fixture.count('dashboard.metrics'), reads);
    await fixture.finish(tester);
  });
}
