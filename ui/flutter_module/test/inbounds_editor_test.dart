// ignore_for_file: deprecated_member_use
import 'dart:convert';
import 'package:flutter/material.dart' as material;
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/inbounds_editor.dart';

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

class _TestUiDelegate
    extends material.LocalizationsDelegate<prism.UiLocalizations> {
  const _TestUiDelegate();
  @override bool isSupported(material.Locale locale) => true;
  @override Future<prism.UiLocalizations> load(material.Locale locale) async =>
      _TestUiLocalizations();
  @override bool shouldReload(_TestUiDelegate old) => false;
}

void main() {
  test('VLESS user parser preserves UUID and optional flow', () {
    final users = parseInboundUsersText(
      'alice:uuid-1:xtls-rprx-vision\nbob:uuid-2',
      'vless',
    );
    expect(users, [
      {'name': 'alice', 'uuid': 'uuid-1', 'flow': 'xtls-rprx-vision'},
      {'name': 'bob', 'uuid': 'uuid-2'},
    ]);
    expect(formatInboundUsersText({'users': users}, 'vless'),
      'alice:uuid-1:xtls-rprx-vision\nbob:uuid-2');
  });

  test('TUIC user passwords may contain colons', () {
    final users = parseInboundUsersText('user:uuid:pass:with:colons', 'tuic');
    expect(users, [
      {'name': 'user', 'uuid': 'uuid', 'password': 'pass:with:colons'},
    ]);
    expect(formatInboundUsersText({'users': users}, 'tuic'),
      'user:uuid:pass:with:colons');
  });

  test('VMess AlterId remains numeric when it is numeric', () {
    final users = parseInboundUsersText('user:uuid:0', 'vmess');
    expect(users.single['alterId'], 0);
  });

  test('unknown non-object user entries remain visible until edited', () {
    final formatted = formatInboundUsersText({
      'users': ['legacy-entry', {'name': 'alice', 'password': 'secret'}],
    }, 'shadowsocks');
    expect(formatted, 'legacy-entry\nalice:secret');
  });

  test('TUN stack offers only go, new TUN defaults to go', () {
    expect(inboundFieldEnumOptions('stack'), ['go']);
    expect(defaultTunStack, 'go');
  });

  test('TLS version options exclude removed 1.0/1.1', () {
    for (final path in ['tls.min_version', 'tls.max_version']) {
      final options = inboundFieldEnumOptions(path);
      expect(options, ['1.2', '1.3'], reason: path);
    }
  });

  testWidgets('legacy TUN stack warned and preserved on save', (tester) async {
    String? saved;
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
          localizationsDelegates: const [
            GlobalMaterialLocalizations.delegate,
            GlobalWidgetsLocalizations.delegate,
            GlobalCupertinoLocalizations.delegate,
            _TestUiDelegate(),
          ],
          home: material.Scaffold(
            body: InboundsEditor(
              content:
                  '{"inbounds":[{"type":"tun","tag":"tun-in",'
                  '"address":["172.19.0.1/30"],"mtu":9000,'
                  '"auto_route":true,"stack":"mixed"}]}',
              saving: false,
              onSave: (value) async => saved = value,
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.textContaining('tun-in'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    expect(find.textContaining('是旧值'), findsOneWidget);
    await tester.tap(find.text('保存'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(milliseconds: 700));
    final item = (jsonDecode(saved!) as Map)['inbounds'][0] as Map;
    // Not silently rewritten to go.
    expect(item['stack'], 'mixed');
    expect(item['type'], 'tun');
  });
}
