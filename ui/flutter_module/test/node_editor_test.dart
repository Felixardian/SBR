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
      original: {
        'type': 'hysteria2',
        'tag': 'hy',
        'server_port': 443,
        // Cut from schema; preserved verbatim on save.
        'realm': {
          'stun_servers': ['stun.example:3478', 'stun2.example:3478'],
        },
      },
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
    // Advanced is a short list now: http was 44, must stay small.
    expect(nodeEditorFieldPaths('http'), isNot(contains('tls.cipher_suites')));
    expect(
      nodeEditorFieldPaths('http', advanced: true),
      isNot(contains('tls.cipher_suites')),
    );
    expect(
      nodeEditorFieldPaths('http', advanced: true).length,
      lessThanOrEqualTo(12),
    );
    expect(nodeEditorFieldPaths('http'), contains('del_host'));
    for (final t in nodeEditorTypes) {
      expect(
        nodeEditorFieldPaths(t, advanced: true).length,
        lessThanOrEqualTo(14),
        reason: '$t advanced list too long',
      );
    }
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
    // Dial common small; obscure dial fields are not offered at
    // all (raw JSON only, preserved on save).
    expect(nodeEditorFieldPaths('vless'), isNot(contains('netns')));
    expect(
      nodeEditorFieldPaths('vless', advanced: true),
      isNot(contains('netns')),
    );
    expect(
      nodeEditorFieldPaths('vless', advanced: true),
      contains('tcp_fast_open'),
    );
    // loadbalance has no tolerance; wireguard outbound has no detour.
    expect(all('loadbalance'), isNot(contains('tolerance')));
    expect(all('wireguard'), isNot(contains('detour')));
  });

  test('new-node picker drops removed types, offers pass', () {
    // dns/wireguard outbounds removed in sing-box 1.13, bridge
    // has no Android backend, shadowsocksr removed in 1.6: the
    // kernel errors on all of them, so none are offered.
    for (final t in ['dns', 'wireguard', 'bridge', 'shadowsocksr']) {
      expect(nodeEditorTypes, isNot(contains(t)), reason: t);
    }
    expect(nodeEditorTypes, contains('pass'));
    // pass is type+tag only in the kernel.
    expect(nodeEditorFieldPaths('pass'), ['tag']);
    expect(nodeEditorFieldPaths('pass', advanced: true), isEmpty);
    final out = applyNodeFieldValues(
      original: {'type': 'pass', 'tag': 'p'},
      type: 'pass',
      values: {'tag': 'p2'},
    );
    expect(out, {'type': 'pass', 'tag': 'p2'});
  });

  test('TLS version options exclude removed 1.0/1.1', () {
    for (final t in ['vless', 'trojan', 'hysteria2']) {
      for (final path in ['tls.min_version']) {
        final options = nodeEditorFieldOptions(t, path);
        expect(options, containsAll(['1.2', '1.3']), reason: '$t $path');
        expect(options, isNot(contains('1.0')), reason: '$t $path');
        expect(options, isNot(contains('1.1')), reason: '$t $path');
      }
    }
    // An existing legacy value is preserved verbatim on save,
    // not silently rewritten to 1.2.
    final out = applyNodeFieldValues(
      original: {
        'type': 'trojan',
        'tag': 't',
        'server': 'x.example',
        'server_port': 443,
        'password': 'pw',
        'tls': {'enabled': true, 'min_version': '1.0'},
      },
      type: 'trojan',
      values: {
        'tag': 't',
        'server': 'x.example',
        'server_port': '443',
        'password': 'pw',
        'tls.enabled': true,
        'tls.min_version': '1.0',
      },
    );
    expect((out['tls'] as Map)['min_version'], '1.0');
  });

  test('unknown type keeps type and all fields, only tag editable', () {
    expect(nodeEditorFieldPaths('shadowsocksr'), ['tag']);
    final original = {
      'type': 'shadowsocksr',
      'tag': 'old',
      'server': 'x.example',
      'server_port': 8388,
      'method': 'aes-256-cfb',
      'protocol': 'auth_sha1_v4',
      'nested': {'keep': true},
    };
    final out = applyNodeFieldValues(
      original: original,
      type: 'shadowsocksr',
      values: {'tag': 'renamed'},
    );
    expect(out, {...original, 'tag': 'renamed'});
  });

  test('group options list only proxy groups, first tag wins', () {
    final options = nodeGroupOptions([
      {'type': 'vless', 'tag': 'node-a'},
      {'type': 'selector', 'tag': 'proxy'},
      {'type': 'urltest', 'tag': 'auto'},
      {'type': 'loadbalance', 'tag': 'lb'},
      {'type': 'selector', 'tag': 'proxy'},
      {'type': 'direct', 'tag': 'direct'},
      {'type': 'selector'},
      'junk',
    ]);
    expect(options.map((o) => (o.tag, o.type)), [
      ('proxy', 'selector'),
      ('auto', 'urltest'),
      ('lb', 'loadbalance'),
    ]);
  });

  test('joining groups touches only checked groups, unknowns kept', () {
    final unchecked = {
      'type': 'urltest',
      'tag': 'auto',
      'outbounds': ['node-a'],
      'mystery': {'keep': true},
    };
    final outbounds = <dynamic>[
      {'type': 'vless', 'tag': 'node-b'},
      {
        'type': 'selector',
        'tag': 'proxy',
        'outbounds': ['node-a'],
        'default': 'node-a',
        'unknown': [1, 2],
      },
      unchecked,
      {'type': 'direct', 'tag': 'direct'},
    ];
    final out = applyGroupMembership(
      outbounds: outbounds,
      nodeTag: 'node-b',
      selectedGroupTags: {'proxy', 'direct', 'missing'},
    );
    final proxy = out[1] as Map;
    expect(proxy['outbounds'], ['node-a', 'node-b']);
    expect(proxy['default'], 'node-a');
    expect(proxy['unknown'], [1, 2]);
    // Unchecked group and non-group entries are the same objects.
    expect(identical(out[2], unchecked), isTrue);
    expect(identical(out[3], outbounds[3]), isTrue);
    expect(identical(out[0], outbounds[0]), isTrue);
  });

  test('no selection, duplicate member and odd shapes are no-ops', () {
    final outbounds = <dynamic>[
      {
        'type': 'selector',
        'tag': 'proxy',
        'outbounds': ['node-b'],
      },
      {'type': 'urltest', 'tag': 'auto'},
      {'type': 'loadbalance', 'tag': 'lb', 'outbounds': 'hand-written'},
    ];
    // Default: nothing checked, nothing changes.
    var out = applyGroupMembership(
      outbounds: outbounds,
      nodeTag: 'node-b',
      selectedGroupTags: const {},
    );
    expect(out, outbounds);
    // Already a member: not duplicated.
    out = applyGroupMembership(
      outbounds: outbounds,
      nodeTag: 'node-b',
      selectedGroupTags: {'proxy', 'auto', 'lb'},
    );
    expect((out[0] as Map)['outbounds'], ['node-b']);
    // Missing member list is created; non-list is preserved.
    expect((out[1] as Map)['outbounds'], ['node-b']);
    expect((out[2] as Map)['outbounds'], 'hand-written');
  });

  test('deleting a node removes it from every group reference', () {
    final untouched = {
      'type': 'urltest',
      'tag': 'auto',
      'outbounds': ['node-b'],
    };
    final outbounds = <dynamic>[
      {'type': 'vless', 'tag': 'node-b'},
      {
        'type': 'selector',
        'tag': 'proxy',
        'outbounds': ['node-a', 'node-b'],
        'default': 'node-a',
        'unknown': 7,
      },
      {
        'type': 'loadbalance',
        'tag': 'lb',
        'outbounds': ['node-a', 'node-a'],
      },
      untouched,
      {'type': 'direct', 'tag': 'direct'},
    ];
    expect(groupsReferencingNode(outbounds, 'node-a'), ['proxy', 'lb']);
    final out = removeNodeFromGroups(outbounds: outbounds, nodeTag: 'node-a');
    final proxy = out[1] as Map;
    expect(proxy['outbounds'], ['node-b']);
    // Selector default pointing at the deleted node is cleared.
    expect(proxy.containsKey('default'), isFalse);
    expect(proxy['unknown'], 7);
    expect((out[2] as Map)['outbounds'], isEmpty);
    // Groups not referencing the node are the same objects.
    expect(identical(out[3], untouched), isTrue);
    expect(identical(out[4], outbounds[4]), isTrue);
    // Empty tag is a no-op.
    expect(removeNodeFromGroups(outbounds: outbounds, nodeTag: ''), outbounds);
  });

  test('UDP switch maps to network, http has none', () {
    for (final t in [
      'socks',
      'shadowsocks',
      'vmess',
      'vless',
      'trojan',
      'hysteria',
      'hysteria2',
      'tuic',
      'snell',
      'cns',
    ]) {
      expect(nodeEditorFieldPaths(t), contains('udp_forward'), reason: t);
    }
    for (final t in ['http', 'anytls', 'naive', 'ssh', 'direct']) {
      expect(
        nodeEditorFieldPaths(t),
        isNot(contains('udp_forward')),
        reason: t,
      );
    }
    Map<String, dynamic> apply(Map<String, dynamic> orig, bool on) =>
        applyNodeFieldValues(
          original: orig,
          type: 'vless',
          values: {'tag': 'a', 'udp_forward': on},
        );
    expect(apply({'type': 'vless', 'tag': 'a'}, false)['network'], 'tcp');
    expect(
      apply({
        'type': 'vless',
        'tag': 'a',
        'network': 'tcp',
      }, true).containsKey('network'),
      isFalse,
    );
    expect(
      apply({
        'type': 'vless',
        'tag': 'a',
        'network': ['tcp'],
      }, true).containsKey('network'),
      isFalse,
    );
    final kept = apply({'type': 'vless', 'tag': 'a', 'network': 'udp'}, true);
    expect(kept['network'], 'udp');
    expect(kept.containsKey('udp_forward'), isFalse);
    final switched = applyNodeFieldValues(
      original: {'type': 'vless', 'tag': 'a', 'network': 'tcp'},
      type: 'http',
      values: {'tag': 'a'},
    );
    expect(switched.containsKey('network'), isFalse);
  });

  test('fields cut from schema are preserved verbatim on save', () {
    final out = applyNodeFieldValues(
      original: {
        'type': 'http',
        'tag': 'h',
        'server': 'h.example',
        'server_port': 8080,
        'netns': 'ns1',
        'tls': {
          'enabled': true,
          'cipher_suites': ['TLS_AES_128_GCM_SHA256'],
          'client_key': 'secret',
        },
      },
      type: 'http',
      values: {
        'tag': 'h',
        'server': 'h.example',
        'server_port': '8080',
        'del_host': true,
      },
    );
    expect(out['netns'], 'ns1');
    expect((out['tls'] as Map)['cipher_suites'], ['TLS_AES_128_GCM_SHA256']);
    expect((out['tls'] as Map)['client_key'], 'secret');
    expect(out['del_host'], isTrue);
  });
  test('protocol essentials are required-visible in basic section', () {
    expect(
      nodeEditorRequiredPaths('vmess'),
      containsAll(['security', 'alter_id', 'uuid', 'udp_forward']),
    );
    expect(nodeEditorRequiredPaths('shadowsocks'), contains('method'));
    expect(nodeEditorRequiredPaths('socks'), contains('version'));
    expect(nodeEditorRequiredPaths('vless'), contains('flow'));
    expect(nodeEditorRequiredPaths('shadowtls'), contains('version'));
    expect(nodeEditorRequiredPaths('snell'), containsAll(['version', 'psk']));
    expect(
      nodeEditorRequiredPaths('hysteria2'),
      containsAll(['up_mbps', 'down_mbps', 'obfs.type', 'password']),
    );
    expect(
      nodeEditorRequiredPaths('tuic'),
      containsAll(['congestion_control', 'udp_relay_mode']),
    );
    // Every required path is actually offered by the schema.
    for (final type in nodeEditorTypes) {
      final offered = {
        ...nodeEditorFieldPaths(type),
        ...nodeEditorFieldPaths(type, advanced: true),
      };
      expect(
        nodeEditorRequiredPaths(type).difference(offered),
        isEmpty,
        reason: type,
      );
    }
  });

  test('editing syncs group membership incl. rename', () {
    final outbounds = <dynamic>[
      {'type': 'vmess', 'tag': 'n1'},
      {
        'type': 'selector',
        'tag': 'g1',
        'outbounds': ['n1', 'x'],
        'default': 'n1',
      },
      {
        'type': 'urltest',
        'tag': 'g2',
        'outbounds': ['x'],
      },
      {
        'type': 'selector',
        'tag': 'g3',
        'outbounds': ['n1'],
        'custom': 1,
      },
    ];
    expect(groupMembershipOf(outbounds, 'n1'), {'g1', 'g3'});
    final synced = syncGroupMembership(
      outbounds: outbounds,
      nodeTag: 'n1',
      selectedGroupTags: {'g2', 'g3'},
    );
    expect((synced[1] as Map)['outbounds'], ['x']);
    expect((synced[1] as Map).containsKey('default'), isFalse);
    expect((synced[2] as Map)['outbounds'], ['x', 'n1']);
    expect(identical(synced[3], outbounds[3]), isTrue);
    final renamed = syncGroupMembership(
      outbounds: outbounds,
      nodeTag: 'n2',
      previousTag: 'n1',
      selectedGroupTags: {'g1'},
    );
    expect((renamed[1] as Map)['outbounds'], ['x', 'n2']);
    expect((renamed[3] as Map)['outbounds'], isEmpty);
  });
}
