import 'dart:convert';

// Prism UI 0.1.3 still targets the in-SDK Material widget types.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

const _inboundTypes = <String>[
  'direct',
  'mixed',
  'socks',
  'http',
  'shadowsocks',
  'vmess',
  'trojan',
  'naive',
  'hysteria',
  'shadowtls',
  'vless',
  'tuic',
  'hysteria2',
  'anytls',
  'tun',
  'redirect',
  'tproxy',
  'cloudflared',
];
const _userTypes = <String>{
  'mixed',
  'socks',
  'http',
  'shadowsocks',
  'vmess',
  'trojan',
  'naive',
  'hysteria',
  'shadowtls',
  'vless',
  'tuic',
  'hysteria2',
  'anytls',
};
const _tlsTypes = <String>{
  'http',
  'vmess',
  'trojan',
  'naive',
  'hysteria',
  'vless',
  'tuic',
  'hysteria2',
  'anytls',
};
const _transportTypes = <String>{'vmess', 'vless', 'trojan'};

class _InboundField {
  const _InboundField(
    this.path,
    this.label, {
    this.kind = 'text',
    this.options = const [],
  });
  final String path;
  final String label;
  final String kind;
  final List<String> options;
}

const _listenFields = <_InboundField>[
  _InboundField('listen', '监听地址'),
  _InboundField('listen_port', '监听端口', kind: 'number'),
  _InboundField('tcp_fast_open', 'TCP Fast Open', kind: 'bool'),
  _InboundField('tcp_multi_path', 'TCP Multi Path', kind: 'bool'),
  _InboundField('udp_fragment', 'UDP 分片', kind: 'bool'),
  _InboundField('udp_timeout', 'UDP 超时'),
];
const _tlsFields = <_InboundField>[
  _InboundField('tls.server_name', 'SNI'),
  _InboundField('tls.certificate_path', '证书路径'),
  _InboundField('tls.key_path', '私钥路径'),
  _InboundField('tls.alpn', 'ALPN', kind: 'list'),
  _InboundField(
    'tls.min_version',
    '最低 TLS 版本',
    kind: 'enum',
    options: ['1.2', '1.3'],
  ),
  _InboundField(
    'tls.max_version',
    '最高 TLS 版本',
    kind: 'enum',
    options: ['1.2', '1.3'],
  ),
  _InboundField('tls.cipher_suites', 'Cipher Suites', kind: 'list'),
  _InboundField(
    'tls.client_authentication',
    '客户端认证',
    kind: 'enum',
    options: [
      'no',
      'request',
      'require-any',
      'verify-if-given',
      'require-and-verify',
    ],
  ),
  _InboundField('tls.reality.enabled', 'Reality', kind: 'bool'),
  _InboundField('tls.reality.private_key', 'Reality 私钥'),
  _InboundField('tls.reality.short_id', 'Reality ShortId', kind: 'list'),
  _InboundField('tls.reality.handshake.server', 'Reality 握手服务器'),
  _InboundField(
    'tls.reality.handshake.server_port',
    'Reality 握手端口',
    kind: 'number',
  ),
];
const _transportFields = <_InboundField>[
  _InboundField('transport.path', '传输路径'),
  _InboundField('transport.service_name', 'gRPC 服务名'),
];
const _typeFields = <String, List<_InboundField>>{
  'direct': [
    _InboundField('network', '网络协议', kind: 'list'),
    _InboundField('override_address', '覆盖目标地址'),
    _InboundField('override_port', '覆盖目标端口', kind: 'number'),
  ],
  'mixed': [_InboundField('set_system_proxy', '设置系统代理', kind: 'bool')],
  'http': [_InboundField('set_system_proxy', '设置系统代理', kind: 'bool')],
  'shadowsocks': [
    _InboundField(
      'method',
      '加密方式',
      kind: 'enum',
      options: [
        '2022-blake3-aes-128-gcm',
        '2022-blake3-aes-256-gcm',
        '2022-blake3-chacha20-poly1305',
        'aes-128-gcm',
        'aes-192-gcm',
        'aes-256-gcm',
        'chacha20-ietf-poly1305',
        'xchacha20-ietf-poly1305',
        'none',
      ],
    ),
    _InboundField('password', '密码'),
    _InboundField('network', '网络协议', kind: 'list'),
    _InboundField('multiplex.enabled', '多路复用', kind: 'bool'),
    _InboundField('multiplex.padding', '多路复用填充', kind: 'bool'),
  ],
  'trojan': [
    _InboundField('fallback.server', 'Fallback 服务器'),
    _InboundField('fallback.server_port', 'Fallback 端口', kind: 'number'),
  ],
  'naive': [_InboundField('network', '网络协议', kind: 'list')],
  'hysteria': [
    _InboundField('up_mbps', '上行 Mbps', kind: 'number'),
    _InboundField('down_mbps', '下行 Mbps', kind: 'number'),
    _InboundField('obfs', '混淆密码'),
    _InboundField('disable_mtu_discovery', '禁用 MTU 探测', kind: 'bool'),
  ],
  'shadowtls': [
    _InboundField('version', '版本', kind: 'number'),
    _InboundField('password', '密码'),
    _InboundField('strict_mode', '严格模式', kind: 'bool'),
    _InboundField('handshake.server', '握手服务器'),
    _InboundField('handshake.server_port', '握手端口', kind: 'number'),
    _InboundField('handshake_detour', '握手前置代理'),
  ],
  'tuic': [
    _InboundField(
      'congestion_control',
      '拥塞控制',
      kind: 'enum',
      options: ['cubic', 'new_reno', 'bbr'],
    ),
    _InboundField('auth_timeout', '认证超时'),
    _InboundField('zero_rtt_handshake', '0-RTT', kind: 'bool'),
    _InboundField('heartbeat', '心跳间隔'),
  ],
  'hysteria2': [
    _InboundField('up_mbps', '上行 Mbps', kind: 'number'),
    _InboundField('down_mbps', '下行 Mbps', kind: 'number'),
    _InboundField(
      'obfs.type',
      '混淆类型',
      kind: 'enum',
      options: ['salamander', 'gecko'],
    ),
    _InboundField('obfs.password', '混淆密码'),
    _InboundField('ignore_client_bandwidth', '忽略客户端带宽', kind: 'bool'),
    _InboundField('masquerade', '伪装站点'),
  ],
  'anytls': [_InboundField('padding_scheme', '填充方案', kind: 'list')],
  'tun': [
    _InboundField('interface_name', '接口名称'),
    _InboundField('address', 'TUN 地址', kind: 'list'),
    _InboundField('mtu', 'MTU', kind: 'number'),
    _InboundField('auto_route', '自动路由', kind: 'bool'),
    _InboundField('strict_route', '严格路由', kind: 'bool'),
    _InboundField('auto_redirect', 'auto_redirect（需 root）', kind: 'bool'),
    _InboundField(
      'stack',
      '协议栈 stack（官方 1.15 仅 go）',
      kind: 'enum',
      options: ['go'],
    ),
    _InboundField('endpoint_independent_nat', '端点无关 NAT', kind: 'bool'),
    _InboundField('route_address', '路由地址', kind: 'list'),
    _InboundField('route_exclude_address', '排除路由地址', kind: 'list'),
    _InboundField('include_package', '包含应用包名', kind: 'list'),
    _InboundField('exclude_package', '排除应用包名', kind: 'list'),
  ],
  'tproxy': [_InboundField('network', '网络协议', kind: 'list')],
  'cloudflared': [
    _InboundField('token', 'Tunnel Token'),
    _InboundField('protocol', '边缘协议', kind: 'enum', options: ['quic', 'http2']),
    _InboundField('ha_connections', '高可用连接数', kind: 'number'),
    _InboundField('post_quantum', '后量子密钥交换', kind: 'bool'),
    _InboundField('edge_ip_version', '边缘 IP 版本', kind: 'number'),
    _InboundField(
      'datagram_version',
      '数据报版本',
      kind: 'enum',
      options: ['v2', 'v3'],
    ),
    _InboundField('region', '边缘区域'),
    _InboundField('grace_period', '优雅关闭窗口'),
  ],
};
/// Stack written for a newly created TUN inbound (official
/// 1.15 has only the go stack).
const defaultTunStack = 'go';

