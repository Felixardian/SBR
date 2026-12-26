import 'dart:convert';

import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

/// Schema-driven visual editor for outbound nodes / groups, fields
/// per official sing-box docs (1.15) + SBR extensions (cns,
/// loadbalance). Only fields a protocol actually supports are
/// shown; enums/refs are selectors, booleans switches, blank
/// optional fields are removed, unknown/hand-written fields in
/// the original object are preserved verbatim on save.

enum _Kind { text, number, boolean, select, csv, json, headers, ref, multiRef }

class _F {
  const _F(
    this.group,
    this.path,
    this.label,
    this.kind, {
    this.options = const [],
    this.secret = false,
    this.numericSelect = false,
    this.advanced = false,
    this.when,
  });
  final String group;
  final String path; // dot path, e.g. tls.reality.public_key
  final String label;
  final _Kind kind;
  final List<String> options;
  final bool secret;
  final bool numericSelect;
  final bool advanced;
  final bool Function(Map<String, dynamic> draft)? when;
}

_F _t(
  String g,
  String p,
  String l, {
  bool secret = false,
  bool adv = false,
  bool Function(Map<String, dynamic>)? when,
}) => _F(g, p, l, _Kind.text, secret: secret, advanced: adv, when: when);
_F _n(
  String g,
  String p,
  String l, {
  bool adv = false,
  bool Function(Map<String, dynamic>)? when,
}) => _F(g, p, l, _Kind.number, advanced: adv, when: when);
_F _b(
  String g,
  String p,
  String l, {
  bool adv = false,
  bool Function(Map<String, dynamic>)? when,
}) => _F(g, p, l, _Kind.boolean, advanced: adv, when: when);
_F _s(
  String g,
  String p,
  String l,
  List<String> o, {
  bool numeric = false,
  bool adv = false,
  bool Function(Map<String, dynamic>)? when,
}) => _F(
  g,
  p,
  l,
  _Kind.select,
  options: o,
  numericSelect: numeric,
  advanced: adv,
  when: when,
);
_F _c(
  String g,
  String p,
  String l, {
  bool adv = false,
  bool Function(Map<String, dynamic>)? when,
}) => _F(g, p, l, _Kind.csv, advanced: adv, when: when);
_F _j(
  String g,
  String p,
  String l, {
  bool adv = false,
  bool Function(Map<String, dynamic>)? when,
}) => _F(g, p, l, _Kind.json, advanced: adv, when: when);

const _basic = '基础信息';
const _auth = '认证';
const _opt = '选项';
const _tlsG = 'TLS';
const _trG = '传输 transport';
const _muxG = '多路复用 multiplex';
const _dialG = '拨号 dial';
const _quicG = 'QUIC / HTTP2';

bool _tlsOn(Map<String, dynamic> d) =>
    d['tls'] is Map && (d['tls'] as Map)['enabled'] == true;
bool _muxOn(Map<String, dynamic> d) =>
    d['multiplex'] is Map && (d['multiplex'] as Map)['enabled'] == true;
String _trType(Map<String, dynamic> d) => d['transport'] is Map
    ? ((d['transport'] as Map)['type']?.toString() ?? '')
    : '';

List<_F> _serverFields() => [
  _t(_basic, 'server', '服务器'),
  _n(_basic, 'server_port', '端口'),
];

List<_F> _networkField() => [
  _s(_opt, 'network', '网络 network', const ['', 'tcp', 'udp']),
];

List<_F> _dialFields() => [
  const _F(_dialG, 'detour', '前置代理 detour', _Kind.ref),
  const _F(_dialG, 'domain_resolver', '域名解析器', _Kind.ref),
  _t(_dialG, 'connect_timeout', '连接超时'),
  _s(_dialG, 'network_strategy', '网络策略', const [
    '',
    'default',
    'hybrid',
    'fallback',
  ]),
  _c(_dialG, 'network_type', '网络类型（逗号分隔 wifi/cellular/ethernet/other）'),
  _t(_dialG, 'bind_interface', '绑定网卡', adv: true),
  _t(_dialG, 'inet4_bind_address', '绑定 IPv4 源地址', adv: true),
  _t(_dialG, 'inet6_bind_address', '绑定 IPv6 源地址', adv: true),
  _b(_dialG, 'bind_address_no_port', '绑定地址不预留端口', adv: true),
  _t(_dialG, 'routing_mark', '路由标记 routing_mark', adv: true),
  _b(_dialG, 'reuse_addr', '复用监听地址 reuse_addr', adv: true),
  _t(_dialG, 'netns', '网络命名空间 netns', adv: true),
  _b(_dialG, 'tcp_fast_open', 'TCP Fast Open', adv: true),
  _b(_dialG, 'tcp_multi_path', '多路径 TCP', adv: true),
  _b(_dialG, 'disable_tcp_keep_alive', '禁用 TCP keep-alive', adv: true),
  _t(_dialG, 'tcp_keep_alive', 'keep-alive 周期', adv: true),
  _t(_dialG, 'tcp_keep_alive_interval', 'keep-alive 间隔', adv: true),
  _b(_dialG, 'udp_fragment', 'UDP 分片', adv: true),
  _c(_dialG, 'fallback_network_type', '回退网络类型（逗号分隔）', adv: true),
  _t(_dialG, 'fallback_delay', '回退等待 fallback_delay', adv: true),
  _s(_dialG, 'domain_strategy', '域名策略（已弃用）', const [
    '',
    'prefer_ipv4',
    'prefer_ipv6',
    'ipv4_only',
    'ipv6_only',
  ], adv: true),
];

