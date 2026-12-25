// ignore_for_file: deprecated_member_use
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/main.dart' show SbrUiLocalizations;
import 'package:sbr_flutter_ui/groups_page.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel(sbrMethodChannelName);
  const initial = '''
{
  "outbounds": [
    {"type":"vless","tag":"node-a","server":"node.example","server_port":443,"uuid":"keep-node"},
    {"type":"selector","tag":"proxy","outbounds":["node-a"],"default":"node-a"},
    {"type":"urltest","tag":"auto","outbounds":["node-a"],"url":"https://example.com"},
    {"type":"direct","tag":"direct"}
  ],
  "route":{"final":"proxy","rules":[]}
}
''';
  var profileContent = initial;
  String? savedContent;

  setUp(() {
    profileContent = initial;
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
              'revision': 'group-revision-1',
              'stats': {'groups': 2},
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

  testWidgets('group list only shows selector and urltest outbounds', (tester) async {
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
      home: Scaffold(
        body: GroupManagementPage(
          bridge: SbrBridgeClient(methods: channel),
          profileId: 7,
          onBack: () {},
        ),
      ),
    ));
    await tester.pumpAndSettle();

    expect(find.text('proxy'), findsOneWidget);
    expect(find.text('auto'), findsOneWidget);
    expect(find.text('node-a'), findsNothing);
    expect(find.text('direct'), findsNothing);
  });

  testWidgets('group add preserves nodes and built-in outbounds', (tester) async {
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
      home: Scaffold(
        body: GroupManagementPage(
          bridge: SbrBridgeClient(methods: channel),
          profileId: 7,
          onBack: () {},
        ),
      ),
    ));
    await tester.pumpAndSettle();

    await tester.tap(find.text('添加'));
    await tester.pumpAndSettle();
    // Visual form: tag text field + member checkbox selector.
    await tester.enterText(
      find.descendant(
          of: find.byType(EditorFullScreenPage),
          matching: find.byType(prism.TextField)).first,
      'backup');
    await tester.tap(find.text('node-a').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('保存').last);
    await tester.pumpAndSettle();

    final root = jsonDecode(savedContent!) as Map<String, dynamic>;
    final outbounds = root['outbounds'] as List;
    final tags = outbounds.whereType<Map>().map((entry) => entry['tag']);
    expect(tags, containsAll(['node-a', 'proxy', 'auto', 'direct', 'backup']));
    expect((outbounds.first as Map)['uuid'], 'keep-node');
    expect((root['route'] as Map)['final'], 'proxy');
  });

  testWidgets('group deletion is confirmed and persists the change', (tester) async {
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN')],
      home: Scaffold(
        body: GroupManagementPage(
          bridge: SbrBridgeClient(methods: channel),
          profileId: 7,
          onBack: () {},
        ),
      ),
    ));
    await tester.pumpAndSettle();

    await tester.tap(find.byType(prism.PopupAnchor).first);
    await tester.pumpAndSettle();
    await tester.tap(find.text('删除'));
    await tester.pumpAndSettle();
    expect(find.text('删除策略组'), findsOneWidget);
    await tester.tap(find.text('删除').last);
    await tester.pumpAndSettle();

    final root = jsonDecode(savedContent!) as Map<String, dynamic>;
    final tags = (root['outbounds'] as List).whereType<Map>().map((entry) => entry['tag']).toList();
    expect(tags, ['node-a', 'auto', 'direct']);
  });
}