/// Enum options offered for an inbound field path
/// (test-visible), empty when not an enum field.
List<String> inboundFieldEnumOptions(String path) {
  for (final field in [
    ..._tlsFields,
    ..._typeFields.values.expand((v) => v),
  ]) {
    if (field.path == path) return field.options;
  }
  return const [];
}

Object? _pathValue(Object? value, String path) {
  var current = value;
  for (final part in path.split('.')) {
    if (current is! Map) return null;
    current = current[part];
  }
  return current;
}

void _putPath(Map<String, dynamic> target, String path, Object? value) {
  final parts = path.split('.');
  var current = target;
  for (final part in parts.take(parts.length - 1)) {
    final child = current[part];
    if (child is Map) {
      current[part] = Map<String, dynamic>.from(child);
    } else {
      current[part] = <String, dynamic>{};
    }
    current = current[part] as Map<String, dynamic>;
  }
  current[parts.last] = value;
}

void _removePath(Map<String, dynamic> target, String path) {
  final parts = path.split('.');
  var current = target;
  for (final part in parts.take(parts.length - 1)) {
    final child = current[part];
    if (child is! Map) return;
    current = Map<String, dynamic>.from(child);
    target[part] = current;
  }
  current.remove(parts.last);
}

int? _defaultInboundPort(String type) => switch (type) {
  'direct' => 5353,
  'mixed' => 2080,
  'socks' => 1080,
  'http' => 8080,
  'shadowsocks' => 8388,
  'redirect' || 'tproxy' => 12345,
  'tun' || 'cloudflared' => null,
  _ => 443,
};
String _defaultInboundListen(String type) =>
    const {
      'direct',
      'mixed',
      'socks',
      'http',
      'redirect',
      'tproxy',
    }.contains(type)
    ? '127.0.0.1'
    : '::';
