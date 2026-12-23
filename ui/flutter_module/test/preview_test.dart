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
      (call) async {
        switch (call.method) {
          case 'connections.start':
          case 'connections.stop':
          case 'logs.start':
          case 'logs.stop':
            return true;
          case 'connections.snapshot':
            return {'isLoading': false, 'connections': []};
          case 'logs.snapshot':
            return {'defaultLevel': 'Info', 'logs': []};
          default:
            return null;
        }
      },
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

    await tester.tap(find.text('连接管理'));
    await tester.pumpAndSettle();
    expect(find.text('活动连接（0 / 0）'), findsOneWidget);
    expect(find.text('暂无匹配连接'), findsOneWidget);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(find.text('连接管理'), findsOneWidget);
    expect(find.text('运行日志'), findsOneWidget);

    await tester.tap(find.text('运行日志'));
    await tester.pumpAndSettle();
    expect(find.text('日志（0） · 配置级别 Info'), findsOneWidget);
    expect(find.text('暂无匹配日志'), findsOneWidget);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
      const MethodChannel(sbrMethodChannelName),
      null,
    );
  });
}
