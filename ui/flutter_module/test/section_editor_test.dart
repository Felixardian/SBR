// ignore_for_file: deprecated_member_use
import 'dart:convert';
import 'package:flutter/material.dart' as material;
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/section_editor.dart';

void main() {
  testWidgets('list section edits item, unknown fields kept', (tester) async {
    String? saved;
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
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
    expect(find.text('wg'), findsOneWidget);
    await tester.tap(find.text('wg'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    final field = find.byType(prism.TextField).last;
    await tester.enterText(
      field,
      '{"type":"wireguard","tag":"wg2","future":2}',
    );
    await tester.tap(find.text('应用'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    final root = jsonDecode(saved!) as Map;
    expect((root['endpoints'][0] as Map)['tag'], 'wg2');
    expect((root['endpoints'][0] as Map)['future'], 2);
    expect((root['log'] as Map)['level'], 'info');
  });

  testWidgets('object section shows unconfigured and adds', (tester) async {
    String? saved;
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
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
    expect(find.text('未配置'), findsOneWidget);
    await tester.tap(find.text('未配置'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    await tester.enterText(
      find.byType(prism.TextField).last,
      '{"enabled":true,"server":"time.example"}',
    );
    await tester.tap(find.text('应用'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    final root = jsonDecode(saved!) as Map;
    expect((root['ntp'] as Map)['server'], 'time.example');
  });
}