String _inboundText(Object? value) {
  if (value == null) return '';
  if (value is List) return value.join(', ');
  if (value is Map) return jsonEncode(value);
  return value.toString();
}

String _userNameKey(String type) =>
    const {'mixed', 'socks', 'http', 'naive'}.contains(type)
    ? 'username'
    : 'name';
String _userSecretKey(String type) => switch (type) {
  'vmess' || 'vless' || 'tuic' => 'uuid',
  'hysteria' => 'auth_str',
  _ => 'password',
};
String formatInboundUsersText(Map<String, dynamic> inbound, String type) {
  final users = inbound['users'];
  if (users is! List) return '';
  return users
      .map((item) {
        if (item is! Map) return item.toString();
        final name = item[_userNameKey(type)]?.toString() ?? '';
        final secret = item[_userSecretKey(type)]?.toString() ?? '';
        final extra = switch (type) {
          'vmess' => item['alterId']?.toString() ?? '',
          'vless' => item['flow']?.toString() ?? '',
          'tuic' => item['password']?.toString() ?? '',
          _ => '',
        };
        if (secret.isEmpty && extra.isEmpty) return name;
        if (extra.isEmpty) return '$name:$secret';
        return '$name:$secret:$extra';
      })
      .join('\n');
}

List<Map<String, dynamic>> parseInboundUsersText(String text, String type) {
  final result = <Map<String, dynamic>>[];
  for (final raw in text.split(RegExp(r'[\n;]'))) {
    final line = raw.trim();
    if (line.isEmpty) continue;
    final split = line.indexOf(':');
    final name = (split < 0 ? line : line.substring(0, split)).trim();
    if (name.isEmpty) continue;
    final rest = split < 0 ? '' : line.substring(split + 1);
    final user = <String, dynamic>{_userNameKey(type): name};
    if (type == 'vmess' || type == 'vless') {
      final p = rest.indexOf(':');
      final secret = (p < 0 ? rest : rest.substring(0, p)).trim();
      final extra = p < 0 ? '' : rest.substring(p + 1).trim();
      if (secret.isNotEmpty) user[_userSecretKey(type)] = secret;
      if (extra.isNotEmpty)
        user[type == 'vmess' ? 'alterId' : 'flow'] = type == 'vmess'
            ? (int.tryParse(extra) ?? extra)
            : extra;
    } else if (type == 'tuic') {
      final p = rest.indexOf(':');
      final uuid = (p < 0 ? rest : rest.substring(0, p)).trim();
      final password = p < 0 ? '' : rest.substring(p + 1);
      if (uuid.isNotEmpty) user['uuid'] = uuid;
      if (password.isNotEmpty) user['password'] = password;
    } else if (rest.isNotEmpty) {
      user[_userSecretKey(type)] = rest;
    }
    result.add(user);
  }
  return result;
}

class InboundsEditor extends StatefulWidget {
  const InboundsEditor({
    super.key,
    required this.content,
    required this.saving,
    required this.onSave,
  });
  final String content;
  final bool saving;
  final Future<void> Function(String content) onSave;
  @override
  State<InboundsEditor> createState() => _InboundsEditorState();
}

class _InboundsEditorState extends State<InboundsEditor> {
  late Map<String, dynamic> root;
  late List<dynamic> inbounds;
  @override
  void initState() {
    super.initState();
    _decode();
  }

