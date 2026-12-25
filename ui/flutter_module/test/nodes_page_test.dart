// ignore_for_file: deprecated_member_use
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/main.dart' show SbrUiLocalizations;
import 'package:sbr_flutter_ui/nodes_page.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel(sbrMethodChannelName);
  var profileContent = '''
{
  "outbounds": [
    {"type":"vless","tag":"node-a","server":"node.example","server_port":443,"uuid":"keep-me"},
    {"type":"selector","tag":"proxy","outbounds":["node-a"]},
    {"type":"direct","tag":"direct"}
  ],
  "route":{"final":"proxy","rules":[]}
}
''';
  String? savedContent;

  setUp(() {
    profileContent = '''
{
  "outbounds": [
    {"type":"vless","tag":"node-a","server":"node.example","server_port":443,"uuid":"keep-me"},
    {"type":"selector","tag":"proxy","outbounds":["node-a"]},
    {"type":"direct","tag":"direct"}
  ],
  "route":{"final":"proxy","rules":[]}
}
''';
    savedContent = null;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'profiles.detail':
          return {
            'schemaVersion': 1,
            'document': {
              'content': profileContent,
              'formatted': profileContent,
              'revision': 'node-revision-1',
              'stats': {'nodes': 1},
            },
          };
        case 'profiles.saveContent':
          savedContent = (call.arguments as Map)['content'] as String;
          profileContent = savedContent!;
          return {
            'schemaVersion': 1,
            'profiles': {
              'selectedProfileId': 7,
              'selectionState': 'valid',
              'profiles': [],
            },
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

  testWidgets('node list excludes groups, includes built-in outbounds', (tester) async {
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
      home: Scaffold(
        body: NodeManagementPage(
          bridge: SbrBridgeClient(methods: channel),
          profileId: 7,
          onBack: () {},
        ),
      ),
    ));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));

    expect(find.text('node-a'), findsOneWidget);
    expect(find.text('proxy'), findsNothing);
    expect(find.text('direct'), findsOneWidget);
  });

  testWidgets('node add preserves groups, built-ins and unrelated config fields', (tester) async {
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
      home: Scaffold(
        body: NodeManagementPage(
          bridge: SbrBridgeClient(methods: channel),
          profileId: 7,
          onBack: () {},
        ),
      ),
    ));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));

    await tester.tap(find.text('添加'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    // Screenshot-style form: 基础信息/认证/选项, values right.
    expect(find.text('基础信息'), findsOneWidget);
    expect(find.text('认证'), findsOneWidget);
    expect(find.text('选项'), findsOneWidget);
    final fields = find.descendant(of: find.byType(EditorFullScreenPage), matching: find.byType(prism.TextField));
    await tester.enterText(fields.at(0), 'node-b');
    await tester.enterText(fields.at(1), 'b.example');
    await tester.tap(find.text('保存').last);
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));

    expect(savedContent, isNotNull);
    final root = jsonDecode(savedContent!) as Map<String, dynamic>;
    final outbounds = root['outbounds'] as List;
    expect(outbounds.whereType<Map>().map((e) => e['tag']), containsAll(['node-a', 'node-b', 'proxy', 'direct']));
    expect((outbounds.first as Map)['uuid'], 'keep-me');
    expect((root['route'] as Map)['final'], 'proxy');
  });

  testWidgets('duplicate node tag is rejected before writing', (tester) async {
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
      home: Scaffold(
        body: NodeManagementPage(
          bridge: SbrBridgeClient(methods: channel),
          profileId: 7,
          onBack: () {},
        ),
      ),
    ));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));

    await tester.tap(find.text('添加'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    final fields = find.descendant(of: find.byType(EditorFullScreenPage), matching: find.byType(prism.TextField));
    await tester.enterText(fields.at(0), 'node-a');
    await tester.enterText(fields.at(1), 'duplicate.example');
    await tester.tap(find.text('保存').last);
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));

    expect(savedContent, isNull);
    expect(find.textContaining('Tag 已存在'), findsOneWidget);
  });

  testWidgets('node deletion is confirmed and keeps non-node outbounds', (tester) async {
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
      home: Scaffold(
        body: NodeManagementPage(
          bridge: SbrBridgeClient(methods: channel),
          profileId: 7,
          onBack: () {},
        ),
      ),
    ));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));

    await tester.tap(find.byType(prism.PopupAnchor).first);
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    await tester.tap(find.text('删除'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    expect(find.text('删除节点'), findsOneWidget);
    await tester.tap(find.text('删除').last);
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));

    final root = jsonDecode(savedContent!) as Map<String, dynamic>;
    final tags = (root['outbounds'] as List).whereType<Map>().map((e) => e['tag']).toList();
    expect(tags, ['proxy', 'direct']);
  });
}
