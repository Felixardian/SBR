// ignore: deprecated_member_use
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/legacy_tools_page.dart';

const _profileResponse = <String, Object?>{
  'schemaVersion': 1,
  'document': {
    'content': '{}',
    'formatted': '{}',
    'revision': 'revision-test',
    'stats': <String, Object?>{},
  },
};

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel(sbrMethodChannelName);

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<void> pumpRoute(
    WidgetTester tester, {
    required String route,
    required Map<String, Object?> responses,
    int profileId = 1,
  }) async {
    final allResponses = <String, Object?>{
      'remote.stop': null,
      'tailscale.stop': null,
      'stun.cancel': {'schemaVersion': 1},
      ...responses,
    };
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (!allResponses.containsKey(call.method)) {
        throw MissingPluginException('Unexpected host method: ${call.method}');
      }
      return allResponses[call.method];
    });

    await tester.pumpWidget(MaterialApp(
      home: LegacyToolPage(
        route: route,
        bridge: SbrBridgeClient(methods: channel),
        onBack: () {},
        profileId: profileId,
        profileName: '测试配置',
      ),
    ));
    await tester.pumpAndSettle();
  }

  testWidgets('backup route renders export and restore actions', (tester) async {
    await pumpRoute(tester, route: 'backup', responses: {
      'profiles.detail': _profileResponse,
    });

    expect(find.text('备份与恢复'), findsOneWidget);
    expect(find.text('测试配置'), findsOneWidget);
    expect(find.text('导出当前配置 JSON'), findsOneWidget);
    expect(find.text('从文件恢复为新配置'), findsOneWidget);
  });

  testWidgets('remote route loads server list and editor', (tester) async {
    await pumpRoute(tester, route: 'remote', responses: {
      'remote.snapshot': {
        'schemaVersion': 1,
        'servers': <Object?>[],
        'activeId': 0,
        'connected': false,
      },
      'remote.start': null,
    });

    expect(find.text('远程控制'), findsOneWidget);
    expect(find.text('暂无远程服务器'), findsOneWidget);
    expect(find.text('添加服务器'), findsOneWidget);
    expect(find.text('保存服务器'), findsOneWidget);
  });

  testWidgets('diagnostics route renders STUN and network tools', (tester) async {
    await pumpRoute(tester, route: 'diagnostics', responses: {
      'stun.snapshot': {
        'schemaVersion': 1,
        'server': 'stun.example.test:3478',
        'selectedOutbound': 'direct',
        'externalAddr': '203.0.113.10:42000',
        'latencyMs': 18,
        'natMappingText': 'Endpoint-independent',
        'natFilteringText': 'Address-dependent',
        'isRunning': false,
      },
    });

    expect(find.text('诊断'), findsOneWidget);
    expect(find.text('STUN / NAT'), findsOneWidget);
    expect(find.text('路由匹配 / DNS 查询'), findsOneWidget);
    expect(find.text('路由匹配'), findsOneWidget);
    expect(find.text('端点探测'), findsOneWidget);
    expect(find.text('DNS 查询'), findsOneWidget);
  });

  testWidgets('Tailscale route loads config and runtime sections', (tester) async {
    await pumpRoute(tester, route: 'tailscale', responses: {
      'tailscale.snapshot': {
        'schemaVersion': 1,
        'revision': 'revision-test',
        'enabled': false,
        'endpointJson': '{}',
        'hasAuthKey': false,
        'extraEndpointCount': 0,
      },
      'tailscale.start': {
        'schemaVersion': 1,
        'endpoints': <Object?>[],
      },
    });

    expect(find.text('Tailscale 设置'), findsOneWidget);
    expect(find.text('启用 Tailscale'), findsOneWidget);
    expect(find.text('运行状态'), findsOneWidget);
    expect(find.text('暂无运行时状态'), findsOneWidget);
  });

  testWidgets('WARP route renders supported registration transports', (tester) async {
    await pumpRoute(tester, route: 'warp', responses: {
      'profiles.detail': _profileResponse,
      'warp.snapshot': {
        'schemaVersion': 1,
        'pending': null,
      },
    });

    expect(find.text('WARP 注册'), findsOneWidget);
    expect(find.text('注册 WARP 节点'), findsOneWidget);
    expect(find.text('WireGuard'), findsOneWidget);
    expect(find.text('HTTP/2'), findsOneWidget);
    expect(find.text('HTTP/3'), findsOneWidget);
    expect(find.text('注册并添加到当前配置'), findsOneWidget);
  });

  testWidgets('about page renders native application and core information', (tester) async {
    await pumpRoute(tester, route: 'about', responses: {
      'about.snapshot': {
        'schemaVersion': 1,
        'appVersion': '9.8.7',
        'coreVersion': 'sing-box test-core',
        'ui': 'Flutter + Prism UI',
        'repository': 'https://github.com/Felixardian/SBR',
      },
    });

    expect(find.text('关于'), findsOneWidget);
    expect(find.text('9.8.7'), findsOneWidget);
    expect(find.text('sing-box test-core'), findsOneWidget);
    expect(find.text('Flutter + Prism UI'), findsOneWidget);
    expect(find.text('https://github.com/Felixardian/SBR'), findsOneWidget);
  });
}