/// TLS fields per protocol family: REALITY only vless/trojan,
/// uTLS/fragment/spoof/kernel-TLS are TCP-TLS only (not QUIC
/// hy/hy2/tuic, not naive), shadowtls has no insecure/reality.
/// Common fields first; the rest are advanced (folded in picker).
List<_F> _tlsFields({String family = 'tcp'}) {
  if (family == 'naive') {
    return [
      _b(_tlsG, 'tls.enabled', 'TLS'),
      _t(_tlsG, 'tls.server_name', 'SNI server_name', when: _tlsOn),
      _c(
        _tlsG,
        'tls.certificate',
        '证书 certificate（逗号分隔 PEM）',
        adv: true,
        when: _tlsOn,
      ),
      _t(_tlsG, 'tls.certificate_path', '证书路径', adv: true, when: _tlsOn),
      _b(_tlsG, 'tls.ech.enabled', 'ECH', adv: true, when: _tlsOn),
      _c(_tlsG, 'tls.ech.config', 'ECH 配置（逗号分隔）', adv: true, when: _tlsOn),
      _t(_tlsG, 'tls.ech.config_path', 'ECH 配置路径', adv: true, when: _tlsOn),
      _t(
        _tlsG,
        'tls.ech.query_server_name',
        'ECH 查询域名',
        adv: true,
        when: _tlsOn,
      ),
    ];
  }
  final quic = family == 'quic';
  final shadow = family == 'shadowtls';
  final reality = family == 'reality';
  return [
    _b(_tlsG, 'tls.enabled', 'TLS'),
    _t(_tlsG, 'tls.server_name', 'SNI server_name', when: _tlsOn),
    if (!shadow) _b(_tlsG, 'tls.insecure', '跳过证书验证 insecure', when: _tlsOn),
    _c(_tlsG, 'tls.alpn', 'ALPN（逗号分隔）', when: _tlsOn),
    if (!quic) ...[
      _b(_tlsG, 'tls.utls.enabled', 'uTLS 指纹', when: _tlsOn),
      _s(_tlsG, 'tls.utls.fingerprint', 'uTLS 指纹类型', const [
        '',
        'chrome',
        'firefox',
        'edge',
        'safari',
        '360',
        'qq',
        'ios',
        'android',
        'random',
        'randomized',
      ], when: _tlsOn),
    ],
    if (reality) ...[
      _b(_tlsG, 'tls.reality.enabled', 'REALITY', when: _tlsOn),
      _t(_tlsG, 'tls.reality.public_key', 'REALITY 公钥', when: _tlsOn),
      _t(_tlsG, 'tls.reality.short_id', 'REALITY short_id', when: _tlsOn),
    ],
    // Advanced (folded).
    if (!quic)
      _s(
        _tlsG,
        'tls.engine',
        '引擎 engine',
        const ['', 'go', 'apple', 'windows'],
        adv: true,
        when: _tlsOn,
      ),
    if (!quic && !shadow)
      _b(_tlsG, 'tls.disable_sni', '不发送 SNI', adv: true, when: _tlsOn),
    // TLS 1.0/1.1 were removed from the kernel (explicit start
    // error); only offer 1.2/1.3. An existing 1.0/1.1 value is
    // shown as-is with a warning, never silently rewritten.
    _s(
      _tlsG,
      'tls.min_version',
      '最低版本',
      const ['', '1.2', '1.3'],
      adv: true,
      when: _tlsOn,
    ),
    _s(
      _tlsG,
      'tls.max_version',
      '最高版本',
      const ['', '1.2', '1.3'],
      adv: true,
      when: _tlsOn,
    ),
    if (!quic) ...[
      _c(_tlsG, 'tls.cipher_suites', '密码套件（逗号分隔）', adv: true, when: _tlsOn),
      _c(
        _tlsG,
        'tls.curve_preferences',
        '曲线（逗号分隔 P256/P384/P521/X25519/X25519MLKEM768）',
        adv: true,
        when: _tlsOn,
      ),
    ],
    _c(
      _tlsG,
      'tls.certificate',
      '证书 certificate（逗号分隔 PEM）',
      adv: true,
      when: _tlsOn,
    ),
    _t(_tlsG, 'tls.certificate_path', '证书路径', adv: true, when: _tlsOn),
    _t(
      _tlsG,
      'tls.certificate_sha256',
      '证书 SHA256 固定',
      adv: true,
      when: _tlsOn,
    ),
    _t(
      _tlsG,
      'tls.certificate_public_key_sha256',
      '公钥 SHA256 固定',
      adv: true,
      when: _tlsOn,
    ),
    if (!shadow) ...[
      _c(
        _tlsG,
        'tls.client_certificate',
        '客户端证书（逗号分隔 PEM）',
        adv: true,
        when: _tlsOn,
      ),
      _t(
        _tlsG,
        'tls.client_certificate_path',
        '客户端证书路径',
        adv: true,
        when: _tlsOn,
      ),
      _t(
        _tlsG,
        'tls.client_key',
        '客户端私钥',
        secret: true,
        adv: true,
        when: _tlsOn,
      ),
      _t(_tlsG, 'tls.client_key_path', '客户端私钥路径', adv: true, when: _tlsOn),
    ],
    if (!quic) ...[
      _s(
        _tlsG,
        'tls.fragment',
        '握手分片 fragment',
        const ['', 'segment', 'disorder', 'record'],
        adv: true,
        when: _tlsOn,
      ),
      _t(
        _tlsG,
        'tls.fragment_fallback_delay',
        '分片段间延迟',
        adv: true,
        when: _tlsOn,
      ),
      _t(_tlsG, 'tls.spoof', 'SNI 伪造 spoof', adv: true, when: _tlsOn),
      _s(
        _tlsG,
        'tls.spoof_method',
        '伪造方式',
        const [
          '',
          'wrong-sequence',
          'wrong-checksum',
          'wrong-ack',
          'wrong-md5',
          'wrong-timestamp',
        ],
        adv: true,
        when: _tlsOn,
      ),
      _b(_tlsG, 'tls.kernel_tx', '内核 TLS 发送', adv: true, when: _tlsOn),
      _b(_tlsG, 'tls.kernel_rx', '内核 TLS 接收', adv: true, when: _tlsOn),
    ],
    _t(_tlsG, 'tls.handshake_timeout', '握手超时', adv: true, when: _tlsOn),
    _b(_tlsG, 'tls.ech.enabled', 'ECH', adv: true, when: _tlsOn),
    _c(_tlsG, 'tls.ech.config', 'ECH 配置（逗号分隔）', adv: true, when: _tlsOn),
    _t(_tlsG, 'tls.ech.config_path', 'ECH 配置路径', adv: true, when: _tlsOn),
    _t(_tlsG, 'tls.ech.query_server_name', 'ECH 查询域名', adv: true, when: _tlsOn),
  ];
}

List<_F> _transportFields() => [
  _s(_trG, 'transport.type', '传输类型', const [
    '',
    'http',
    'ws',
    'quic',
    'grpc',
    'httpupgrade',
  ]),
  _c(
    _trG,
    'transport.host',
    'Host（http 逗号分隔）',
    when: (d) => const {'http', 'httpupgrade'}.contains(_trType(d)),
  ),
  _t(
    _trG,
    'transport.path',
    '路径 path',
    when: (d) => const {'http', 'ws', 'httpupgrade'}.contains(_trType(d)),
  ),
  _t(
    _trG,
    'transport.method',
    '方法 method',
    adv: true,
    when: (d) => _trType(d) == 'http',
  ),
  _F(
    _trG,
    'transport.headers',
    '请求头 headers（每行 键: 值）',
    _Kind.headers,
    when: (d) => const {'http', 'ws', 'httpupgrade'}.contains(_trType(d)),
  ),
  _t(
    _trG,
    'transport.idle_timeout',
    '空闲超时',
    adv: true,
    when: (d) => const {'http', 'grpc'}.contains(_trType(d)),
  ),
  _t(
    _trG,
    'transport.ping_timeout',
    'Ping 超时',
    adv: true,
    when: (d) => const {'http', 'grpc'}.contains(_trType(d)),
  ),
  _n(
    _trG,
    'transport.max_early_data',
    '最大 early data',
    adv: true,
    when: (d) => _trType(d) == 'ws',
  ),
  _t(
    _trG,
    'transport.early_data_header_name',
    'early data 头名',
    adv: true,
    when: (d) => _trType(d) == 'ws',
  ),
  _t(
    _trG,
    'transport.service_name',
    'gRPC service_name',
    when: (d) => _trType(d) == 'grpc',
  ),
  _b(
    _trG,
    'transport.permit_without_stream',
    '无流时 ping',
    adv: true,
    when: (d) => _trType(d) == 'grpc',
  ),
];

List<_F> _muxFields() => [
  _b(_muxG, 'multiplex.enabled', '多路复用'),
  _s(_muxG, 'multiplex.protocol', '协议', const [
    '',
    'smux',
    'yamux',
    'h2mux',
  ], when: _muxOn),
  _n(_muxG, 'multiplex.max_connections', '最大连接数', adv: true, when: _muxOn),
  _n(_muxG, 'multiplex.min_streams', '最小流数', adv: true, when: _muxOn),
  _n(_muxG, 'multiplex.max_streams', '最大流数', when: _muxOn),
  _b(_muxG, 'multiplex.padding', '填充 padding', adv: true, when: _muxOn),
  _j(_muxG, 'multiplex.brutal', 'TCP Brutal（JSON）', adv: true, when: _muxOn),
];

List<_F> _quicFields() => [
  _n(_quicG, 'stream_receive_window', '流接收窗口', adv: true),
  _n(_quicG, 'connection_receive_window', '连接接收窗口', adv: true),
  _n(_quicG, 'max_concurrent_streams', '最大并发流', adv: true),
  _t(_quicG, 'idle_timeout', 'QUIC/HTTP2 空闲超时', adv: true),
  _t(_quicG, 'keep_alive_period', 'QUIC/HTTP2 keep-alive 周期', adv: true),
  _n(_quicG, 'initial_packet_size', 'QUIC 初始包大小', adv: true),
  _b(_quicG, 'disable_path_mtu_discovery', '禁用路径 MTU 发现', adv: true),
];

List<_F> _udpOverTcp() => [
  _b(_opt, 'udp_over_tcp.enabled', 'UDP over TCP'),
  _s(_opt, 'udp_over_tcp.version', 'UoT 版本', const [
    '',
    '1',
    '2',
  ], numeric: true),
];

