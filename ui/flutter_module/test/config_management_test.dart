// ignore: deprecated_member_use
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/providers_page.dart';
import 'package:sbr_flutter_ui/rulesets_page.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel(sbrMethodChannelName);

  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'profiles.detail':
          const content = '{"route":{"rule_set":[{"type":"remote","tag":"geoip","format":"binary","url":"https://example.com/geoip"}]}}';
          return {
            'schemaVersion': 1,
            'document': {
              'content': content,
              'formatted': content,
              'revision': '0123456789abcdef',
              'stats': {'ruleSets': 1},
            },
          };
        case 'providers.snapshot':
          return {
            'schemaVersion': 1,
            'providers': {
              'providers': [{
                'tag': 'remote-a',
                'type': 'remote',
                'name': 'Remote A',
                'url': 'https://example.com/sub',
                'sourceId': 'source-a',
                'autoUpdate': true,
                'interval': 360,
                'canUpdate': true,
                'running': false,
                'nodeCount': -1,
                'updatedAt': 0,
                'groups': ['proxy'],
                'nodes': [],
                'options': {'prefix': 'remote-a'},
              }, {
                'tag': 'local-a',
                'type': 'local',
                'name': 'Local A',
                'url': '',
                'sourceId': '',
                'autoUpdate': false,
                'interval': 360,
                'canUpdate': false,
                'running': false,
                'nodeCount': -1,
                'updatedAt': 0,
                'groups': [],
                'nodes': [],
                'options': {'prefix': 'local-a', 'path': '/data/local/providers.json'},
              }, {
                'tag': 'inline-a',
                'type': 'inline',
                'name': 'inline-a',
                'url': '',
                'sourceId': '',
                'autoUpdate': false,
                'interval': 360,
                'canUpdate': false,
                'running': false,
                'nodeCount': 1,
                'updatedAt': 0,
                'groups': ['proxy'],
                'nodes': [{'tag': 'inline-a/node1', 'type': 'vless'}],
                'options': {},
              }],
              'groups': [{'tag': 'proxy', 'type': 'selector', 'providers': ['remote-a']}],
            },
            'subscriptions': [],
          };
        default:
          throw PlatformException(code: 'unexpected_method', message: call.method);
      }
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  testWidgets('provider management renders native provider state', (tester) async {
    await tester.pumpWidget(MaterialApp(
      home: ProviderManagementPage(
        bridge: SbrBridgeClient(methods: channel),
        profileId: 7,
        onBack: () {},
      ),
    ));
    await tester.pumpAndSettle();
    expect(find.text('Remote A'), findsOneWidget);
    expect(find.text('remote-a'), findsOneWidget);
    expect(find.text('策略组：proxy'), findsNWidgets(2));
  });

  testWidgets('rule-set management renders config-backed rule sets', (tester) async {
    await tester.pumpWidget(MaterialApp(
      home: RuleSetsManagementPage(
        bridge: SbrBridgeClient(methods: channel),
        profileId: 7,
        onBack: () {},
      ),
    ));
    await tester.pumpAndSettle();
    expect(find.text('geoip'), findsOneWidget);
    expect(find.textContaining('https://example.com/geoip'), findsOneWidget);
  });

  testWidgets('provider editor keeps local and inline types schema-safe', (tester) async {
    await tester.pumpWidget(MaterialApp(
      home: ProviderManagementPage(
        bridge: SbrBridgeClient(methods: channel),
        profileId: 7,
        onBack: () {},
      ),
    ));
    await tester.pumpAndSettle();

    final editButtons = find.text('编辑');
    expect(editButtons, findsNWidgets(3));
    await tester.tap(editButtons.at(1));
    await tester.pumpAndSettle();
    expect(find.text('本地文件路径'), findsOneWidget);
    expect(find.text('订阅 URL'), findsNothing);
    await tester.tap(find.text('取消'));
    await tester.pumpAndSettle();

    await tester.tap(editButtons.at(2));
    await tester.pumpAndSettle();
    expect(find.textContaining('未知/内联类型保持原样'), findsOneWidget);
    expect(find.textContaining('高级选项 JSON'), findsNothing);
    expect(find.text('加入策略组'), findsOneWidget);
  });

}
