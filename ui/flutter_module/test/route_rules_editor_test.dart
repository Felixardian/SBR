// ignore_for_file: deprecated_member_use
import 'dart:convert';
import 'package:flutter/material.dart' as material;
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/route_rules_editor.dart';

void main() {
  testWidgets('rule opens as single JSON, invalid rejected, unknown kept', (
    tester,
  ) async {
    String? saved;
    const content =
        '{"route":{"rules":[{"rule_set":"ads","action":"reject",'
        '"method":"drop","future_field":{"x":1}}]},'
        '"outbounds":[{"type":"direct","tag":"direct"}]}';
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
          home: material.Scaffold(
            body: RouteRulesEditor(
              content: content,
              saving: false,
              metadata: const {},
              onSave: (value) async => saved = value,
              onToggleEnabled: (_, _, _, _, _) async {},
              onSaveRemark: (_, _) async {},
              onDeleteDisabled: (_, _) async {},
            ),
          ),
        ),
      ),
    );
    await tester.tap(find.text('规则 1'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    // Full-screen single-object JSON, not the condition tree.
    expect(find.text('编辑路由规则'), findsOneWidget);
    expect(find.text('配置内容'), findsOneWidget);
    final field = find.byType(prism.TextField).first;
    expect(
      tester.widget<prism.TextField>(field).controller!.text,
      contains('"future_field"'),
    );
    // Invalid JSON is rejected in place, nothing saved.
    await tester.enterText(field, '{bad');
    await tester.tap(find.text('应用'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    expect(find.textContaining('JSON 无效'), findsOneWidget);
    expect(saved, isNull);
    // Valid edit round-trips unknown fields verbatim.
    await tester.enterText(
      field,
      '{"rule_set":"ads","action":"reject","method":"default",'
      '"future_field":{"x":2}}',
    );
    await tester.tap(find.text('应用'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    final rule =
        ((jsonDecode(saved!) as Map)['route'] as Map)['rules'][0] as Map;
    expect(rule['method'], 'default');
    expect((rule['future_field'] as Map)['x'], 2);
    expect(rule.containsKey('_localRemark'), isFalse);
  });
  test('summary shows real conditions, never 无条件', () {
    expect(
      routeRuleSummary({
        'action': 'route',
        'outbound': 'direct',
        'clash_mode': 'Direct',
      }),
      contains('clash_mode=Direct'),
    );
    expect(
      routeRuleSummary({
        'type': 'logical',
        'mode': 'and',
        'rules': [
          {'network_type': 'wifi'},
          {'rule_set': 'cn-ip'},
        ],
        'action': 'route',
        'outbound': 'wifi代理',
      }),
      allOf(
        contains('AND('),
        contains('network_type=wifi'),
        contains('rule_set=cn-ip'),
      ),
    );
    expect(
      routeRuleSummary({'action': 'hijack-dns', 'protocol': 'dns'}),
      contains('protocol=dns'),
    );
    final sniff = routeRuleSummary({'action': 'sniff'});
    expect(sniff, contains('全部流量'));
    expect(sniff, isNot(contains('无条件')));
  });
}