/// Node types offered when creating a node. Only types the
/// kernel actually runs on Android: `dns`/`wireguard` outbounds
/// were removed in sing-box 1.13 (kernel errors explicitly, use
/// rule actions / a WireGuard endpoint), `bridge` has no Android
/// backend (explicit start error), and `shadowsocksr` was
/// removed in sing-box 1.6 — none of them are offered for new
/// nodes. `pass` (kernel: type+tag only) is offered.
const nodeEditorTypes = [
  'socks',
  'http',
  'shadowsocks',
  'vmess',
  'vless',
  'trojan',
  'anytls',
  'hysteria2',
  'hysteria',
  'tuic',
  'naive',
  'shadowtls',
  'snell',
  'cns',
  'ssh',
  'tor',
  'tailcat',
  'direct',
  'block',
  'pass',
];
const groupEditorTypes = ['selector', 'urltest', 'loadbalance'];

/// Removed/unsupported outbound types that may still exist in a
/// hand-written config. Their schemas stay so existing entries
/// remain viewable/editable (with a warning banner), but they
/// are not offered for new nodes.
const legacyNodeEditorTypes = ['dns', 'wireguard', 'bridge'];

const _legacyTypeWarnings = {
  'dns': 'dns 出站已在 sing-box 1.13 移除，内核启动会报错；请改用路由规则 action，或删除此节点。',
  'wireguard':
      'wireguard 出站已在 sing-box 1.13 移除，内核启动会报错；请改用 WireGuard endpoint（高级设置 → endpoints）。',
  'bridge': 'bridge 出站在 Android 没有后端，内核启动会报错；请删除此节点或改用其他类型。',
};

bool _isKnownNodeType(String type) =>
    nodeEditorTypes.contains(type) ||
    groupEditorTypes.contains(type) ||
    legacyNodeEditorTypes.contains(type);

/// A proxy group a newly added node can join.
class NodeGroupOption {
  const NodeGroupOption({required this.tag, required this.type});
  final String tag;
  final String type;
}

/// Editor result: the node/group object plus, for the add-node
/// flow, the proxy groups the user explicitly checked to join.
/// Nothing is checked by default; unchecked groups are never
/// modified by [applyGroupMembership].
class NodeEditorResult {
  const NodeEditorResult({required this.node, this.joinGroups = const {}});
  final Map<String, dynamic> node;
  final Set<String> joinGroups;
}

/// Proxy groups present in [outbounds] (selector/urltest/
/// loadbalance with a tag), in config order, first tag wins.
List<NodeGroupOption> nodeGroupOptions(List<dynamic> outbounds) {
  final seen = <String>{};
  return [
    for (final entry in outbounds)
      if (entry is Map &&
          groupEditorTypes.contains(entry['type']) &&
          entry['tag'] is String &&
          (entry['tag'] as String).isNotEmpty &&
          seen.add(entry['tag'] as String))
        NodeGroupOption(
          tag: entry['tag'] as String,
          type: entry['type'] as String,
        ),
  ];
}

/// Append [nodeTag] to the `outbounds` of exactly the groups in
/// [selectedGroupTags]. Unchecked groups, non-group entries and
/// unknown fields are returned untouched (same objects); a
/// checked group keeps every other key verbatim. Already-member
/// tags are not duplicated; a non-list `outbounds` is left as-is
/// rather than destroyed.
List<dynamic> applyGroupMembership({
  required List<dynamic> outbounds,
  required String nodeTag,
  required Set<String> selectedGroupTags,
}) {
  if (nodeTag.isEmpty || selectedGroupTags.isEmpty) {
    return List<dynamic>.of(outbounds);
  }
  return [
    for (final entry in outbounds)
      if (entry is Map &&
          groupEditorTypes.contains(entry['type']) &&
          entry['tag'] is String &&
          entry['tag'] != nodeTag &&
          selectedGroupTags.contains(entry['tag']))
        _withMember(entry, nodeTag)
      else
        entry,
  ];
}

/// Tags of proxy groups whose member list (or selector
/// `default`) references [nodeTag], in config order.
List<String> groupsReferencingNode(List<dynamic> outbounds, String nodeTag) {
  if (nodeTag.isEmpty) return const [];
  return [
    for (final entry in outbounds)
      if (entry is Map &&
          groupEditorTypes.contains(entry['type']) &&
          entry['tag'] is String &&
          entry['tag'] != nodeTag &&
          ((entry['outbounds'] is List &&
                  (entry['outbounds'] as List).contains(nodeTag)) ||
              entry['default'] == nodeTag))
        entry['tag'] as String,
  ];
}

/// Remove [nodeTag] from every proxy group's member list and
/// clear a selector `default` pointing at it, so deleting a
/// node cannot leave dangling references that fail validation
/// ("selector member references unknown outbound"). Groups
/// that do not reference the node, non-group entries and
/// unknown fields are returned untouched (same objects); a
/// non-list `outbounds` is left as-is rather than destroyed.
List<dynamic> removeNodeFromGroups({
  required List<dynamic> outbounds,
  required String nodeTag,
}) {
  if (nodeTag.isEmpty) return List<dynamic>.of(outbounds);
  return [
    for (final entry in outbounds)
      if (entry is Map &&
          groupEditorTypes.contains(entry['type']) &&
          entry['tag'] != nodeTag)
        _withoutMember(entry, nodeTag)
      else
        entry,
  ];
}

Object _withoutMember(Map<dynamic, dynamic> group, String nodeTag) {
  final members = group['outbounds'];
  final hasMember = members is List && members.contains(nodeTag);
  final hasDefault = group['default'] == nodeTag;
  if (!hasMember && !hasDefault) return group;
  final next = {...group};
  if (hasMember) {
    next['outbounds'] = [
      for (final member in members)
        if (member != nodeTag) member,
    ];
  }
  if (hasDefault) next.remove('default');
  return next;
}

Object _withMember(Map<dynamic, dynamic> group, String nodeTag) {
  final members = group['outbounds'];
  if (members == null) {
    return {
      ...group,
      'outbounds': [nodeTag],
    };
  }
  if (members is! List || members.contains(nodeTag)) return group;
  return {
    ...group,
    'outbounds': [...members, nodeTag],
  };
}