  @override
  void didUpdateWidget(covariant InboundsEditor oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.content != widget.content) _decode();
  }

  void _decode() {
    final decoded = jsonDecode(widget.content);
    if (decoded is! Map<String, dynamic>)
      throw const FormatException('配置根节点必须是 JSON 对象');
    root = decoded;
    final raw = root['inbounds'];
    inbounds = raw is List ? List<dynamic>.from(raw) : <dynamic>[];
  }

  String _summary(Map<String, dynamic> item) => [
    item['type']?.toString() ?? '未知类型',
    item['tag']?.toString() ?? '未命名',
    if (item['listen'] != null) item['listen'].toString(),
    if (item['listen_port'] != null) item['listen_port'].toString(),
  ].join(' · ');
  Future<Map<String, dynamic>?> _edit(Map<String, dynamic>? original) async {
    final existing = original == null
        ? null
        : Map<String, dynamic>.from(jsonDecode(jsonEncode(original)) as Map);
    var type = existing?['type']?.toString() ?? 'mixed';
    final initialTag = existing?['tag']?.toString() ?? '$type-in';
    final controllers = <String, TextEditingController>{};
    final bools = <String, bool>{};
    final allFields = <String, _InboundField>{
      for (final field in [
        ..._listenFields,
        ..._typeFields.values.expand((v) => v),
        ..._tlsFields,
        ..._transportFields,
      ])
        field.path: field,
    };
    final fieldsFor = (String t) => [
      if (!const {'tun', 'cloudflared'}.contains(t)) ..._listenFields,
      ...(_typeFields[t] ?? const <_InboundField>[]),
    ];
    final activeFields = fieldsFor(type);
    final visibleTlsFields = _tlsFields
        .where((f) => type == 'vless' || !f.path.startsWith('tls.reality.'))
        .toList();
    for (final field in [
      ...activeFields,
      ...visibleTlsFields,
      ..._transportFields,
    ]) {
      final value = _pathValue(existing ?? {}, field.path);
      if (field.kind == 'bool')
        bools[field.path] = value == true;
      else
        controllers[field.path] = TextEditingController(
          text: _inboundText(value),
        );
    }
    controllers['tag'] = TextEditingController(text: initialTag);
    controllers['detour'] = TextEditingController(
      text: _inboundText(existing?['detour']),
    );
    if (existing != null && type != 'tun' && type != 'cloudflared') {
      controllers.putIfAbsent(
        'listen',
        () => TextEditingController(text: _inboundText(existing['listen'])),
      );
      controllers.putIfAbsent(
        'listen_port',
        () =>
            TextEditingController(text: _inboundText(existing['listen_port'])),
      );
    }
    if (existing == null && !const {'tun', 'cloudflared'}.contains(type)) {
      controllers['listen']!.text = _defaultInboundListen(type);
      controllers['listen_port']!.text =
          _defaultInboundPort(type)?.toString() ?? '';
    }
    final usersController = TextEditingController(
      text: existing == null ? '' : formatInboundUsersText(existing, type),
    );
    final existingTls = existing?['tls'];
    var tlsEnabled = existingTls is Map
        ? (existingTls['enabled'] is bool
              ? existingTls['enabled'] == true
              : true)
        : const {
            'trojan',
            'naive',
            'hysteria',
            'shadowtls',
            'tuic',
            'hysteria2',
            'anytls',
          }.contains(type);
    var transportType =
        _pathValue(existing ?? {}, 'transport.type')?.toString() ?? '';
    String? error;
    final result = await showFullScreenEditor<Map<String, dynamic>>(
      context: context,
      child: StatefulBuilder(
        builder: (context, refresh) {
          Widget textField(_InboundField field) {
            final controller = controllers.putIfAbsent(
              field.path,
              () => TextEditingController(
                text: _inboundText(_pathValue(existing ?? {}, field.path)),
              ),
            );
            if (field.kind == 'bool')
              return EditorSwitchRow(
                title: field.label,
                value: bools[field.path] ?? false,
                onChanged: (v) => refresh(() => bools[field.path] = v),
              );
            if (field.kind == 'enum') {
              final current = controller.text;
              final options = <String>{
                ...field.options,
                if (current.isNotEmpty) current,
              }.toList();
              return EditorSelectRow(
                title: field.label,
                value: current,
                options: ['', ...options],
                onChanged: (value) => refresh(() => controller.text = value),
              );
            }
            if (field.kind == 'list') {
              final colors = prism.Theme.of(context).colorScheme;
              return Padding(
                padding: const EdgeInsets.fromLTRB(16, 12, 16, 12),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      field.label,
                      style: TextStyle(
                        color: colors.onSurfaceVariant,
                        fontSize: 13,
                      ),
                    ),
                    const SizedBox(height: 6),
                    prism.TextField(
                      controller: controller,
                      keyboardType: TextInputType.text,
                      decoration: const prism.InputDecoration(
                        hintText: '逗号或换行分隔',
                        helperText: '保存为 JSON 字符串数组',
                        isDense: true,
                      ),
                    ),
                  ],
                ),
              );
            }
            return EditorTextRow(
              label: field.label,
              controller: controller,
              keyboardType: field.kind == 'number'
                  ? TextInputType.number
                  : TextInputType.text,
            );
          }

          Widget section(String title, List<_InboundField> fields) =>
              EditorGroup(
                title: title,
                rows: [for (final field in fields) textField(field)],
              );
          final currentFields = fieldsFor(type);
          final visibleTlsFieldsForUi = _tlsFields
              .where(
                (f) => type == 'vless' || !f.path.startsWith('tls.reality.'),
              )
              .toList();
          final supported = _inboundTypes.contains(type);
          final typeChoices = <String>{..._inboundTypes, type}.toList();
          final transportChoices = <({String value, String label})>[
            (value: '', label: '不使用'),
            if (transportType.isNotEmpty &&
                !const {
                  'ws',
                  'grpc',
                  'http',
                  'httpupgrade',
                  'quic',
                  'xhttp',
                }.contains(transportType))
              (value: transportType, label: '$transportType（未知，保留）'),
            (value: 'ws', label: 'WebSocket'),
            (value: 'grpc', label: 'gRPC'),
            (value: 'http', label: 'HTTP'),
            (value: 'httpupgrade', label: 'HTTP Upgrade'),
            (value: 'quic', label: 'QUIC'),
            (value: 'xhttp', label: 'XHTTP'),
          ];
          return prism.AlertDialog(
            title: existing == null ? '新增入站' : '编辑入站',
            hasFields: true,
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxHeight: 560, minWidth: 300),
              child: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    EditorGroup(
                      rows: [
                        EditorSelectRow(
                          title: '协议类型',
                          value: type,
                          options: typeChoices,
                          onChanged: (value) {
                            refresh(() {
                              final previousType = type;
                              type = value;
                              for (final field in [
                                ...fieldsFor(type),
                                ..._tlsFields,
                                ..._transportFields,
                              ]) {
                                if (field.kind == 'bool')
                                  bools.putIfAbsent(field.path, () => false);
                                else
                                  controllers.putIfAbsent(
                                    field.path,
                                    () => TextEditingController(),
                                  );
                              }
                              if (existing == null) {
                                if (controllers['tag']!.text ==
                                    '$previousType-in')
                                  controllers['tag']!.text = '$type-in';
                                if (!const {
                                  'tun',
                                  'cloudflared',
                                }.contains(type)) {
                                  final oldPort = _defaultInboundPort(
                                    previousType,
                                  )?.toString();
                                  final nextPort = _defaultInboundPort(
                                    type,
                                  )?.toString();
                                  if (nextPort != null &&
                                      (controllers['listen_port']!
                                              .text
                                              .isEmpty ||
                                          controllers['listen_port']!.text ==
                                              oldPort))
                                    controllers['listen_port']!.text = nextPort;
                                  final oldListen = _defaultInboundListen(
                                    previousType,
                                  );
                                  if (controllers['listen']!.text.isEmpty ||
                                      controllers['listen']!.text == oldListen)
                                    controllers['listen']!.text =
                                        _defaultInboundListen(type);
                                }
                              }
                              final tls = existing?['tls'];
                              tlsEnabled = tls is Map
                                  ? (tls['enabled'] is bool
                                        ? tls['enabled'] == true
                                        : true)
                                  : const {
                                      'trojan',
                                      'naive',
                                      'hysteria',
                                      'shadowtls',
                                      'tuic',
                                      'hysteria2',
                                      'anytls',
                                    }.contains(type);
                              transportType = '';
                            });
                          },
                        ),
                        textField(const _InboundField('tag', '名称')),
                      ],
                    ),
                    if (!supported)
                      Padding(
                        padding: const EdgeInsets.only(top: 12),
                        child: Text(
                          '未知协议：只允许修改名称与前置代理，其余字段原样保留。',
                          style: TextStyle(
                            color: prism.Theme.of(
                              context,
                            ).colorScheme.onSurfaceVariant,
                          ),
                        ),
                      ),
                    if (supported) ...[
                      if (!const {'tun', 'cloudflared'}.contains(type))
                        section('监听', _listenFields),
                      if ((_typeFields[type] ?? const []).isNotEmpty)
                        section('协议选项', _typeFields[type]!),
                      if (type == 'tun' &&
                          const {'system', 'gvisor', 'mixed'}.contains(
                            controllers['stack']?.text.trim(),
                          ))
                        Padding(
                          padding: const EdgeInsets.only(top: 12),
                          child: Text(
                            '当前 stack=${controllers['stack']!.text.trim()} 是旧值：'
                            '官方 1.15 只有 go。保存不会自动改写（内核仍接受旧值）；'
                            '可手动改成 go，或清空（清空即默认 go）。',
                            style: TextStyle(
                              color: prism.Theme.of(context).colorScheme.error,
                            ),
                          ),
                        ),
                      EditorGroup(
                        rows: [
                          textField(const _InboundField('detour', '前置代理')),
                          textField(const _InboundField('detour', '前置代理')),
                        ],
                      ),
                      if (_userTypes.contains(type))
                        EditorGroup(
                          rows: [
                            Padding(
                              padding: const EdgeInsets.fromLTRB(
                                16,
                                12,
                                16,
                                12,
                              ),
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    '认证用户',
                                    style: TextStyle(
                                      color: prism.Theme.of(
                                        context,
                                      ).colorScheme.onSurfaceVariant,
                                      fontSize: 13,
                                    ),
                                  ),
                                  const SizedBox(height: 6),
                                  prism.TextField(
                                    controller: usersController,
                                    minLines: 2,
                                    maxLines: 5,
                                    decoration: const prism.InputDecoration(
                                      hintText: '每行一个用户：名称:密码',
                                      helperText:
                                          'VMess/VLESS/TUIC 可使用第三段 AlterId、Flow 或密码。',
                                      isDense: true,
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          ],
                        ),
                      if (_tlsTypes.contains(type)) ...[
                        EditorGroup(
                          rows: [
                            EditorSwitchRow(
                              title: '启用 TLS',
                              value: tlsEnabled,
                              onChanged: (v) => refresh(() => tlsEnabled = v),
                            ),
                          ],
                        ),
                        if (tlsEnabled) section('TLS', visibleTlsFieldsForUi),
                        if (tlsEnabled &&
                            (const {'1.0', '1.1'}.contains(
                                  controllers['tls.min_version']?.text
                                      .trim(),
                                ) ||
                                const {'1.0', '1.1'}.contains(
                                  controllers['tls.max_version']?.text
                                      .trim(),
                                )))
                          Padding(
                            padding: const EdgeInsets.only(top: 12),
                            child: Text(
                              'TLS 最低/最高版本含 1.0/1.1：内核已删除 TLS 1.0/1.1，'
                              '启动会报错。保存不会自动改写，请手动改为 1.2/1.3 或清空。',
                              style: TextStyle(
                                color: prism.Theme.of(
                                  context,
                                ).colorScheme.error,
                              ),
                            ),
                          ),
                      ],
                      if (_transportTypes.contains(type)) ...[
                        EditorGroup(
                          rows: [
                            EditorSelectRow(
                              title: '传输类型',
                              value: transportChoices
                                  .firstWhere((c) => c.value == transportType)
                                  .label,
                              options: [
                                for (final c in transportChoices) c.label,
                              ],
                              onChanged: (label) => refresh(
                                () => transportType = transportChoices
                                    .firstWhere((c) => c.label == label)
                                    .value,
                              ),
                            ),
                          ],
                        ),
                        if (transportType.isNotEmpty)
                          section('传输选项', _transportFields),
                      ],
                    ],
                    if (error != null)
                      Padding(
                        padding: const EdgeInsets.only(top: 12),
                        child: Text(
                          error!,
                          style: TextStyle(
                            color: prism.Theme.of(context).colorScheme.error,
                          ),
                        ),
                      ),
                  ],
                ),
              ),
            ),
            actions: [
              prism.TextButton(
                onPressed: () => Navigator.pop(context),
                child: const Text('取消'),
              ),
              prism.FilledButton(
                onPressed: () {
                  final tag = controllers['tag']!.text.trim();
                  if (tag.isEmpty) {
                    refresh(() => error = '请填写入站名称');
                    return;
                  }
                  final duplicate = inbounds.whereType<Map>().any(
                    (item) =>
                        item['tag'] == tag && item['tag'] != existing?['tag'],
                  );
                  if (duplicate) {
                    refresh(() => error = '已存在同名入站「$tag」');
                    return;
                  }
                  final port = controllers['listen_port']?.text.trim() ?? '';
                  if (supported &&
                      !const {'tun', 'cloudflared'}.contains(type)) {
                    final parsed = int.tryParse(port);
                    if (parsed == null || parsed < 1 || parsed > 65535) {
                      refresh(() => error = '监听端口必须在 1–65535 之间');
                      return;
                    }
                  }
                  final next = existing == null
                      ? <String, dynamic>{}
                      : Map<String, dynamic>.from(
                          jsonDecode(jsonEncode(existing)) as Map,
                        );
                  if (existing != null && existing['type'] != type) {
                    final keep = <String>{
                      'tag',
                      'type',
                      'detour',
                      ...fieldsFor(type).map((f) => f.path.split('.').first),
                    };
                    if (_userTypes.contains(type)) keep.add('users');
                    if (_tlsTypes.contains(type)) keep.add('tls');
                    if (_transportTypes.contains(type)) keep.add('transport');
                    final knownRoots = <String>{
                      'listen',
                      'listen_port',
                      'detour',
                      'users',
                      'tls',
                      'transport',
                      ...allFields.keys.map((p) => p.split('.').first),
                    };
                    for (final key in knownRoots.difference(keep))
                      next.remove(key);
                  }
                  next['type'] = type;
                  next['tag'] = tag;
                  if (!supported) {
                    final detour = controllers['detour']!.text.trim();
                    if (detour.isEmpty)
                      next.remove('detour');
                    else
                      next['detour'] = detour;
                    Navigator.pop(context, next);
                    return;
                  }
                  final visibleTlsFieldsForType = _tlsFields.where(
                    (f) =>
                        type == 'vless' || !f.path.startsWith('tls.reality.'),
                  );
                  final fields = [
                    ...currentFields,
                    ...visibleTlsFieldsForType,
                    ..._transportFields,
                  ];
                  for (final field in fields) {
                    if (field.kind == 'bool') {
                      if (field.path.startsWith('tls.') && !tlsEnabled)
                        continue;
                      final value = bools[field.path] ?? false;
                      if (value ||
                          _pathValue(existing ?? {}, field.path) == false)
                        _putPath(next, field.path, value);
                      else
                        _removePath(next, field.path);
                      continue;
                    }
                    if (field.path.startsWith('tls.') && !tlsEnabled) continue;
                    if (field.path.startsWith('transport.') &&
                        transportType.isEmpty)
                      continue;
                    final raw = controllers[field.path]?.text.trim() ?? '';
                    if (raw.isEmpty) {
                      _removePath(next, field.path);
                      continue;
                    }
                    Object? value = raw;
                    if (field.kind == 'number') {
                      value = int.tryParse(raw);
                      if (value == null) {
                        refresh(() => error = '「${field.label}」必须是整数');
                        return;
                      }
                    } else if (field.kind == 'list') {
                      value = raw
                          .split(RegExp(r'[,\n]'))
                          .map((v) => v.trim())
                          .where((v) => v.isNotEmpty)
                          .toList();
                    }
                    _putPath(next, field.path, value);
                  }
                  if (!const {'tun', 'cloudflared'}.contains(type)) {
                    final listen = controllers['listen']?.text.trim() ?? '';
                    if (listen.isEmpty)
                      next.remove('listen');
                    else
                      next['listen'] = listen;
                  }
                  final detour = controllers['detour']!.text.trim();
                  if (detour.isEmpty)
                    next.remove('detour');
                  else
                    next['detour'] = detour;
                  if (_userTypes.contains(type)) {
                    final text = usersController.text;
                    if (text.trim() !=
                        formatInboundUsersText(existing ?? {}, type).trim()) {
                      final users = parseInboundUsersText(text, type);
                      if (users.isEmpty)
                        next.remove('users');
                      else
                        next['users'] = users;
                    }
                  }
                  if (_tlsTypes.contains(type)) {
                    if (tlsEnabled) {
                      final tls = next['tls'] is Map
                          ? Map<String, dynamic>.from(next['tls'] as Map)
                          : <String, dynamic>{};
                      tls['enabled'] = true;
                      next['tls'] = tls;
                    } else if (next['tls'] is Map) {
                      (next['tls'] as Map)['enabled'] = false;
                    }
                  }
                  if (_transportTypes.contains(type)) {
                    if (transportType.isEmpty)
                      next.remove('transport');
                    else
                      _putPath(next, 'transport.type', transportType);
                  }
                  if (existing == null) {
                    if (!const {'tun', 'cloudflared'}.contains(type)) {
                      next.putIfAbsent(
                        'listen',
                        () =>
                            const {
                              'direct',
                              'mixed',
                              'socks',
                              'http',
                              'redirect',
                              'tproxy',
                            }.contains(type)
                            ? '127.0.0.1'
                            : '::',
                      );
                      final defaultPort = switch (type) {
                        'direct' => 5353,
                        'mixed' => 2080,
                        'socks' => 1080,
                        'http' => 8080,
                        'shadowsocks' => 8388,
                        'redirect' || 'tproxy' => 12345,
                        'tun' || 'cloudflared' => null,
                        _ => 443,
                      };
                      if (defaultPort != null)
                        next.putIfAbsent('listen_port', () => defaultPort);
                    }
                    if (type == 'tun') {
                      next.putIfAbsent('address', () => ['172.19.0.1/30']);
                      next.putIfAbsent('mtu', () => 9000);
                      next.putIfAbsent('auto_route', () => true);
                      next.putIfAbsent('strict_route', () => true);
                      next.putIfAbsent('stack', () => defaultTunStack);
                    }
                  }
                  Navigator.pop(context, next);
                },
                child: const Text('保存'),
              ),
            ],
          );
        },
      ),
    );
    for (final controller in controllers.values) controller.dispose();
    usersController.dispose();
    return result;
  }

  bool _rewriteInboundReferences(
    Map<String, dynamic> updated,
    String oldTag,
    String newTag,
  ) {
    if (oldTag.isEmpty || oldTag == newTag) return true;
    final updatedInbounds = updated['inbounds'];
    final remaining =
        (updatedInbounds is List
                ? updatedInbounds.whereType<Map>()
                : const <Map>[])
            .where((item) => item['tag'] == oldTag)
            .length;
    if (remaining > 0) return false;
    void rewrite(Map<String, dynamic> rule) {
      final ref = rule['inbound'];
      if (ref == oldTag) {
        rule['inbound'] = newTag;
      } else if (ref is List && ref.contains(oldTag)) {
        rule['inbound'] = ref
            .map((item) => item == oldTag ? newTag : item)
            .toList();
      }
      final children = rule['rules'];
      if (children is List) {
        rule['rules'] = children.map((child) {
          if (child is Map) {
            final copy = Map<String, dynamic>.from(child);
            rewrite(copy);
            return copy;
          }
          return child;
        }).toList();
      }
    }

    for (final path in ['route', 'dns']) {
      final section = updated[path];
      final rules = section is Map ? section['rules'] : null;
      if (rules is List) {
        (section as Map)['rules'] = rules.map((item) {
          if (item is Map) {
            final copy = Map<String, dynamic>.from(item);
            rewrite(copy);
            return copy;
          }
          return item;
        }).toList();
      }
    }
    return true;
  }

  Future<void> _save(
    List<dynamic> next, {
    String? oldTag,
    String? newTag,
  }) async {
    final updated = Map<String, dynamic>.from(root)..['inbounds'] = next;
    if (oldTag != null && newTag != null && oldTag != newTag) {
      if (!_rewriteInboundReferences(updated, oldTag, newTag) && mounted) {
        material.ScaffoldMessenger.of(context).showSnackBar(
          const material.SnackBar(content: Text('存在同名入站，未自动修改规则引用。')),
        );
      }
    }
    await widget.onSave(const JsonEncoder.withIndent('  ').convert(updated));
  }

  Future<void> _add() async {
    if (widget.saving) return;
    final value = await _edit(null);
    if (value == null || !mounted) return;
    await _save([...inbounds, value]);
  }

  Future<void> _editAt(int index) async {
    if (widget.saving || inbounds[index] is! Map) return;
    final value = await _edit(
      Map<String, dynamic>.from(inbounds[index] as Map),
    );
    if (value == null || !mounted) return;
    final oldTag = (inbounds[index] as Map)['tag']?.toString() ?? '';
    final next = List<dynamic>.from(inbounds)..[index] = value;
    await _save(next, oldTag: oldTag, newTag: value['tag']?.toString() ?? '');
  }

  Future<void> _delete(int index) async {
    if (widget.saving) return;
    final accepted = await showEditorConfirm(
      context,
      title: '删除入站',
      message: '此操作会从配置中移除该入站，保存后不可在此页面撤销。',
      confirmLabel: '删除',
      destructive: true,
    );
    if (accepted != true || !mounted) return;
    final previousContent = const JsonEncoder.withIndent('  ').convert(root);
    final messenger = material.ScaffoldMessenger.of(context);
    final next = List<dynamic>.from(inbounds)..removeAt(index);
    await _save(next);
    messenger.showSnackBar(
      material.SnackBar(
        content: const Text('已删除入站'),
        action: material.SnackBarAction(
          label: '撤销',
          onPressed: () => widget.onSave(previousContent),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final entries = [
      for (var i = 0; i < inbounds.length; i++)
        if (inbounds[i] is Map)
          MapEntry(i, Map<String, dynamic>.from(inbounds[i] as Map)),
    ];
    final colors = prism.Theme.of(context).colorScheme;
    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                '${entries.length} 个入站 · 原始数组 ${inbounds.length} 项',
                style: const TextStyle(fontSize: 12),
              ),
            ),
            prism.FilledButton.icon(
              onPressed: widget.saving ? null : _add,
              icon: const Icon(material.Icons.add_rounded, size: 18),
              label: const Text('添加'),
            ),
          ],
        ),
        const SizedBox(height: 12),
        EditorGroup(
          rows: [
            if (inbounds.isEmpty)
              const EditorEmptyRow(message: '暂无入站')
            else
              for (final entry in entries)
                EditorRow(
                  title: _summary(entry.value),
                  subtitle: '第 ${entry.key + 1} 项 · 类型化字段编辑，未知字段保留',
                  trailing: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      prism.IconButton(
                        tooltip: '编辑',
                        onPressed: widget.saving
                            ? null
                            : () => _editAt(entry.key),
                        icon: const Icon(material.Icons.edit_rounded),
                      ),
                    ],
                  ),
                  onTap: widget.saving ? null : () => _editAt(entry.key),
                  onSwipeDelete: widget.saving
                      ? null
                      : () => _delete(entry.key),
                ),
          ],
        ),
        const SizedBox(height: 12),
        Text(
          '覆盖 sing-box 入站协议、监听、认证用户、TLS/Reality、传输与 TUN 字段；未识别字段和嵌套对象在编辑时保留。',
          style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
        ),
      ],
    );
  }
}
