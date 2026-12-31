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
    expect(find.text('direct'), findsWidgets);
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
    // No group checked by default: proxy members unchanged.
    final proxy = outbounds.whereType<Map>().firstWhere((e) => e['tag'] == 'proxy');
    expect(proxy['outbounds'], ['node-a']);
    expect((root['route'] as Map)['final'], 'proxy');
  });

  testWidgets('add node joins only checked proxy groups', (tester) async {
    tester.view.physicalSize = const Size(900, 1800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    profileContent = '''
{
  "outbounds": [
    {"type":"vless","tag":"node-a","server":"node.example","server_port":443,"uuid":"keep-me"},
    {"type":"selector","tag":"proxy","outbounds":["node-a"],"unknown_group_field":7},
    {"type":"urltest","tag":"auto","outbounds":["node-a"],"url":"https://example.com"},
    {"type":"direct","tag":"direct"}
  ],
  "route":{"final":"proxy","rules":[]}
}
''';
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
    // Group picker is offered, nothing checked by default.
    await tester.ensureVisible(find.text('加入代理组'));
    await tester.pumpAndSettle();
    expect(find.text('加入代理组'), findsOneWidget);
    expect(find.text('proxy'), findsOneWidget);
    expect(find.text('auto'), findsOneWidget);
    final checkboxes = find.descendant(
      of: find.byType(EditorFullScreenPage),
      matching: find.byType(prism.Checkbox),
    );
    expect(checkboxes, findsNWidgets(2));
    for (final element in checkboxes.evaluate()) {
      expect((element.widget as prism.Checkbox).value, isFalse);
    }
    final fields = find.descendant(of: find.byType(EditorFullScreenPage), matching: find.byType(prism.TextField));
    await tester.ensureVisible(fields.at(0));
    await tester.enterText(fields.at(0), 'node-b');
    await tester.enterText(fields.at(1), 'b.example');
    // Check only the selector group, leave urltest unchecked.
    await tester.ensureVisible(find.text('proxy'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('proxy'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('保存').last);
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));

    expect(savedContent, isNotNull);
    final root = jsonDecode(savedContent!) as Map<String, dynamic>;
    final outbounds = (root['outbounds'] as List).whereType<Map>().toList();
    Map byTag(String tag) => outbounds.firstWhere((e) => e['tag'] == tag);
    expect(byTag('proxy')['outbounds'], ['node-a', 'node-b']);
    expect(byTag('proxy')['unknown_group_field'], 7);
    // Unchecked group untouched.
    expect(byTag('auto')['outbounds'], ['node-a']);
    expect(byTag('auto')['url'], 'https://example.com');
  });

  testWidgets('adding a setting keeps filled fields and group checks', (tester) async {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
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
    await tester.enterText(fields.at(0), 'node-b');
    await tester.enterText(fields.at(1), 'b.example');
    // Check the proxy group before adding a setting.
    await tester.ensureVisible(find.text('proxy'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('proxy'));
    await tester.pumpAndSettle();
    // Add an optional field via the picker and return.
    await tester.ensureVisible(find.text('添加设置项'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('添加设置项'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    await tester.tap(find.text('连接超时'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    // Regression: filled basic fields and the group check survive.
    expect(find.text('node-b'), findsOneWidget);
    expect(find.text('b.example'), findsOneWidget);
    // Adding another setting accumulates instead of resetting.
    await tester.ensureVisible(find.text('添加设置项'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('添加设置项'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    await tester.tap(find.text('前置代理 detour'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    expect(find.text('node-b'), findsOneWidget);
    expect(find.text('b.example'), findsOneWidget);
    expect(find.text('连接超时'), findsOneWidget);
    // Switching protocol keeps filled basic fields too.
    await tester.ensureVisible(find.text('类型'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('类型'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    await tester.tap(find.text('http').last);
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    expect(find.text('node-b'), findsOneWidget);
    expect(find.text('b.example'), findsOneWidget);
    final checkboxes = find.descendant(
      of: find.byType(EditorFullScreenPage),
      matching: find.byType(prism.Checkbox),
    );
    expect(checkboxes, findsOneWidget);
    expect((checkboxes.evaluate().single.widget as prism.Checkbox).value, isTrue);
    await tester.tap(find.text('保存').last);
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));

    expect(savedContent, isNotNull);
    final root = jsonDecode(savedContent!) as Map<String, dynamic>;
    final outbounds = (root['outbounds'] as List).whereType<Map>().toList();
    final added = outbounds.firstWhere((e) => e['tag'] == 'node-b');
    expect(added['server'], 'b.example');
    expect(added.containsKey('connect_timeout'), isFalse); // blank optional removed
    final proxy = outbounds.firstWhere((e) => e['tag'] == 'proxy');
    expect(proxy['outbounds'], ['node-a', 'node-b']);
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
    expect(find.textContaining('同步从 1 个策略组移除'), findsOneWidget);
    await tester.tap(find.text('删除').last);
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));

    final root = jsonDecode(savedContent!) as Map<String, dynamic>;
    final outbounds = (root['outbounds'] as List).whereType<Map>().toList();
    expect(outbounds.map((e) => e['tag']), ['proxy', 'direct']);
    // The selector must not keep referencing the deleted node,
    // or validation blocks the save.
    final proxy = outbounds.firstWhere((e) => e['tag'] == 'proxy');
    expect(proxy['outbounds'], isEmpty);
  });

  testWidgets('import link button recognizes and imports nodes', (tester) async {
    String? importedText;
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
        case 'profiles.importSharedText':
          return {
            'schemaVersion': 1,
            'kind': 'nodes',
            'skipped': 0,
            'nodes': [
              {'tag': 'imported-node', 'type': 'vless'},
            ],
          };
        case 'profiles.importNodeLinks':
          importedText = (call.arguments as Map)['text'] as String;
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

    await tester.tap(find.byTooltip('导入链接'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    await tester.enterText(find.byType(EditableText).first, 'vless://example');
    await tester.tap(find.text('识别'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    expect(find.text('识别到 1 个节点'), findsOneWidget);
    expect(find.text('imported-node'), findsOneWidget);
    await tester.tap(find.text('导入到当前配置'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    expect(importedText, 'vless://example');
  });
}