List<_F> _schemaFor(String type) {
  final base = [_t(_basic, 'tag', '名称')];
  switch (type) {
    case 'direct':
      return [
        ...base,
        _t(_opt, 'override_address', '覆盖目标地址'),
        _n(_opt, 'override_port', '覆盖目标端口'),
        _n(_opt, 'proxy_protocol', 'PROXY protocol 版本', adv: true),
        ..._dialFields(),
      ];
    case 'bridge':
      return [
        ...base,
        _t(_opt, 'interface', '出站网卡 interface'),
        _t(_opt, 'bridge_name', '桥接名 bridge_name'),
        _n(_opt, 'iproute2_table_index', 'iproute2 表索引'),
        _n(_opt, 'iproute2_rule_index', 'iproute2 规则索引'),
        const _F(_dialG, 'domain_resolver', '域名解析器', _Kind.ref),
      ];
    case 'block':
    case 'pass':
    case 'dns':
      // Kernel accepts only type+tag for block/pass.
      return base;
    case 'selector':
      return [
        ...base,
        const _F(_opt, 'outbounds', '成员 outbounds', _Kind.multiRef),
        const _F(_opt, 'default', '默认选中 default', _Kind.ref),
        _b(_opt, 'interrupt_exist_connections', '切换中断已有连接'),
      ];
    case 'urltest':
      return [
        ...base,
        const _F(_opt, 'outbounds', '成员 outbounds', _Kind.multiRef),
        _t(_opt, 'url', '测试 URL'),
        _t(_opt, 'interval', '测试间隔 interval'),
        _n(_opt, 'tolerance', '容差 tolerance（毫秒）'),
        _t(_opt, 'idle_timeout', '空闲超时 idle_timeout', adv: true),
        _b(_opt, 'interrupt_exist_connections', '切换中断已有连接'),
      ];
    case 'loadbalance':
      return [
        ...base,
        const _F(_opt, 'outbounds', '成员 outbounds', _Kind.multiRef),
        _t(_opt, 'url', '测试 URL'),
        _t(_opt, 'interval', '测试间隔 interval'),
        _t(_opt, 'idle_timeout', '空闲超时 idle_timeout', adv: true),
        _t(_opt, 'ttl', 'TTL', adv: true),
        _t(_opt, 'strategy', '策略 strategy', adv: true),
      ];
    case 'socks':
      return [
        ...base,
        ..._serverFields(),
        _s(_opt, 'version', '版本', const ['', '4', '4a', '5']),
        _t(_auth, 'username', '用户名'),
        _t(_auth, 'password', '密码', secret: true),
        ..._networkField(),
        ..._udpOverTcp(),
        ..._dialFields(),
      ];
    case 'http':
      return [
        ...base,
        ..._serverFields(),
        _t(_auth, 'username', '用户名'),
        _t(_auth, 'password', '密码', secret: true),
        _s(_opt, 'version', 'HTTP 版本', const [
          '',
          '1',
          '2',
          '3',
        ], numeric: true),
        _t(_opt, 'path', '路径 path（仅 v1）'),
        _t(_opt, 'headers.Host', 'Host（单独显示）'),
        const _F(
          _opt,
          'headers',
          '请求头 headers（每行 键: 值，Host 除外）',
          _Kind.headers,
        ),
        _b(_opt, 'disable_version_fallback', '禁用版本回退', adv: true),
        _t(_opt, 'connection_rotation_interval', '连接轮换间隔', adv: true),
        _s(_opt, 'h3_congestion_control', 'HTTP/3 拥塞控制', const [
          '',
          'bbr',
          'bbr2',
          'cubic',
          'reno',
        ], adv: true),
        _b(_opt, 'udp_fast_open', 'UDP Fast Open', adv: true),
        ..._tlsFields(),
        ..._quicFields(),
        ..._dialFields(),
      ];
    case 'shadowsocks':
      return [
        ...base,
        ..._serverFields(),
        _s(_auth, 'method', '加密方法', const [
          '',
          'none',
          'aes-128-gcm',
          'aes-192-gcm',
          'aes-256-gcm',
          'chacha20-ietf-poly1305',
          'xchacha20-ietf-poly1305',
          '2022-blake3-aes-128-gcm',
          '2022-blake3-aes-256-gcm',
          '2022-blake3-chacha20-poly1305',
        ]),
        _t(_auth, 'password', '密码', secret: true),
        _s(_opt, 'plugin', '插件 plugin', const [
          '',
          'obfs-local',
          'v2ray-plugin',
        ]),
        _t(_opt, 'plugin_opts', '插件参数 plugin_opts'),
        ..._networkField(),
        ..._udpOverTcp(),
        ..._muxFields(),
        ..._dialFields(),
      ];
    case 'vmess':
      return [
        ...base,
        ..._serverFields(),
        _t(_auth, 'uuid', 'UUID'),
        _s(_auth, 'security', '加密 security', const [
          '',
          'auto',
          'none',
          'zero',
          'aes-128-gcm',
          'chacha20-poly1305',
          'aes-128-ctr',
        ]),
        _n(_auth, 'alter_id', 'Alter ID'),
        _b(_opt, 'global_padding', '全局填充 global_padding', adv: true),
        _b(
          _opt,
          'authenticated_length',
          '长度加密 authenticated_length',
          adv: true,
        ),
        ..._networkField(),
        _s(_opt, 'packet_encoding', 'UDP 编码 packet_encoding', const [
          '',
          'packetaddr',
          'xudp',
        ]),
        ..._tlsFields(),
        ..._transportFields(),
        ..._muxFields(),
        ..._dialFields(),
      ];
    case 'vless':
      return [
        ...base,
        ..._serverFields(),
        _t(_auth, 'uuid', 'UUID'),
        _s(_auth, 'flow', 'Flow', const ['', 'xtls-rprx-vision']),
        _t(_auth, 'encryption', 'Encryption（扩展）'),
        ..._networkField(),
        _s(_opt, 'packet_encoding', 'UDP 编码 packet_encoding', const [
          '',
          'packetaddr',
          'xudp',
        ]),
        ..._tlsFields(family: 'reality'),
        ..._transportFields(),
        ..._muxFields(),
        ..._dialFields(),
      ];
    case 'trojan':
      return [
        ...base,
        ..._serverFields(),
        _t(_auth, 'password', '密码', secret: true),
        ..._networkField(),
        ..._tlsFields(family: 'reality'),
        ..._transportFields(),
        ..._muxFields(),
        ..._dialFields(),
      ];
    case 'anytls':
      return [
        ...base,
        ..._serverFields(),
        _t(_auth, 'password', '密码', secret: true),
        _t(_opt, 'idle_session_check_interval', '空闲会话检查间隔', adv: true),
        _t(_opt, 'idle_session_timeout', '空闲会话超时', adv: true),
        _n(_opt, 'min_idle_session', '最小空闲会话数', adv: true),
        _b(_opt, 'disable_reuse', '禁用会话复用', adv: true),
        _t(_opt, 'client_metadata', '客户端元数据 client_metadata', adv: true),
        ..._tlsFields(),
        ..._dialFields(),
      ];
    case 'shadowtls':
      return [
        ...base,
        ..._serverFields(),
        _s(_opt, 'version', '版本', const ['', '1', '2', '3'], numeric: true),
        _t(_auth, 'password', '密码（v2/v3）', secret: true),
        ..._tlsFields(family: 'shadowtls'),
        ..._dialFields(),
      ];
    case 'snell':
      bool v4(Map<String, dynamic> d) => d['version']?.toString() == '4';
      bool v6(Map<String, dynamic> d) => d['version']?.toString() == '6';
      return [
        ...base,
        ..._serverFields(),
        _s(_opt, 'version', '版本', const ['4', '6'], numeric: true),
        _t(_auth, 'psk', 'PSK', secret: true),
        _t(_auth, 'userkey', 'Userkey', secret: true),
        _b(_opt, 'reuse', '连接复用 reuse'),
        ..._networkField(),
        _s(_opt, 'obfs_mode', '混淆 obfs_mode（v4）', const [
          '',
          'none',
          'http',
        ], when: v4),
        _t(_opt, 'obfs_host', '混淆 Host（v4）', when: v4),
        _s(_opt, 'mode', '模式 mode（v6）', const [
          '',
          'default',
          'unshaped',
          'unsafe-raw',
        ], when: v6),
        _b(_opt, 'quic_proxy_mode', 'QUIC 代理模式', adv: true),
        ..._dialFields(),
      ];
    case 'naive':
      return [
        ...base,
        ..._serverFields(),
        _t(_auth, 'username', '用户名'),
        _t(_auth, 'password', '密码', secret: true),
        _n(_opt, 'insecure_concurrency', '并发隧道数'),
        const _F(_opt, 'extra_headers', '额外请求头（每行 键: 值）', _Kind.headers),
        _n(_opt, 'stream_receive_window', '流接收窗口'),
        _n(_opt, 'connection_receive_window', '连接接收窗口'),
        _t(_opt, 'connection_rotation_interval', '连接轮换间隔', adv: true),
        ..._udpOverTcp(),
        _b(_opt, 'quic', '使用 QUIC'),
        _s(_opt, 'quic_congestion_control', 'QUIC 拥塞控制', const [
          '',
          'bbr',
          'bbr2',
          'cubic',
          'reno',
        ]),
        _n(_opt, 'quic_session_receive_window', 'QUIC 会话窗口（已弃用）', adv: true),
        ..._tlsFields(family: 'naive'),
        ..._dialFields(),
      ];
    case 'hysteria':
      return [
        ...base,
        ..._serverFields(),
        _c(_opt, 'server_ports', '端口范围 server_ports（逗号分隔）'),
        _t(_opt, 'hop_interval', '端口跳跃间隔'),
        _t(_opt, 'up', '上行带宽 up（如 100 Mbps）'),
        _t(_opt, 'down', '下行带宽 down'),
        _n(_opt, 'up_mbps', '上行 Mbps'),
        _n(_opt, 'down_mbps', '下行 Mbps'),
        _t(_auth, 'obfs', '混淆密码 obfs', secret: true),
        _t(_auth, 'auth', '认证 auth（base64）', secret: true),
        _t(_auth, 'auth_str', '认证 auth_str', secret: true),
        ..._networkField(),
        _n(_opt, 'recv_window_conn', 'recv_window_conn（已弃用）', adv: true),
        _n(_opt, 'recv_window', 'recv_window（已弃用）', adv: true),
        _b(_opt, 'disable_mtu_discovery', '禁用 MTU 发现（已弃用）', adv: true),
        ..._tlsFields(family: 'quic'),
        ..._quicFields(),
        ..._dialFields(),
      ];
    case 'hysteria2':
      return [
        ...base,
        ..._serverFields(),
        _c(_opt, 'server_ports', '端口范围 server_ports（逗号分隔）'),
        _t(_opt, 'hop_interval', '端口跳跃间隔'),
        _t(_opt, 'hop_interval_max', '跳跃间隔上限'),
        _n(_opt, 'up_mbps', '上行 Mbps（空=BBR）'),
        _n(_opt, 'down_mbps', '下行 Mbps'),
        _t(_auth, 'password', '密码', secret: true),
        _s(_opt, 'obfs.type', '混淆类型 obfs.type', const [
          '',
          'salamander',
          'gecko',
        ]),
        _t(_opt, 'obfs.password', '混淆密码', secret: true),
        _n(
          _opt,
          'obfs.min_packet_size',
          'gecko 最小包',
          when: (d) =>
              d['obfs'] is Map && (d['obfs'] as Map)['type'] == 'gecko',
        ),
        _n(
          _opt,
          'obfs.max_packet_size',
          'gecko 最大包',
          when: (d) =>
              d['obfs'] is Map && (d['obfs'] as Map)['type'] == 'gecko',
        ),
        ..._networkField(),
        _s(_opt, 'bbr_profile', 'BBR 配置 bbr_profile', const [
          '',
          'conservative',
          'standard',
          'aggressive',
        ]),
        _b(_opt, 'brutal_debug', 'Brutal 调试日志', adv: true),
        _b(_opt, 'disable_chrome_parrot', '禁用 Chrome 指纹模仿', adv: true),
        _t(_opt, 'realm.server_url', 'Realm 服务 URL', adv: true),
        _t(_opt, 'realm.token', 'Realm token', secret: true, adv: true),
        _t(_opt, 'realm.realm_id', 'Realm ID', adv: true),
        _c(_opt, 'realm.stun_servers', 'Realm STUN（逗号分隔）', adv: true),
        _s(
          _opt,
          'realm.ip_version',
          'Realm IP 版本',
          const ['', '4', '6'],
          numeric: true,
          adv: true,
        ),
        _b(_opt, 'realm.port_mapping.enabled', 'Realm 端口映射', adv: true),
        _t(_opt, 'realm.port_mapping.timeout', '端口映射超时', adv: true),
        _t(_opt, 'realm.port_mapping.lifetime', '端口映射租约', adv: true),
        _j(_opt, 'realm.http_client', 'Realm HTTP 客户端（JSON）', adv: true),
        ..._tlsFields(family: 'quic'),
        ..._quicFields(),
        ..._dialFields(),
      ];
    case 'tuic':
      return [
        ...base,
        ..._serverFields(),
        _t(_auth, 'uuid', 'UUID'),
        _t(_auth, 'password', '密码', secret: true),
        _s(_opt, 'congestion_control', '拥塞控制', const [
          '',
          'cubic',
          'new_reno',
          'bbr',
        ]),
        _s(_opt, 'udp_relay_mode', 'UDP 中继模式', const ['', 'native', 'quic']),
        _b(_opt, 'udp_over_stream', 'UDP over stream'),
        _b(_opt, 'zero_rtt_handshake', '0-RTT 握手'),
        _t(_opt, 'heartbeat', '心跳 heartbeat'),
        ..._networkField(),
        ..._tlsFields(family: 'quic'),
        ..._quicFields(),
        ..._dialFields(),
      ];
    case 'tor':
      return [
        ...base,
        _t(_opt, 'executable_path', 'Tor 可执行文件路径'),
        _c(_opt, 'extra_args', '额外参数（逗号分隔）', adv: true),
        _t(_opt, 'data_directory', '数据目录'),
        _j(_opt, 'torrc', 'torrc（JSON 对象）', adv: true),
        ..._dialFields(),
      ];
    case 'ssh':
      return [
        ...base,
        ..._serverFields(),
        _t(_auth, 'user', '用户 user'),
        _t(_auth, 'password', '密码', secret: true),
        _t(_auth, 'private_key', '私钥', secret: true),
        _t(_auth, 'private_key_path', '私钥路径'),
        _t(_auth, 'private_key_passphrase', '私钥口令', secret: true),
        _c(_opt, 'host_key', '主机密钥（逗号分隔）'),
        _c(_opt, 'host_key_algorithms', '主机密钥算法（逗号分隔）'),
        _t(_opt, 'client_version', '客户端版本', adv: true),
        _c(_opt, 'cipher', '加密算法 cipher（逗号分隔）', adv: true),
        _c(_opt, 'mac', 'MAC（逗号分隔）', adv: true),
        _c(_opt, 'kex_algorithm', '密钥交换算法（逗号分隔）', adv: true),
        ..._dialFields(),
      ];
    case 'tailcat':
      return [
        ...base,
        _t(_auth, 'private_key', '私钥', secret: true),
        _t(_auth, 'server_public_key', '服务器公钥'),
        _t(_auth, 'server_disco_key', '服务器 disco 公钥'),
        _t(_auth, 'pre_shared_key', '预共享密钥', secret: true),
        _t(_opt, 'derp_map_url', 'DERP map URL', adv: true),
        _n(_opt, 'derp_region', 'DERP 区域 ID', adv: true),
        _j(_opt, 'derp_servers', 'DERP 服务器（JSON 数组，含 tls）', adv: true),
        _j(_opt, 'http_client', 'HTTP 客户端（JSON）', adv: true),
        ..._dialFields(),
      ];
    case 'cns':
      return [
        ...base,
        ..._serverFields(),
        _t(_auth, 'key', 'Key（默认 Meng）'),
        _t(_auth, 'password', '密码', secret: true),
        _t(_opt, 'flag', 'Flag（默认 httpUDP）'),
        _t(_opt, 'headers.Host', 'Host（单独显示）'),
        const _F(
          _opt,
          'headers',
          '请求头 headers（每行 键: 值，Host 除外）',
          _Kind.headers,
        ),
        ..._networkField(),
        ..._dialFields(),
      ];
    case 'wireguard':
      // Deprecated outbound form; endpoint editing lives in the
      // endpoints section. Keep existing configs editable.
      return [
        ...base,
        ..._serverFields(),
        _t(_auth, 'private_key', '私钥', secret: true),
        _t(_auth, 'peer_public_key', '对端公钥'),
        _t(_auth, 'pre_shared_key', '预共享密钥', secret: true),
        _c(_opt, 'local_address', '本地地址（逗号分隔）'),
        _n(_opt, 'mtu', 'MTU'),
        _c(_opt, 'reserved', 'Reserved（逗号分隔数字）', adv: true),
      ];
    default:
      // Unknown type: no visual fields beyond the tag. The
      // original type and every other field are preserved
      // verbatim on save; deep editing goes through raw JSON.
      return base;
  }
}

