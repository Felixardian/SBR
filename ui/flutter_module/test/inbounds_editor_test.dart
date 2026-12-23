import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/inbounds_editor.dart';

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
}
