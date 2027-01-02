// ignore_for_file: deprecated_member_use
import 'dart:convert';
import 'package:flutter/material.dart' as material;
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:liquid_glass_widgets/liquid_glass_widgets.dart' as lgw;
import 'package:sbr_flutter_ui/section_editor.dart';

class _TestUiLocalizations extends prism.UiLocalizations {
  @override String get back => 'back';
  @override String get cancel => 'cancel';
  @override String get clearSearch => 'clear';
  @override String get close => 'close';
  @override String get copy => 'copy';
  @override String get cut => 'cut';
  @override String get dialog => 'dialog';
  @override String get hidePassword => 'hide';
  @override String get more => 'more';
  @override String get noSearchResults => 'none';
  @override String get paste => 'paste';
  @override String get reset => 'reset';
  @override String get select => 'select';
  @override String get search => 'search';
  @override String get selectAll => 'all';
  @override String get showLess => 'less';
  @override String get showMore => 'more';
  @override String get showPassword => 'show';
  @override String get sort => 'sort';
  @override String get submit => 'submit';
}

class _TestUiDelegate extends material.LocalizationsDelegate<prism.UiLocalizations> {
  const _TestUiDelegate();
  @override bool isSupported(material.Locale locale) => true;
  @override Future<prism.UiLocalizations> load(material.Locale locale) async =>
      _TestUiLocalizations();
  @override bool shouldReload(_TestUiDelegate old) => false;
}

Future<void> _pumpEndpoints(
  WidgetTester tester,
  String content,
  void Function(String) onSave,
) async {
  await tester.pumpWidget(
    prism.Theme(
      data: prism.ThemeData(),
      child: material.MaterialApp(
        localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, _TestUiDelegate()],
        home: material.Scaffold(
          body: TopLevelSectionEditor(
            content: content,
            saving: false,
            section: 'endpoints',
            title: '端点',
            isList: true,
            onSave: (value) async => onSave(value),
          ),
        ),
      ),
    ),
  );
  await tester.pumpAndSettle();
}

void main() {
  test('unsupported tailscale fields mirror kernel rejection', () {
    expect(
      unsupportedTailscaleFieldsPresent({
        'type': 'tailscale',
        'tag': 'ts',
        'ssh_server': {'enabled': true},
        'taildrop_directory': '/tmp/drop',
        'derp_region': 5,
        'derp_servers': [
          {'server': 'derp.example'},
        ],
        'disable_control_derp_servers': true,
        'derp_dialer': {'detour': 'front'},
        'wireguard_dialer': {'detour': 'front'},
        'system_interface': true,
        'system_interface_name': 'ts0',
        'system_interface_mtu': 1280,
        'system_interface_gso': true,
      }),
      [
        'system_interface',
        'system_interface_name',
        'system_interface_mtu',
        'system_interface_gso',
        'ssh_server',
        'taildrop_directory',
        'derp_region',
        'derp_servers',
        'disable_control_derp_servers',
        'derp_dialer',
        'wireguard_dialer',
      ],
    );
    // Values the kernel accepts are not flagged.
    expect(
      unsupportedTailscaleFieldsPresent({
        'type': 'tailscale',
        'tag': 'ts',
        'ssh_server': {'enabled': false},
        'derp_dialer': <String, dynamic>{},
        'wireguard_dialer': <String, dynamic>{},
        'derp_region': 0,
        'system_interface': false,
      }),
      isEmpty,
    );
  });

  testWidgets('unknown endpoint type preserved, only tag editable', (
    tester,
  ) async {
    String? saved;
    await _pumpEndpoints(
      tester,
      '{"endpoints":[{"type":"future-ep","tag":"ep1","deep":{"x":1}}]}',
      (v) => saved = v,
    );
    await tester.tap(find.text('ep1'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    expect(find.textContaining('未知类型'), findsOneWidget);
    await tester.enterText(find.byType(lgw.GlassTextField).first, 'ep2');
    await tester.tap(find.text('应用'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    final item = (jsonDecode(saved!) as Map)['endpoints'][0] as Map;
    expect(item['type'], 'future-ep');
    expect(item['tag'], 'ep2');
    expect(item['deep'], {'x': 1});
  });

  testWidgets('tailscale unsupported fields warned and clearable', (
    tester,
  ) async {
    String? saved;
    await _pumpEndpoints(
      tester,
      '{"endpoints":[{"type":"tailscale","tag":"ts","hostname":"h",'
          '"ssh_server":{"enabled":true},"derp_region":5}]}',
      (v) => saved = v,
    );
    await tester.tap(find.text('ts'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    expect(find.textContaining('内核不支持的字段'), findsOneWidget);
    // Saving without clearing preserves them verbatim.
    await tester.tap(find.text('应用'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    var item = (jsonDecode(saved!) as Map)['endpoints'][0] as Map;
    expect(item['ssh_server'], {'enabled': true});
    expect(item['derp_region'], 5);
    // Explicit clear removes only those fields.
    await tester.tap(find.text('ts'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    await tester.tap(find.text('清除这些不支持字段'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('应用'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    item = (jsonDecode(saved!) as Map)['endpoints'][0] as Map;
    expect(item.containsKey('ssh_server'), isFalse);
    expect(item.containsKey('derp_region'), isFalse);
    expect(item['hostname'], 'h');
  });

  testWidgets('list section edits item, unknown fields kept', (tester) async {
    String? saved;
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
          localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, _TestUiDelegate()],
          home: material.Scaffold(
            body: TopLevelSectionEditor(
              content:
                  '{"endpoints":[{"type":"wireguard","tag":"wg","future":1}],"log":{"level":"info"}}',
              saving: false,
              section: 'endpoints',
              title: '端点',
              isList: true,
              onSave: (value) async => saved = value,
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('wg'), findsOneWidget);
    await tester.tap(find.text('wg'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    expect(find.text('wireguard'), findsWidgets);
    expect(find.text('JSON 编辑'), findsOneWidget);
    await tester.enterText(find.byType(lgw.GlassTextField).first, 'wg2');
    await tester.tap(find.text('应用'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    final root = jsonDecode(saved!) as Map;
    expect((root['endpoints'][0] as Map)['tag'], 'wg2');
    expect((root['endpoints'][0] as Map)['future'], 1);
    expect((root['log'] as Map)['level'], 'info');
  });

  testWidgets('object section shows unconfigured and adds', (tester) async {
    String? saved;
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
          localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, _TestUiDelegate()],
          home: material.Scaffold(
            body: TopLevelSectionEditor(
              content: '{"log":{"level":"info"}}',
              saving: false,
              section: 'ntp',
              title: 'NTP',
              isList: false,
              onSave: (value) async => saved = value,
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('未配置'), findsOneWidget);
    await tester.tap(find.text('未配置'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    await tester.enterText(
      find.byType(lgw.GlassTextField).first,
      'time.example',
    );
    await tester.tap(find.text('应用'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    final root = jsonDecode(saved!) as Map;
    expect((root['ntp'] as Map)['server'], 'time.example');
  });
}