/// Field paths offered for [type] (test-visible): common vs
/// advanced (folded in the picker). Unsupported fields for a
/// protocol are absent from both.
List<String> nodeEditorFieldPaths(String type, {bool advanced = false}) =>
    _schemaFor(
      type,
    ).where((f) => f.advanced == advanced).map((f) => f.path).toList();

/// Select options offered for [path] in [type]'s schema
/// (test-visible), empty when the field is not a select.
List<String> nodeEditorFieldOptions(String type, String path) {
  for (final f in _schemaFor(type)) {
    if (f.path == path) return f.options;
  }
  return const [];
}

Object? _getPath(Map<String, dynamic> map, String path) {
  Object? current = map;
  for (final part in path.split('.')) {
    if (current is Map && current.containsKey(part)) {
      current = current[part];
    } else {
      return null;
    }
  }
  return current;
}

bool _hasPath(Map<String, dynamic> map, String path) {
  Object? current = map;
  for (final part in path.split('.')) {
    if (current is Map && current.containsKey(part)) {
      current = current[part];
    } else {
      return false;
    }
  }
  return true;
}

void _setPath(Map<String, dynamic> map, String path, Object? value) {
  final parts = path.split('.');
  var current = map;
  for (var i = 0; i < parts.length - 1; i++) {
    final next = current[parts[i]];
    if (next is Map<String, dynamic>) {
      current = next;
    } else if (next is Map) {
      final copy = Map<String, dynamic>.from(next);
      current[parts[i]] = copy;
      current = copy;
    } else {
      final created = <String, dynamic>{};
      current[parts[i]] = created;
      current = created;
    }
  }
  if (value == null) {
    current.remove(parts.last);
  } else {
    current[parts.last] = value;
  }
}

