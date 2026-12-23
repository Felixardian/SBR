import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/main.dart';

void main() {
  testWidgets('Prism shell exposes native-backed tabs without inventing runtime state',
      (tester) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
      const MethodChannel(sbrMethodChannelName),
      (call) async => null,
    );

    await tester.pumpWidget(const SbrPreviewApp());
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 1));

    expect(find.text('首页'), findsWidgets);
    expect(find.text('状态不可用'), findsOneWidget);
    expect(find.text('运行中'), findsNothing);
    expect(find.text('配置'), findsOneWidget);
    expect(find.text('代理'), findsOneWidget);
    expect(find.text('更多'), findsOneWidget);

    await tester.tap(find.text('配置'));
    await tester.pumpAndSettle();
    expect(find.text('配置管理'), findsOneWidget);
    expect(find.text('配置数据不可用'), findsOneWidget);

    await tester.tap(find.text('代理'));
    await tester.pumpAndSettle();
    expect(find.text('代理策略'), findsOneWidget);
    expect(find.text('暂无代理组'), findsOneWidget);

    await tester.tap(find.text('更多'));
    await tester.pumpAndSettle();
    expect(find.text('连接管理'), findsOneWidget);
    expect(find.text('运行日志'), findsOneWidget);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
      const MethodChannel(sbrMethodChannelName),
      null,
    );
  });
}
