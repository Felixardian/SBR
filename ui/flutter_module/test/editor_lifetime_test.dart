import 'dart:async';
import 'package:flutter_test/flutter_test.dart';
import 'runtime_fixture.dart';

Future<void> editRules(WidgetTester tester) async {
  await tester.tap(find.byTooltip('编辑规则'));
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 400));
}

void main() {
  testWidgets('home reads only a summary, editor is created on demand', (
    tester,
  ) async {
    final host = RuntimeFixture()..useTestProfile = true;
    await host.mount(tester);
    expect(host.count('profiles.detail'), 0);
    expect(host.count('profiles.overview'), 1);
    expect(find.textContaining('7 条 ·'), findsNothing);
    await tester.tap(find.text('规则').last);
    await tester.pumpAndSettle();
    expect(find.text('连接后可查看'), findsOneWidget);
    expect(host.count('dashboard.rules'), 0);
    expect(host.count('profiles.detail'), 0);
    await editRules(tester);
    expect(host.count('profiles.detail'), 1);
    expect(host.count('rules.metadata'), 1);
    await host.back(tester);
    expect(find.text('运行规则'), findsOneWidget);
    await host.finish(tester);
  });

  testWidgets(
    'closing and reopening the same editor rejects the first read before metadata',
    (tester) async {
      final lateRead = Completer<void>();
      final host = RuntimeFixture()..useTestProfile = true;
      await host.mount(tester);
      await tester.tap(find.text('规则').last);
      await tester.pumpAndSettle();
      host.documentWait = lateRead.future;
      await editRules(tester);
      expect(host.count('profiles.detail'), 1);
      await host.back(tester);
      host.documentWait = null;
      await editRules(tester);
      expect(host.count('profiles.detail'), 2);
      expect(host.count('rules.metadata'), 1);
      lateRead.complete();
      await tester.pump();
      await tester.pump();
      expect(host.count('rules.metadata'), 1);
      await host.back(tester);
      await host.finish(tester);
    },
  );
}
