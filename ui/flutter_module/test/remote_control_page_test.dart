// ignore_for_file: deprecated_member_use
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/main.dart' show SbrUiLocalizations;
import 'package:sbr_flutter_ui/remote_control_page.dart';

Map<String, Object?> _server() => {
      'id': 7,
      'name': '家里服务器',
      'displayName': '家里服务器',
      'url': '192.168.1.10:9090',
      'hasSecret': true,
      'isActive': false,
    };

Map<String, Object?> _disconnected() => {
      'schemaVersion': 1,
      'servers': [_server()],
      'activeId': 0,
      'connected': false,
      'startedAt': 0,
      'connectSupported': true,
      'error': null,
      'remote': null,
    };

Map<String, Object?> _connected() => {
      'schemaVersion': 1,
      'servers': [
        {..._server(), 'isActive': true},
      ],
      'activeId': 7,
      'connected': true,
      'startedAt': DateTime.now().millisecondsSinceEpoch - 3600 * 1000,
      'connectSupported': true,
      'error': null,
      'remote': {
        'version': '1.15.0-beta.6',
        'apiVersion': 7,
        'startedAt': DateTime.now().millisecondsSinceEpoch - 3600 * 1000,
        'clashMode': {
          'modes': ['Rule', 'Global'],
          'current': 'Rule',
        },
        'groups': [
          {
            'tag': 'proxy',
            'type': 'selector',
            'selected': 'node-a',
            'items': [
              {'tag': 'node-a', 'type': 'vless', 'urlTestDelay': 42},
              {'tag': 'node-b', 'type': 'hysteria2', 'urlTestDelay': 0},
            ],
          },
        ],
        'status': {
          'uplink': 1024,
          'downlink': 2048,
          'uplinkTotal': 1048576,
          'downlinkTotal': 2097152,
          'connectionsIn': 3,
          'connectionsOut': 5,
          'memory': 33554432,
        },
        'connections': [
          {
            'id': 'conn-1',
            'chain': ['proxy', 'node-a'],
            'rule': 'final',
            'host': 'example.com',
            'destination': '93.184.216.34:443',
            'upload': 100,
            'download': 200,
            'start': 0,
          },
        ],
        'logs': [
          {'level': 'info', 'message': 'remote log line'},
        ],
      },
    };

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel(sbrMethodChannelName);

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<List<MethodCall>> pumpPage(
    WidgetTester tester, {
    required Map<String, Object? Function(MethodCall)> handlers,
  }) async {
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      final handler = handlers[call.method];
      if (handler == null) {
        throw MissingPluginException('Unexpected host method: ${call.method}');
      }
      return handler(call);
    });
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: const [
        GlobalMaterialLocalizations.delegate,
        GlobalWidgetsLocalizations.delegate,
        GlobalCupertinoLocalizations.delegate,
        SbrUiLocalizations.delegate,
      ],
      supportedLocales: const [Locale('zh', 'CN')],
      home: RemoteControlPage(
        bridge: SbrBridgeClient(methods: channel),
        onBack: () {},
      ),
    ));
    await tester.pump();
    await tester.pump();
    return calls;
  }

  testWidgets('disconnected shows connect entry and no fake remote state',
      (tester) async {
    await pumpPage(tester, handlers: {
      'remote.snapshot': (_) => _disconnected(),
      'remote.start': (_) => null,
      'remote.stop': (_) => null,
    });

    expect(find.text('家里服务器'), findsOneWidget);
    expect(find.text('连接'), findsOneWidget);
    expect(find.text('未连接'), findsOneWidget);
    expect(find.text('远程状态'), findsNothing);
    expect(find.text('出站模式'), findsNothing);
  });

  testWidgets('connect renders remote version, modes, groups, connections, logs',
      (tester) async {
    final calls = await pumpPage(tester, handlers: {
      'remote.snapshot': (_) => _disconnected(),
      'remote.start': (_) => null,
      'remote.stop': (_) => null,
      'remote.connect': (_) => _connected(),
      'remote.refreshSnapshot': (_) => _connected(),
    });

    await tester.tap(find.text('连接'));
    await tester.pump();
    await tester.pump();

    final connect = calls.firstWhere((call) => call.method == 'remote.connect');
    expect((connect.arguments as Map)['id'], 7);
    expect(find.text('已连接'), findsOneWidget);
    expect(find.text('远程状态'), findsOneWidget);
    expect(find.text('1.15.0-beta.6'), findsOneWidget);
    expect(find.text('出站模式'), findsOneWidget);
    // Only the modes the remote reported.
    expect(find.text('Rule'), findsOneWidget);
    expect(find.text('Global'), findsOneWidget);
    expect(find.text('Direct'), findsNothing);
    expect(find.text('proxy'), findsOneWidget);
    expect(find.text('42 ms'), findsOneWidget);
    expect(find.text('未测'), findsOneWidget);
    expect(find.text('断开远程控制'), findsOneWidget);

    // Polling refreshes while the page is visible and connected.
    final before = calls.where((c) => c.method == 'remote.refreshSnapshot').length;
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    final after = calls.where((c) => c.method == 'remote.refreshSnapshot').length;
    expect(after, greaterThan(before));

    // Leaving the page stops polling.
    await tester.pumpWidget(const SizedBox());
    final stopped = calls.where((c) => c.method == 'remote.refreshSnapshot').length;
    await tester.pump(const Duration(seconds: 5));
    expect(
      calls.where((c) => c.method == 'remote.refreshSnapshot').length,
      stopped,
    );
  });

  testWidgets('node tap, mode tap and urltest forward to the bridge',
      (tester) async {
    final calls = await pumpPage(tester, handlers: {
      'remote.snapshot': (_) => _connected(),
      'remote.start': (_) => null,
      'remote.stop': (_) => null,
      'remote.refreshSnapshot': (_) => _connected(),
      'remote.select': (_) => _connected(),
      'remote.setMode': (_) => _connected(),
      'remote.urltest': (_) => _connected(),
    });

    await tester.ensureVisible(find.text('node-b'));
    await tester.pump();
    await tester.tap(find.text('node-b'));
    await tester.pump();
    await tester.pump();
    final select = calls.firstWhere((call) => call.method == 'remote.select');
    expect((select.arguments as Map)['group'], 'proxy');
    expect((select.arguments as Map)['outbound'], 'node-b');

    await tester.ensureVisible(find.text('Global'));
    await tester.pump();
    await tester.tap(find.text('Global'));
    await tester.pump();
    await tester.pump();
    final setMode = calls.firstWhere((call) => call.method == 'remote.setMode');
    expect((setMode.arguments as Map)['mode'], 'Global');

    await tester.ensureVisible(find.text('测速'));
    await tester.pump();
    await tester.tap(find.text('测速'));
    await tester.pump();
    await tester.pump();
    final urltest = calls.firstWhere((call) => call.method == 'remote.urltest');
    expect((urltest.arguments as Map)['group'], 'proxy');

    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('connect failure shows the classified error, stays disconnected',
      (tester) async {
    await pumpPage(tester, handlers: {
      'remote.snapshot': (_) => _disconnected(),
      'remote.start': (_) => null,
      'remote.stop': (_) => null,
      'remote.connect': (_) => throw PlatformException(
            code: 'remote_connect_failed',
            message: '鉴权失败：密钥不正确（unauthenticated）',
          ),
    });

    await tester.tap(find.text('连接'));
    await tester.pump();
    await tester.pump();
    await tester.pump();

    expect(find.textContaining('鉴权失败'), findsWidgets);
    expect(find.text('已连接'), findsNothing);
    expect(find.text('远程状态'), findsNothing);
    expect(find.text('连接'), findsOneWidget);
  });
}
