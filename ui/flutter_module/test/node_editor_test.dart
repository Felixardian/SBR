import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/node_editor.dart';

void main() {
  test('unknown fields preserved, blank optional removed, types correct', () {
    final out = applyNodeFieldValues(
      original: {
        'type': 'vless',
        'tag': 'a',
        'server': 'x.example',
        'server_port': 443,
        'uuid': 'u1',
        'custom_unknown': {
          'keep': [1, 2],
        },
        'tls': {'enabled': true, 'server_name': 's.example', 'weird': 7},
      },
      type: 'vless',
      values: {
        'tag': 'a',
        'server': 'x.example',
        'server_port': '8443',
        'uuid': 'u1',
        'flow': 'xtls-rprx-vision',
        'packet_encoding': '',
        'tls.enabled': true,
        'tls.server_name': '',
        'tls.insecure': true,
        'tls.reality.enabled': true,
        'tls.reality.public_key': 'pk',
        'tls.reality.short_id': 'ab',
        'transport.type': 'ws',
        'transport.path': '/ws',
        'transport.headers': 'X-Test: 1\nHost: ignored.example',
        'multiplex.enabled': true,
        'multiplex.protocol': 'yamux',
        'multiplex.max_streams': '8',
        'detour': 'front',
        'domain_resolver': 'dns-direct',
        'tcp_fast_open': false,
      },
    );
    expect(out['custom_unknown'], {
      'keep': [1, 2],
    });
    expect(out['server_port'], 8443);
    expect(out.containsKey('packet_encoding'), isFalse);
    expect(out.containsKey('tcp_fast_open'), isFalse);
    final tls = out['tls'] as Map;
    expect(tls['weird'], 7);
    expect(tls.containsKey('server_name'), isFalse);
    expect(tls['insecure'], isTrue);
    expect((tls['reality'] as Map)['public_key'], 'pk');
    final transport = out['transport'] as Map;
    expect(transport['type'], 'ws');
    expect((transport['headers'] as Map)['X-Test'], '1');
    expect((transport['headers'] as Map).containsKey('Host'), isFalse);
    expect((out['multiplex'] as Map)['max_streams'], 8);
    expect(out['detour'], 'front');
    expect(out['domain_resolver'], 'dns-direct');
  });

  test('host row separate from headers, blank headers removed', () {
    final out = applyNodeFieldValues(
      original: {
        'type': 'http',
        'tag': 'h',
        'server': 'h.example',
        'server_port': 8080,
        'headers': {'Host': 'old.example', 'X-Old': '1'},
      },
      type: 'http',
      values: {
        'tag': 'h',
        'server': 'h.example',
        'server_port': '8080',
        'version': '1',
        'headers.Host': 'new.example',
        'headers': '',
      },
    );
    expect(out['version'], 1);
    expect(out['headers'], {'Host': 'new.example'});
  });

  test('type switch strips other protocol known fields only', () {
    final out = applyNodeFieldValues(
      original: {
        'type': 'vmess',
        'tag': 'a',
        'server': 'x.example',
        'server_port': 443,
        'uuid': 'u',
        'security': 'auto',
        'alter_id': 1,
        'mystery': true,
      },
      type: 'trojan',
      values: {
        'tag': 'a',
        'server': 'x.example',
        'server_port': '443',
        'password': 'pw',
      },
    );
    expect(out['type'], 'trojan');
    expect(out.containsKey('uuid'), isFalse);
    expect(out.containsKey('security'), isFalse);
    expect(out.containsKey('alter_id'), isFalse);
    expect(out['mystery'], isTrue);
    expect(out['password'], 'pw');
  });

  test('hy2 obfs/realm and group members round-trip', () {
    final out = applyNodeFieldValues(
      original: {'type': 'hysteria2', 'tag': 'hy', 'server_port': 443},
      type: 'hysteria2',
      values: {
        'tag': 'hy',
        'server': '',
        'server_port': '',
        'obfs.type': 'gecko',
        'obfs.password': 'op',
        'obfs.min_packet_size': '512',
        'bbr_profile': 'aggressive',
        'realm.server_url': 'https://realm.example',
        'realm.realm_id': 'r1',
        'realm.stun_servers': 'stun.example:3478, stun2.example:3478',
      },
    );
    expect((out['obfs'] as Map)['type'], 'gecko');
    expect((out['obfs'] as Map)['min_packet_size'], 512);
    expect((out['realm'] as Map)['stun_servers'], [
      'stun.example:3478',
      'stun2.example:3478',
    ]);
    expect(out.containsKey('server'), isFalse);

    final group = applyNodeFieldValues(
      original: {'type': 'selector', 'tag': 'proxy', 'unknown': 1},
      type: 'selector',
      values: {
        'tag': 'proxy',
        'outbounds': ['a', 'b'],
        'default': 'b',
        'interrupt_exist_connections': true,
      },
    );
    expect(group['outbounds'], ['a', 'b']);
    expect(group['default'], 'b');
    expect(group['unknown'], 1);
  });

  test('number fields reject non-numeric input', () {
    expect(
      () => applyNodeFieldValues(
        original: {'type': 'socks', 'tag': 's'},
        type: 'socks',
        values: {'tag': 's', 'server_port': 'abc'},
      ),
      throwsFormatException,
    );
  });

  test('unsupported fields not offered, advanced folded separately', () {
    List<String> all(String t) => [
      ...nodeEditorFieldPaths(t),
      ...nodeEditorFieldPaths(t, advanced: true),
    ];
    // http: no REALITY; TLS common is small, rest advanced.
    expect(all('http'), isNot(contains('tls.reality.public_key')));
    expect(
      nodeEditorFieldPaths('http'),
      containsAll(['tls.enabled', 'tls.server_name', 'tls.insecure', 'detour']),
    );
    expect(nodeEditorFieldPaths('http'), isNot(contains('tls.cipher_suites')));
    expect(
      nodeEditorFieldPaths('http', advanced: true),
      contains('tls.cipher_suites'),
    );
    // QUIC protocols: no uTLS/fragment/spoof/kernel/reality.
    for (final t in ['hysteria', 'hysteria2', 'tuic']) {
      expect(all(t), isNot(contains('tls.utls.fingerprint')), reason: t);
      expect(all(t), isNot(contains('tls.fragment')), reason: t);
      expect(all(t), isNot(contains('tls.reality.public_key')), reason: t);
      expect(nodeEditorFieldPaths(t), contains('tls.alpn'), reason: t);
    }
    // REALITY only vless/trojan.
    expect(nodeEditorFieldPaths('vless'), contains('tls.reality.public_key'));
    expect(nodeEditorFieldPaths('trojan'), contains('tls.reality.public_key'));
    for (final t in ['vmess', 'anytls', 'shadowtls', 'naive']) {
      expect(all(t), isNot(contains('tls.reality.public_key')), reason: t);
    }
    // naive/shadowtls restrictions.
    expect(all('naive'), isNot(contains('tls.insecure')));
    expect(all('naive'), isNot(contains('tls.utls.fingerprint')));
    expect(all('shadowtls'), isNot(contains('tls.insecure')));
    // No TLS/transport/mux where protocol has none.
    for (final t in ['socks', 'shadowsocks', 'snell', 'cns', 'ssh']) {
      expect(all(t).where((e) => e.startsWith('tls.')), isEmpty, reason: t);
      expect(
        all(t).where((e) => e.startsWith('transport.')),
        isEmpty,
        reason: t,
      );
    }
    expect(all('anytls').where((e) => e.startsWith('transport.')), isEmpty);
    expect(all('anytls').where((e) => e.startsWith('multiplex.')), isEmpty);
    // Dial common small; obscure dial advanced.
    expect(nodeEditorFieldPaths('vless'), isNot(contains('netns')));
    expect(nodeEditorFieldPaths('vless', advanced: true), contains('netns'));
    // loadbalance has no tolerance; wireguard outbound has no detour.
    expect(all('loadbalance'), isNot(contains('tolerance')));
    expect(all('wireguard'), isNot(contains('detour')));
  });
}