Map<String, dynamic> _deepCopy(Map<String, dynamic> value) =>
    jsonDecode(jsonEncode(value)) as Map<String, dynamic>;

/// Pure collect step (unit-testable): apply [values] (path ->
/// raw string/bool/list) for [type] onto a deep copy of
/// [original]. Blank values remove the field; unknown fields
/// survive; fields belonging to other types are removed only
/// when the type changed.
Map<String, dynamic> applyNodeFieldValues({
  required Map<String, dynamic> original,
  required String type,
  required Map<String, Object?> values,
}) {
  final out = _deepCopy(original);
  final schema = _schemaFor(type);
  final schemaPaths = schema.map((f) => f.path).toSet();
  if (original['type'] != type) {
    for (final other in [
      ...nodeEditorTypes,
      ...groupEditorTypes,
      ...legacyNodeEditorTypes,
    ]) {
      if (other == type) continue;
      for (final f in _schemaFor(other)) {
        if (!schemaPaths.contains(f.path) && f.path != 'tag') {
          _setPath(out, f.path, null);
        }
      }
    }
    // Legacy non-official toggle from the old form.
    out.remove('udp');
  }
  out['type'] = type;
  for (final field in schema) {
    if (!values.containsKey(field.path)) continue;
    final raw = values[field.path];
    switch (field.kind) {
      case _Kind.boolean:
        final v = raw == true;
        // Keep an explicit false for `enabled` toggles when the
        // parent object already existed (tls.enabled=false).
        if (v ||
            (field.path.endsWith('.enabled') &&
                _hasPath(original, field.path))) {
          _setPath(out, field.path, v);
        } else {
          _setPath(out, field.path, null);
        }
      case _Kind.multiRef:
        final list =
            (raw as List?)?.map((e) => e.toString()).toList() ??
            const <String>[];
        _setPath(out, field.path, list);
      case _Kind.ref:
      case _Kind.select:
        final text = raw?.toString().trim() ?? '';
        if (text.isEmpty) {
          _setPath(out, field.path, null);
        } else if (field.numericSelect) {
          _setPath(out, field.path, int.tryParse(text) ?? text);
        } else {
          _setPath(out, field.path, text);
        }
      case _Kind.number:
        final text = raw?.toString().trim() ?? '';
        if (text.isEmpty) {
          _setPath(out, field.path, null);
        } else {
          final parsed = int.tryParse(text) ?? double.tryParse(text);
          if (parsed == null) {
            throw FormatException('${field.label} 必须是数字');
          }
          _setPath(out, field.path, parsed);
        }
      case _Kind.csv:
        final parts = (raw?.toString() ?? '')
            .split(',')
            .map((e) => e.trim())
            .where((e) => e.isNotEmpty)
            .toList();
        if (field.path == 'transport.host' &&
            _getPath(out, 'transport.type') == 'httpupgrade') {
          _setPath(out, field.path, parts.isEmpty ? null : parts.first);
        } else {
          _setPath(out, field.path, parts.isEmpty ? null : parts);
        }
      case _Kind.json:
        final text = raw?.toString().trim() ?? '';
        if (text.isEmpty) {
          _setPath(out, field.path, null);
        } else {
          try {
            _setPath(out, field.path, jsonDecode(text));
          } catch (_) {
            throw FormatException('${field.label} 不是有效 JSON');
          }
        }
      case _Kind.headers:
        final text = raw?.toString() ?? '';
        final existing = _getPath(out, field.path);
        final headers = existing is Map
            ? Map<String, dynamic>.from(existing)
            : <String, dynamic>{};
        // Host is edited as its own row; keep it here.
        final host = headers['Host'];
        headers.clear();
        if (host != null) headers['Host'] = host;
        for (final line in text.split('\n')) {
          final idx = line.indexOf(':');
          if (idx <= 0) continue;
          final key = line.substring(0, idx).trim();
          final value = line.substring(idx + 1).trim();
          if (key.isEmpty || key == 'Host' || value.isEmpty) continue;
          headers[key] = value;
        }
        _setPath(out, field.path, headers.isEmpty ? null : headers);
      case _Kind.text:
        final text = raw?.toString().trim() ?? '';
        _setPath(out, field.path, text.isEmpty ? null : text);
    }
  }
  // Drop now-empty parent objects created/emptied by edits,
  // unless they existed with other (unknown) keys.
  for (final parent in const [
    'tls.ech',
    'tls.utls',
    'tls.reality',
    'tls',
    'transport',
    'multiplex',
    'obfs',
    'realm.port_mapping',
    'realm',
    'udp_over_tcp',
    'headers',
  ]) {
    final value = _getPath(out, parent);
    if (value is Map && value.isEmpty) _setPath(out, parent, null);
  }
  return out;
}

Set<String> _requiredPaths(String type) {
  const server = {'server', 'server_port'};
  // Required fields show directly; TLS-required protocols
  // (official: trojan/anytls/shadowtls/hy/hy2/tuic/naive)
  // include tls.enabled.
  return switch (type) {
    'selector' || 'urltest' || 'loadbalance' => {'tag', 'outbounds'},
    'direct' || 'bridge' || 'block' || 'pass' || 'dns' || 'tor' => {'tag'},
    'tailcat' => {'tag', 'server_public_key', 'server_disco_key'},
    'vmess' || 'vless' => {'tag', ...server, 'uuid'},
    'tuic' => {'tag', ...server, 'uuid', 'tls.enabled'},
    'shadowsocks' => {'tag', ...server, 'method', 'password'},
    'trojan' || 'anytls' => {'tag', ...server, 'password', 'tls.enabled'},
    'shadowtls' => {'tag', ...server, 'version', 'tls.enabled'},
    'snell' => {'tag', ...server, 'version', 'psk'},
    'hysteria' => {'tag', ...server, 'up_mbps', 'down_mbps', 'tls.enabled'},
    'http' || 'socks' => {'tag', ...server, 'username', 'password'},
    'naive' => {'tag', ...server, 'username', 'password', 'tls.enabled'},
    'hysteria2' => {'tag', ...server, 'password', 'tls.enabled'},
    'cns' => {'tag', ...server, 'password'},
    'ssh' => {'tag', ...server, 'user', 'password'},
    // Unknown types: only the tag is visually editable.
    _ => _isKnownNodeType(type) ? {'tag', ...server} : {'tag'},
  };
}

/// Full-screen node/group editor page. [refTags] are outbound +
/// endpoint tags for detour/default selectors, [dnsTags] DNS
/// server tags for domain_resolver, [memberTags] candidates for
/// group outbounds. [groupOptions] non-null (add-node flow) shows
/// the join-a-proxy-group picker, all unchecked by default; null
/// (editing, group editor) hides it.
class NodeEditorPage extends StatefulWidget {
  const NodeEditorPage({
    super.key,
    required this.title,
    required this.initial,
    required this.types,
    required this.refTags,
    required this.dnsTags,
    required this.memberTags,
    this.groupOptions,
  });
  final String title;
  final Map<String, dynamic> initial;
  final List<String> types;
  final List<String> refTags;
  final List<String> dnsTags;
  final List<String> memberTags;
  final List<NodeGroupOption>? groupOptions;

  @override
  State<NodeEditorPage> createState() => _NodeEditorPageState();
}

class _NodeEditorPageState extends State<NodeEditorPage> {
  late Map<String, dynamic> _draft;
  late String _type;
  final _controllers = <String, TextEditingController>{};
  final _added = <String>{};
  // Groups to join on save; default none, user checks manually.
  final _joinGroups = <String>{};
  String? _error;
  bool _showAdvancedSettings = false;

