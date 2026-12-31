import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/main.dart';

void main() {
  testWidgets('Preview shell: dock, config entry, card, tools/settings', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(390, 1120);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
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
            case 'theme.snapshot':
              return {'mode': 'system'};
            case 'about.snapshot':
              return {'schemaVersion': 1, 'appVersion': '2.0.0-rusttest.34'};
            case 'traffic.snapshot':
              return {
                'schemaVersion': 1,
                'period': 'today',
                'available': false,
                'stats': null,
              };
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

    // Home (rust-core): profile capsule, edit button, connection card,
    // outbound mode capsules, list card, info tiles; no exit IPs
    // while stopped, dock has only 首页/代理/工具.
    final activeHosts = tester
        .widgetList<prism.LiquidGlassHost>(find.byType(prism.LiquidGlassHost))
        .where((host) => host.enabled);
    expect(activeHosts, hasLength(1));
    final panels = prism.LiquidGlassHost.debugLastCapture!.panes;
    expect(panels, hasLength(3));
    expect(panels.last.atlas, same(panels.first.atlas));
    expect(panels.first.slot.overlaps(panels.last.slot), isFalse);
    expect(
      panels.last.pane.size,
      tester.getSize(find.byType(prism.FloatingNavigationBar)),
    );
    expect(find.text('首页'), findsWidgets);
    expect(find.text('尚未选择配置'), findsOneWidget);
    expect(find.text('状态'), findsNothing);
    expect(find.text('未连接'), findsOneWidget);
    expect(find.text('规则'), findsWidgets);
    for (final label in ['DNS', '流量统计', '日志', '网络']) {
      expect(find.text(label), findsOneWidget, reason: label);
    }
    expect(find.text('设置'), findsNothing);
    expect(find.byType(prism.Switch), findsNothing);
    expect(find.text('本地节点'), findsNothing);
    await tester.tap(find.text('未连接'));
    await tester.pumpAndSettle();
    expect(calls.any((call) => call.method == 'service.start'), isTrue);

    // Dock is 首页/代理/工具; config list opens from home capsule.
    expect(find.text('代理'), findsWidgets);
    expect(find.text('工具'), findsOneWidget);
    // Interrupt the entrance. Even during motion there must be one page,
    // with the dock stationary and no outgoing glass capsule left behind.
    final dock = find.byType(prism.FloatingNavigationBar);
    final dockRect = tester.getRect(dock);
    await tester.tap(find.text('尚未选择配置'));
    await tester.pump();
    final title = find.text('配置列表');
    final startY = tester.getTopLeft(title).dy;
    expect(find.text('尚未选择配置', skipOffstage: false), findsNothing);
    await tester.pump(const Duration(milliseconds: 60));
    expect(tester.getTopLeft(title).dy, equals(startY));
    expect(tester.getRect(dock), dockRect);
    await tester.binding.handlePopRoute();
    await tester.pump();
    expect(find.text('配置列表', skipOffstage: false), findsNothing);
    expect(find.text('尚未选择配置'), findsOneWidget);
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);

    // With animations disabled, land at the final position immediately.
    final dispatcher = tester.platformDispatcher;
    addTearDown(dispatcher.clearAccessibilityFeaturesTestValue);
    dispatcher.accessibilityFeaturesTestValue =
        const FakeAccessibilityFeatures(disableAnimations: true);
    await tester.pumpAndSettle();
    await tester.tap(find.text('尚未选择配置'));
    await tester.pump();
    final reducedY = tester.getTopLeft(title).dy;
    await tester.pumpAndSettle();
    expect(tester.getTopLeft(title).dy, reducedY);
    dispatcher.clearAccessibilityFeaturesTestValue();
    await tester.pumpAndSettle();
    expect(find.text('配置列表'), findsOneWidget);
    expect(find.text('暂无配置'), findsOneWidget);
    expect(find.text('从 URL 下载'), findsOneWidget);
    expect(find.text('可视化编辑器'), findsOneWidget);
    expect(find.text('复制当前配置'), findsOneWidget);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(find.text('尚未选择配置'), findsOneWidget);

    await tester.tap(find.text('代理').last);
    await tester.pumpAndSettle();
    expect(find.text('提供商'), findsOneWidget);
    expect(find.text('暂无策略组，在可视化编辑器添加'), findsOneWidget);
    await tester.tap(find.text('提供商'));
    await tester.pumpAndSettle();
    expect(find.text('＋ 添加代理集'), findsOneWidget);

    await tester.tap(find.text('工具'));
    await tester.pumpAndSettle();
    for (final entry in [
      'Tailscale',
      'WARP',
      '诊断',
      '远程控制',
      '备份与恢复',
      '主题',
      '设置',
      '关于',
    ]) {
      expect(find.text(entry), findsOneWidget, reason: entry);
    }

    await tester.tap(find.text('设置'));
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(find.text('Tailscale'), findsOneWidget);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel(sbrMethodChannelName),
          null,
        );
  });
}
