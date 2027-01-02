// ignore_for_file: deprecated_member_use
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:liquid_glass_widgets/liquid_glass_widgets.dart' as lgw;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/main.dart' show SbrUiLocalizations;
import 'package:sbr_flutter_ui/providers_page.dart';
import 'package:sbr_flutter_ui/rulesets_page.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel(sbrMethodChannelName);
  var profileContent = '{"route":{"rule_set":[{"type":"remote","tag":"geoip","format":"binary","url":"https://example.com/geoip"}]}}';
  String? savedProfileContent;

  setUp(() {
    profileContent = '{"route":{"rule_set":[{"type":"remote","tag":"geoip","format":"binary","url":"https://example.com/geoip"}]}}';
    savedProfileContent = null;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'profiles.detail':
          return {
            'schemaVersion': 1,
            'document': {
              'content': profileContent,
              'formatted': profileContent,
              'revision': '0123456789abcdef',
              'stats': {'ruleSets': 1},
            },
          };
        case 'profiles.saveContent':
          savedProfileContent = call.arguments is Map ? (call.arguments as Map)['content'] as String? : null;
          if (savedProfileContent == null) throw const FormatException('missing saved content');
          profileContent = savedProfileContent!;
          return {
            'schemaVersion': 1,
            'profiles': {'selectedProfileId': 7, 'selectionState': 'valid', 'profiles': []},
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
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
      home: ProviderManagementPage(
        bridge: SbrBridgeClient(methods: channel),
        profileId: 7,
        onBack: () {},
      ),
    ));
    await tester.pumpAndSettle();
    expect(find.text('Remote A'), findsOneWidget);
    expect(find.text('remote-a'), findsOneWidget);
    expect(find.text('策略组'), findsWidgets);
    expect(find.text('proxy'), findsWidgets);
  });

  testWidgets('rule-set management renders config-backed rule sets', (tester) async {
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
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
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
      home: ProviderManagementPage(
        bridge: SbrBridgeClient(methods: channel),
        profileId: 7,
        onBack: () {},
      ),
    ));
    await tester.pumpAndSettle();

    final editButtons = find.text('编辑');
    // Third provider card is below the fold in the lazy list.
    expect(editButtons, findsAtLeastNWidgets(2));
    await tester.tap(editButtons.at(1));
    await tester.pumpAndSettle();
    expect(find.text('本地文件路径'), findsOneWidget);
    expect(find.text('订阅 URL'), findsNothing);
    await tester.tap(find.text('取消'));
    await tester.pumpAndSettle();

    await tester.drag(find.byType(ListView), const Offset(0, -640));
    await tester.pumpAndSettle();
    await tester.tap(find.text('编辑').last);
    await tester.pumpAndSettle();
    expect(find.textContaining('未知/内联类型保持原样'), findsOneWidget);
    expect(find.textContaining('高级选项 JSON'), findsNothing);
    expect(find.text('加入策略组'), findsOneWidget);
  });

  testWidgets('provider list search filters by provider metadata', (tester) async {
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
      home: ProviderManagementPage(
        bridge: SbrBridgeClient(methods: channel),
        profileId: 7,
        onBack: () {},
      ),
    ));
    await tester.pumpAndSettle();

    await tester.enterText(find.byType(lgw.GlassTextField).first, 'inline');
    await tester.pumpAndSettle();
    expect(find.text('inline-a'), findsNWidgets(2));
    expect(find.text('Remote A'), findsNothing);
    expect(find.text('没有匹配的 Provider。'), findsNothing);
  });

  testWidgets('rule-set deletion requires confirmation and persists the change', (tester) async {
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
      home: RuleSetsManagementPage(
        bridge: SbrBridgeClient(methods: channel),
        profileId: 7,
        onBack: () {},
      ),
    ));
    await tester.pumpAndSettle();

    await tester.tap(find.text('⋮').first);
    await tester.pumpAndSettle();
    await tester.tap(find.text('删除'));
    await tester.pumpAndSettle();
    expect(find.text('删除 Rule Set'), findsOneWidget);
    expect(savedProfileContent, isNull);

    await tester.tap(find.text('删除').last);
    await tester.pumpAndSettle();
    expect(savedProfileContent, isNotNull);
    final saved = jsonDecode(savedProfileContent!) as Map<String, dynamic>;
    expect((saved['route'] as Map)['rule_set'], isEmpty);
    expect(find.text('geoip'), findsNothing);
  });

}
