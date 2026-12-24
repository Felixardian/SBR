// ignore_for_file: deprecated_member_use
import 'dart:convert';
import 'package:flutter/material.dart' as material;
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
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

void main() {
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
    await tester.enterText(find.byType(prism.TextField).first, 'wg2');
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
      find.byType(prism.TextField).first,
      'time.example',
    );
    await tester.tap(find.text('应用'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    final root = jsonDecode(saved!) as Map;
    expect((root['ntp'] as Map)['server'], 'time.example');
  });
}
