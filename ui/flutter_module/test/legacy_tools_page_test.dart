// ignore_for_file: deprecated_member_use
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:liquid_glass_widgets/liquid_glass_widgets.dart' as lgw;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/main.dart' show SbrUiLocalizations;
import 'package:sbr_flutter_ui/tool_detail_page.dart';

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
    Map<String, Object?>? capturedArguments,
    VoidCallback? onChanged,
  }) async {
    final allResponses = <String, Object?>{
      'remote.stop': null,
      'tailscale.stop': null,
      'stun.cancel': {'schemaVersion': 1},
      ...responses,
    };
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (capturedArguments != null) {
        capturedArguments[call.method] = call.arguments;
      }
      if (!allResponses.containsKey(call.method)) {
        throw MissingPluginException('Unexpected host method: ${call.method}');
      }
      return allResponses[call.method];
    });

    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
      home: ToolDetailPage(
        route: route,
        bridge: SbrBridgeClient(methods: channel),
        onBack: () {},
        onChanged: onChanged ?? () {},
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
    expect(find.text('状态'), findsOneWidget);
    expect(find.text('未启用'), findsOneWidget);
    // FlClash structure: front proxy, this device, routing, inbound
    // ports and sign-in sections with right-aligned row values.
    expect(find.text('前置代理'), findsWidgets);
    expect(find.text('直连'), findsOneWidget);
    expect(find.text('本机'), findsOneWidget);
    expect(find.text('设备名称'), findsOneWidget);
    expect(find.text('临时设备'), findsOneWidget);
    expect(find.text('接受子网路由'), findsOneWidget);
    expect(find.text('入站端口'), findsOneWidget);
    expect(find.text('控制服务器'), findsOneWidget);
    expect(find.text('Tailscale 官方'), findsOneWidget);
    expect(find.text('认证密钥'), findsOneWidget);

    // Exit-node picking lives on the status page, like FlClash.
    await tester.tap(find.text('状态'));
    await tester.pumpAndSettle();
    expect(find.text('Tailscale 状态'), findsOneWidget);
    expect(find.text('出口节点'), findsOneWidget);
    expect(find.text('不使用'), findsOneWidget);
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
  testWidgets('backup export and restore dispatch through the Host Bridge', (tester) async {
    final calls = <String, Object?>{};
    var changed = 0;
    await pumpRoute(tester, route: 'backup', capturedArguments: calls,
      onChanged: () => changed++, responses: {
      'profiles.detail': _profileResponse,
      'profiles.exportFile': {'schemaVersion': 1, 'exported': true},
      'profiles.importFile': {'schemaVersion': 1, 'imported': true},
    });

    await tester.tap(find.text('导出当前配置 JSON'));
    await tester.pumpAndSettle();
    final exportArgs = calls['profiles.exportFile'] as Map;
    expect(exportArgs['profileId'], 1);
    expect(exportArgs['fileName'], '测试配置.json');
    expect(find.text('配置已导出'), findsOneWidget);

    await tester.tap(find.text('从文件恢复为新配置'));
    await tester.pumpAndSettle();
    expect(calls.containsKey('profiles.importFile'), isTrue);
    expect(changed, 1);
  });

  testWidgets('remote server save forwards name, URL and secret', (tester) async {
    final calls = <String, Object?>{};
    await pumpRoute(tester, route: 'remote', capturedArguments: calls, responses: {
      'remote.snapshot': {
        'schemaVersion': 1,
        'servers': <Object?>[],
        'activeId': 0,
        'connected': false,
      },
      'remote.start': null,
      'remote.save': {
        'schemaVersion': 1,
        'servers': <Object?>[
          {'id': 7, 'name': 'Home', 'displayName': 'Home', 'url': 'https://remote.example', 'hasSecret': true},
        ],
        'activeId': 0,
        'connected': false,
      },
    });

    await tester.enterText(find.byType(lgw.GlassTextField).at(0), 'Home');
    await tester.enterText(find.byType(lgw.GlassTextField).at(1), 'https://remote.example');
    await tester.enterText(find.byType(lgw.GlassTextField).at(2), 'secret-value');
    // The unimplemented-connect notice pushes the save button below
    // the fold; scroll it into view before tapping.
    await tester.ensureVisible(find.text('保存服务器'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('保存服务器'));
    await tester.pumpAndSettle();

    final args = calls['remote.save'] as Map;
    expect(args['name'], 'Home');
    expect(args['url'], 'https://remote.example');
    expect(args['secret'], 'secret-value');
    expect(args['clearSecret'], false);
    expect(find.text('远程服务器已保存'), findsOneWidget);
  });

  testWidgets('remote server deletion can be undone with its token', (tester) async {
    final calls = <String, Object?>{};
    await pumpRoute(tester, route: 'remote', capturedArguments: calls, responses: {
      'remote.snapshot': {
        'schemaVersion': 1,
        'servers': <Object?>[
          {'id': 42, 'name': 'Home', 'displayName': 'Home', 'url': 'https://remote.example', 'hasSecret': false},
        ],
        'activeId': 0,
        'connected': false,
      },
      'remote.start': null,
      'remote.delete': {
        'schemaVersion': 1,
        'servers': <Object?>[],
        'activeId': 0,
        'connected': false,
        'undoToken': 'undo-42',
      },
      'remote.restore': {
        'schemaVersion': 1,
        'servers': <Object?>[
          {'id': 42, 'name': 'Home', 'displayName': 'Home', 'url': 'https://remote.example', 'hasSecret': false},
        ],
        'activeId': 0,
        'connected': false,
      },
    });

    await tester.tap(find.text('删除服务器'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('删除').last);
    await tester.pumpAndSettle();

    expect((calls['remote.delete'] as Map)['id'], 42);
    expect(find.text('已删除远程服务器'), findsOneWidget);
    await tester.tap(find.text('撤销'));
    await tester.pumpAndSettle();
    expect((calls['remote.restore'] as Map)['undoToken'], 'undo-42');
  });

  testWidgets('diagnostic route match forwards the requested target', (tester) async {
    final calls = <String, Object?>{};
    await pumpRoute(tester, route: 'diagnostics', capturedArguments: calls, responses: {
      'stun.snapshot': {
        'schemaVersion': 1,
        'server': 'stun.example.test:3478',
        'selectedOutbound': 'direct',
        'externalAddr': '—',
        'latencyMs': 0,
        'natMappingText': '—',
        'natFilteringText': '—',
        'isRunning': false,
      },
      'diagnostics.execute': 'matched by test rule',
    });

    await tester.enterText(find.byType(lgw.GlassTextField).at(2), 'example.com');
    await tester.ensureVisible(find.text('路由匹配'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('路由匹配'));
    await tester.pumpAndSettle();

    final args = calls['diagnostics.execute'] as Map;
    expect(args['operation'], 'routeMatch');
    expect(args['target'], 'example.com');
    expect(args['domain'], '');
    expect(find.text('matched by test rule'), findsOneWidget);
  });

  testWidgets('Tailscale enable switch updates the active profile', (tester) async {
    final calls = <String, Object?>{};
    var changed = 0;
    await pumpRoute(tester, route: 'tailscale', capturedArguments: calls,
      onChanged: () => changed++, responses: {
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
      'tailscale.update': {
        'schemaVersion': 1,
        'revision': 'revision-next',
        'enabled': true,
        'endpointJson': '{}',
        'hasAuthKey': false,
        'extraEndpointCount': 0,
      },
    });

    await tester.tap(find.byType(lgw.GlassSwitch).first);
    await tester.pumpAndSettle();

    final args = calls['tailscale.update'] as Map;
    expect(args['profileId'], 1);
    expect(args['revision'], 'revision-test');
    expect(args['enabled'], true);
    expect(args.containsKey('field'), false);
    expect(changed, 1);
  });

  testWidgets('WARP registration forwards profile revision and transport', (tester) async {
    final calls = <String, Object?>{};
    var changed = 0;
    await pumpRoute(tester, route: 'warp', capturedArguments: calls,
      onChanged: () => changed++, responses: {
      'profiles.detail': _profileResponse,
      'warp.snapshot': {'schemaVersion': 1, 'pending': null},
      'warp.register': {'schemaVersion': 1, 'registration': 'registration-test'},
    });

    await tester.enterText(find.byType(lgw.GlassTextField).first, 'Test WARP');
    await tester.tap(find.text('注册并添加到当前配置'));
    await tester.pumpAndSettle();

    final args = calls['warp.register'] as Map;
    expect(args['profileId'], 1);
    expect(args['revision'], 'revision-test');
    expect(args['name'], 'Test WARP');
    expect(args['transport'], 'wireguard');
    expect(changed, 1);
    expect(find.text('已注册并加入当前配置：registration-test'), findsOneWidget);
  });

}