  @override
  void initState() {
    super.initState();
    _draft = _deepCopy(widget.initial);
    // Keep the original type even when it is not offered for new
    // nodes (removed dns/wireguard/bridge, or a type this editor
    // does not know): coercing it to the first picker entry
    // would silently rewrite the node on save.
    final initialType = _draft['type']?.toString() ?? '';
    _type = initialType.isEmpty ? widget.types.first : initialType;
    for (final f in _schemaFor(_type)) {
      if (_hasPath(_draft, f.path)) _added.add(f.path);
    }
    _syncControllers();
  }

  @override
  void dispose() {
    for (final c in _controllers.values) {
      c.dispose();
    }
    super.dispose();
  }

  String _textOf(_F field) {
    final v = _getPath(_draft, field.path);
    if (v == null) return '';
    switch (field.kind) {
      case _Kind.csv:
        return v is List ? v.join(', ') : v.toString();
      case _Kind.json:
        return jsonEncode(v);
      case _Kind.headers:
        if (v is Map) {
          return v.entries
              .where((e) => e.key != 'Host')
              .map((e) => '${e.key}: ${e.value}')
              .join('\n');
        }
        return '';
      default:
        return v.toString();
    }
  }

  void _syncControllers() {
    for (final field in _schemaFor(_type)) {
      if (field.kind == _Kind.boolean ||
          field.kind == _Kind.select ||
          field.kind == _Kind.ref ||
          field.kind == _Kind.multiRef) {
        continue;
      }
      final existing = _controllers[field.path];
      final text = _textOf(field);
      if (existing == null) {
        _controllers[field.path] = TextEditingController(text: text);
      } else if (existing.text != text) {
        existing.text = text;
      }
    }
  }

  Map<String, Object?> _values() {
    final values = <String, Object?>{};
    for (final field in _schemaFor(_type)) {
      final active =
          _requiredPaths(_type).contains(field.path) ||
          _added.contains(field.path) ||
          _hasPath(widget.initial, field.path);
      if (!active) continue;
      switch (field.kind) {
        case _Kind.boolean:
          values[field.path] = _getPath(_draft, field.path) == true;
        case _Kind.select:
        case _Kind.ref:
          // domain_resolver may be an object; keep it untouched
          // unless the user picks a plain tag.
          final v = _getPath(_draft, field.path);
          values[field.path] = v is Map ? null : (v?.toString() ?? '');
          if (v is Map) values.remove(field.path);
        case _Kind.multiRef:
          final v = _getPath(_draft, field.path);
          values[field.path] = v is List
              ? v.map((e) => e.toString()).toList()
              : <String>[];
        default:
          values[field.path] = _controllers[field.path]?.text ?? '';
      }
    }
    return values;
  }

  void _save() {
    try {
      final out = applyNodeFieldValues(
        original: widget.initial,
        type: _type,
        values: _values(),
      );
      final tag = out['tag']?.toString().trim() ?? '';
      if (tag.isEmpty) throw const FormatException('名称不能为空');
      const serverTypes = {
        'socks',
        'http',
        'shadowsocks',
        'vmess',
        'vless',
        'trojan',
        'anytls',
        'shadowtls',
        'snell',
        'naive',
        'hysteria',
        'hysteria2',
        'tuic',
        'ssh',
        'cns',
        'wireguard',
      };
      if (serverTypes.contains(_type)) {
        final server = out['server']?.toString().trim() ?? '';
        final hasRealm = _type == 'hysteria2' && out['realm'] is Map;
        if (server.isEmpty && !hasRealm) {
          throw const FormatException('服务器不能为空');
        }
        final port = out['server_port'];
        if (!hasRealm && (port is! num || port < 1 || port > 65535)) {
          throw const FormatException('端口必须是 1-65535');
        }
      }
      if ((_type == 'selector' ||
              _type == 'urltest' ||
              _type == 'loadbalance') &&
          ((out['outbounds'] as List?)?.isEmpty ?? true)) {
        throw const FormatException('成员 outbounds 不能为空');
      }
      Navigator.pop(
        context,
        NodeEditorResult(node: out, joinGroups: {..._joinGroups}),
      );
    } catch (e) {
      setState(() => _error = '输入无效：$e');
    }
  }

