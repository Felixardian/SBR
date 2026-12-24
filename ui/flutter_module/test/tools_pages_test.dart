import 'dart:convert';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/main.dart';

void main() {
  testWidgets('tools entries open without grey error page', (tester) async {
    tester.view.physicalSize = const Size(390, 844);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final content = jsonEncode({
      'route': {
        'rule_set': [
          {'type': 'remote', 'tag': 'geoip-cn', 'format': 'binary', 'url': 'https://example.com/a.srs', 'update_interval': '1d'}
        ],
        'rules': []
      },
      'dns': {'servers': [], 'rules': []},
      'inbounds': [],
      'outbounds': [
        {'type': 'selector', 'tag': 'proxy', 'outbounds': ['direct']},
        {'type': 'direct', 'tag': 'direct'}
      ]
    });
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(const MethodChannel(sbrMethodChannelName), (call) async {
      switch (call.method) {
        case 'home.snapshot':
          return {
            'schemaVersion': 1, 'sequence': 0, 'runtimeStatus': 'Stopped',
            'groups': {'isLoading': false, 'groups': []},
            'profiles': {
              'selectedProfileId': 7, 'selectionState': 'valid',
              'profiles': [{'id': 7, 'name': 'test', 'remote': false, 'default': true, 'autoUpdate': false, 'interval': 0}]
            }
          };
        case 'profiles.detail':
          return {'schemaVersion': 1, 'document': {'content': content, 'formatted': content, 'revision': 'rev1', 'stats': {}}};
        case 'traffic.snapshot':
          return {'schemaVersion': 1, 'available': false, 'period': 'today', 'totalUp': 0, 'totalDown': 0, 'proxyUp': 0, 'proxyDown': 0, 'directUp': 0, 'directDown': 0, 'buckets': [], 'rankings': {}};
        case 'connections.snapshot':
          return {'isLoading': false, 'connections': []};
        case 'logs.snapshot':
          return {'defaultLevel': 'Info', 'logs': []};
        case 'providers.snapshot':
          return {'schemaVersion': 1, 'providers': {'providers': [], 'groups': []}, 'subscriptions': []};
        case 'about.snapshot':
          return {'schemaVersion': 1, 'appVersion': '2.0.0-rusttest.34'};
        case 'settings.snapshot':
          return {'schemaVersion': 1, 'settings': {}};
        case 'theme.snapshot':
          return {'mode': 'system', 'monet': false, 'pureBlack': false, 'accentIndex': 0, 'blurEnabled': true, 'topBarStyle': 'liquid', 'bottomBarStyle': 'liquid', 'switchStyle': 'normal', 'haptic': 1};
        case 'connections.start':
        case 'connections.stop':
        case 'logs.start':
        case 'logs.stop':
        case 'logs.clear':
          return true;
        default:
          return {'schemaVersion': 1};
      }
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(const MethodChannel(sbrMethodChannelName), null));

    await tester.pumpWidget(const SbrApp());
    await tester.pumpAndSettle();
    await tester.tap(find.text('工具'));
    await tester.pumpAndSettle();
    // rust-core tools page: 工具组 + 通用组 (设置 inside 工具).
    for (final entry in ['Tailscale','WARP','诊断','远程控制','备份与恢复','主题','设置','关于']) {
      expect(find.text(entry), findsOneWidget, reason: entry);
    }
    for (final entry in ['Tailscale','WARP','诊断','远程控制','备份与恢复','主题','设置','关于']) {
      await tester.ensureVisible(find.text(entry)); await tester.pumpAndSettle();
      await tester.tap(find.text(entry));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull, reason: entry);
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull, reason: 'back from $entry');
      expect(find.text('Tailscale'), findsOneWidget, reason: 'tools after $entry');
    }

    // Visual editor hangs off the profile page, as in rust-core.
    await tester.tap(find.text('首页'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('test'));
    await tester.pumpAndSettle();
    expect(find.text('配置列表'), findsOneWidget);
    await tester.ensureVisible(find.text('可视化编辑器'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('可视化编辑器'));
    await tester.pumpAndSettle();
    for (final entry in ['本地代理','策略组','代理集','规则集']) {
      await tester.ensureVisible(find.text(entry, skipOffstage: false).first);
      await tester.pumpAndSettle();
      await tester.tap(find.text(entry).first);
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull, reason: entry);
      if (entry == '规则集') expect(find.text('geoip-cn'), findsOneWidget);
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull, reason: 'back from $entry');
    }
  });
}
