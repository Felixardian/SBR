import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/main.dart';

void main() {
  testWidgets('Preview shell: dock, config entry, switch, tools/settings', (
    tester,
  ) async {
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(const MethodChannel(sbrMethodChannelName), (
          call,
        ) async {
          calls.add(call);
          switch (call.method) {
            case 'home.snapshot':
              return {
                'schemaVersion': 1,
                'sequence': 0,
                'runtimeStatus': 'Stopped',
                'groups': {'isLoading': false, 'groups': []},
                'profiles': {
                  'selectedProfileId': -1,
                  'selectionState': 'none',
                  'profiles': [],
                },
              };
            case 'service.start':
            case 'service.stop':
              return true;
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
        });

    await tester.pumpWidget(const SbrApp());
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 1));

    // Home: config name top-left, Rule capsule, start switch,
    // four full-screen entries, no exit IPs while stopped.
    expect(find.text('首页'), findsWidgets);
    expect(find.text('尚未选择配置'), findsOneWidget);
    expect(find.text('Rule'), findsOneWidget);
    expect(find.text('未运行'), findsOneWidget);
    for (final label in ['规则', 'DNS', '连接', '日志']) {
      expect(find.text(label), findsOneWidget, reason: label);
    }
    await tester.tap(find.bySemanticsLabel('启动代理服务'));
    await tester.pumpAndSettle();
    expect(calls.any((call) => call.method == 'service.start'), isTrue);

    // Dock is 首页/代理/工具/设置; config list opens from home name.
    expect(find.text('代理'), findsOneWidget);
    expect(find.text('工具'), findsOneWidget);
    expect(find.text('设置'), findsOneWidget);
    await tester.tap(find.text('尚未选择配置'));
    await tester.pumpAndSettle();
    expect(find.text('配置管理'), findsOneWidget);
    expect(find.text('暂无配置'), findsOneWidget);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(find.text('尚未选择配置'), findsOneWidget);

    await tester.tap(find.text('代理'));
    await tester.pumpAndSettle();
    expect(find.text('全部测速'), findsOneWidget);
    expect(find.text('暂无代理组'), findsOneWidget);

    await tester.tap(find.text('工具'));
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
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();

    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    expect(find.text('系统设置'), findsOneWidget);
    expect(find.text('主题与外观'), findsOneWidget);
    expect(find.text('配置管理'), findsOneWidget);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel(sbrMethodChannelName),
          null,
        );
  });
}