  Widget _row(_F field) {
    switch (field.kind) {
      case _Kind.boolean:
        return EditorSwitchRow(
          title: field.label,
          value: _getPath(_draft, field.path) == true,
          onChanged: (v) => setState(() {
            _setPath(_draft, field.path, v);
            _syncControllers();
          }),
        );
      case _Kind.select:
        final current = _getPath(_draft, field.path)?.toString() ?? '';
        return EditorSelectRow(
          title: field.label,
          value: current,
          // A legacy value no longer offered (e.g. TLS 1.0) stays
          // visible/selectable as the current value instead of
          // being silently dropped; saving keeps it unless the
          // user picks another option.
          options: [
            ...field.options,
            if (current.isNotEmpty && !field.options.contains(current)) current,
          ],
          onChanged: (v) => setState(() {
            _setPath(
              _draft,
              field.path,
              v.isEmpty
                  ? null
                  : (field.numericSelect ? int.tryParse(v) ?? v : v),
            );
            _syncControllers();
          }),
        );
      case _Kind.ref:
        final isResolver = field.path == 'domain_resolver';
        final current = _getPath(_draft, field.path);
        if (current is Map) {
          return EditorRow(
            title: field.label,
            value: '对象形式（保留）',
            subtitle: jsonEncode(current),
          );
        }
        return EditorSelectRow(
          title: field.label,
          value: current?.toString() ?? '',
          options: ['', ...(isResolver ? widget.dnsTags : widget.refTags)],
          onChanged: (v) => setState(
            () => _setPath(_draft, field.path, v.isEmpty ? null : v),
          ),
        );
      case _Kind.multiRef:
        final members =
            (_getPath(_draft, field.path) as List?)
                ?.map((e) => e.toString())
                .toSet() ??
            <String>{};
        final candidates = <String>{...widget.memberTags, ...members}.toList();
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 12, 16, 2),
              child: Text(field.label, style: const TextStyle(fontSize: 13)),
            ),
            if (candidates.isEmpty)
              const EditorEmptyRow(message: '没有可选成员，先添加节点。'),
            for (final tag in candidates)
              EditorCheckboxRow(
                title: tag,
                value: members.contains(tag),
                onChanged: (v) => setState(() {
                  final next = {...members};
                  if (v == true) {
                    next.add(tag);
                  } else {
                    next.remove(tag);
                  }
                  // Keep candidate order for stable output.
                  _setPath(
                    _draft,
                    field.path,
                    candidates.where(next.contains).toList(),
                  );
                }),
              ),
          ],
        );
      default:
        return EditorValueTextRow(
          label: field.label,
          controller: _controllers[field.path]!,
          obscureText: field.secret,
          keyboardType: field.kind == _Kind.number
              ? TextInputType.number
              : TextInputType.text,
        );
    }
  }

  String _pickerSection(_F f) => switch (f.group) {
    _auth => '认证',
    _trG => '传输',
    _tlsG => 'TLS',
    _dialG => '连接',
    _ => '其他',
  };

  bool _isVisible(_F f) =>
      _requiredPaths(_type).contains(f.path) || _added.contains(f.path);

  bool _offerable(_F f) {
    if (_isVisible(f)) return false;
    // Conditional fields only once their parent choice exists:
    // transport sub-fields need a transport type, TLS/multiplex
    // sub-fields are offered directly (adding enables parent).
    if (f.path.startsWith('transport.') && f.path != 'transport.type') {
      return f.when == null || f.when!(_draft);
    }
    if ((f.path == 'obfs.min_packet_size' ||
            f.path == 'obfs.max_packet_size') &&
        !(f.when?.call(_draft) ?? false)) {
      return false;
    }
    if ((f.path == 'obfs_mode' || f.path == 'obfs_host' || f.path == 'mode') &&
        !(f.when?.call(_draft) ?? false)) {
      return false;
    }
    // HTTP QUIC/HTTP2 tuning only applies to version 3.
    if (_type == 'http' &&
        f.group == _quicG &&
        _draft['version']?.toString() != '3') {
      return false;
    }
    if (_type == 'http' &&
        f.path == 'h3_congestion_control' &&
        _draft['version']?.toString() != '3') {
      return false;
    }
    return true;
  }

  Future<void> _pickSetting() async {
    final offered = _schemaFor(_type).where(_offerable).toList();
    final common = offered.where((f) => !f.advanced).toList();
    final advanced = offered.where((f) => f.advanced).toList();
    Widget section(String title, List<_F> fields) => EditorGroup(
      title: title,
      rows: [
        for (final f in fields)
          EditorRow(
            title: f.label,
            subtitle: f.path,
            chevron: true,
            onTap: () => Navigator.pop(context, f.path),
          ),
      ],
    );
    final picked = await showFullScreenEditor<String>(
      context: context,
      child: EditorFullScreenPage(
        title: '添加设置项',
        child: StatefulBuilder(
          builder: (context, setLocal) {
            var showAdvanced = _showAdvancedSettings;
            return Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (offered.isEmpty)
                  const EditorGroup(
                    rows: [EditorEmptyRow(message: '该协议的可选字段都已添加。')],
                  ),
                for (final name in const ['认证', '传输', 'TLS', '其他', '连接'])
                  if (common.any((f) => _pickerSection(f) == name))
                    section(
                      name,
                      common.where((e) => _pickerSection(e) == name).toList(),
                    ),
                if (advanced.isNotEmpty) ...[
                  EditorGroup(
                    rows: [
                      EditorRow(
                        title: showAdvanced ? '收起高级字段' : '高级字段',
                        subtitle: '不常用字段 ${advanced.length} 项',
                        chevron: true,
                        onTap: () => setLocal(() {
                          _showAdvancedSettings = !_showAdvancedSettings;
                          showAdvanced = _showAdvancedSettings;
                        }),
                      ),
                    ],
                  ),
                  if (showAdvanced)
                    for (final name in const ['认证', '传输', 'TLS', '其他', '连接'])
                      if (advanced.any((f) => _pickerSection(f) == name))
                        section(
                          '高级 · $name',
                          advanced
                              .where((e) => _pickerSection(e) == name)
                              .toList(),
                        ),
                ],
              ],
            );
          },
        ),
      ),
    );
    if (picked == null || !mounted) return;
    setState(() {
      _added.add(picked);
      final field = _schemaFor(_type).firstWhere((f) => f.path == picked);
      // Adding a nested field enables its parent toggle.
      for (final parent in const ['tls', 'multiplex', 'udp_over_tcp']) {
        if (picked.startsWith('$parent.') && picked != '$parent.enabled') {
          _added.add('$parent.enabled');
          _setPath(_draft, '$parent.enabled', true);
        }
      }
      if (field.kind == _Kind.boolean && _getPath(_draft, picked) == null) {
        _setPath(_draft, picked, true);
      }
      if (field.kind == _Kind.select && _getPath(_draft, picked) == null) {
        final first = field.options.where((o) => o.isNotEmpty).firstOrNull;
        if (first != null) {
          _setPath(
            _draft,
            picked,
            field.numericSelect ? int.tryParse(first) ?? first : first,
          );
        }
      }
      _syncControllers();
    });
  }

  Widget _removable(_F field) {
    final row = _row(field);
    if (_requiredPaths(_type).contains(field.path)) return row;
    return Row(
      children: [
        prism.IconButton(
          tooltip: '移除 ${field.label}',
          onPressed: () => setState(() {
            _added.remove(field.path);
            _setPath(_draft, field.path, null);
            _controllers[field.path]?.text = '';
          }),
          icon: Icon(
            material.Icons.remove_circle_outline_rounded,
            size: 20,
            color: prism.Theme.of(context).colorScheme.error,
          ),
        ),
        Expanded(child: row),
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    final schema = _schemaFor(_type).where(_isVisible).toList();
    final basic = schema.where((f) => f.group == _basic).toList();
    final auth = schema.where((f) => f.group == _auth).toList();
    final options = schema
        .where((f) => f.group != _basic && f.group != _auth)
        .toList();
    final knownType = _isKnownNodeType(_type);
    final legacyWarning = _legacyTypeWarnings[_type];
    final tls = _draft['tls'];
    final legacyTlsVersion =
        tls is Map &&
        (const {'1.0', '1.1'}.contains(tls['min_version']?.toString()) ||
            const {'1.0', '1.1'}.contains(tls['max_version']?.toString()));
    Widget warning(String message) => Padding(
      padding: const EdgeInsets.only(top: 12),
      child: Text(message, style: TextStyle(color: colors.error, fontSize: 13)),
    );
    return EditorFullScreenPage(
      title: widget.title,
      actions: [
        prism.TextButton(
          onPressed: () => Navigator.pop(context),
          child: const Text('取消'),
        ),
        prism.FilledButton(onPressed: _save, child: const Text('保存')),
      ],
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          EditorGroup(
            title: _basic,
            rows: [
              EditorSelectRow(
                title: '类型',
                value: _type,
                // Current type stays listed even when it is not
                // offered for new nodes (legacy/unknown), so
                // opening the editor never rewrites it.
                options: [
                  ...widget.types,
                  if (!widget.types.contains(_type)) _type,
                ],
                onChanged: (v) => setState(() {
                  try {
                    _draft = applyNodeFieldValues(
                      original: _draft,
                      type: _type,
                      values: _values(),
                    );
                  } catch (_) {}
                  _type = v;
                  _draft['type'] = v;
                  _added
                    ..clear()
                    ..addAll(
                      _schemaFor(_type)
                          .where((f) => _hasPath(_draft, f.path))
                          .map((f) => f.path),
                    );
                  _syncControllers();
                }),
              ),
              for (final f in basic) _removable(f),
            ],
          ),
          if (!knownType)
            warning(
              '未知类型「$_type」：此编辑器不认识该类型，只能改名称；'
              '原类型与全部字段保存时原样保留，深层修改请用原始 JSON 编辑。',
            ),
          if (legacyWarning != null) warning(legacyWarning),
          if (legacyTlsVersion)
            warning(
              'TLS 最低/最高版本含 1.0/1.1：内核已删除 TLS 1.0/1.1，启动会报错。'
              '保存不会自动改写，请手动改为 1.2/1.3 或清空。',
            ),
          if (auth.isNotEmpty)
            EditorGroup(
              title: _auth,
              rows: [for (final f in auth) _removable(f)],
            ),
          EditorGroup(
            title: _opt,
            rows: [
              for (final f in options) _removable(f),
              if (knownType)
                EditorRow(
                  title: '添加设置项',
                  titleColor: colors.primary,
                  subtitle: '传输 / TLS / 链式 detour / 拨号 / 协议专有等可选字段',
                  leading: Icon(
                    material.Icons.add_circle_outline_rounded,
                    color: colors.primary,
                  ),
                  chevron: true,
                  onTap: _pickSetting,
                ),
            ],
          ),
          if (widget.groupOptions != null)
            EditorGroup(
              title: '加入代理组',
              rows: [
                if (widget.groupOptions!.isEmpty)
                  const EditorEmptyRow(message: '当前配置没有代理组，可先在策略组管理里添加。'),
                for (final group in widget.groupOptions!)
                  EditorCheckboxRow(
                    title: group.tag,
                    subtitle: switch (group.type) {
                      'selector' => 'selector · 手动选择',
                      'urltest' => 'urltest · 自动测速',
                      'loadbalance' => 'loadbalance · 负载均衡',
                      _ => group.type,
                    },
                    value: _joinGroups.contains(group.tag),
                    onChanged: (v) => setState(() {
                      if (v == true) {
                        _joinGroups.add(group.tag);
                      } else {
                        _joinGroups.remove(group.tag);
                      }
                    }),
                  ),
              ],
            ),
          if (_error != null)
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Text(
                _error!,
                style: TextStyle(color: colors.error, fontSize: 13),
              ),
            ),
          Padding(
            padding: const EdgeInsets.only(top: 12, bottom: 24),
            child: Text(
              '必填与已设置字段直接显示；可选字段点「添加设置项」挑选，已添加的可移除。表单外的未知字段原样保留。'
              '加入代理组默认不勾选，勾选的组在保存时加入本节点，未勾选的组不改动。',
              style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
            ),
          ),
        ],
      ),
    );
  }
}
