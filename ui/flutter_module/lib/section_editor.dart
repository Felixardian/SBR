import 'dart:convert';

// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

/// Top-level section visual editor (.42): the seven sections that
/// previously had no entry (endpoints / http_clients / ntp /
/// certificate / certificate_providers / services /
/// network_namespaces). List sections edit one object at a time
/// as highlighted JSON (unknown fields preserved, swipe-delete,
/// long-press reorder); object sections (ntp/certificate) edit
/// the whole object, with section removal.
class TopLevelSectionEditor extends StatefulWidget {
  const TopLevelSectionEditor({
    super.key,
    required this.content,
    required this.saving,
    required this.section,
    required this.title,
    required this.isList,
    required this.onSave,
  });
  final String content;
  final bool saving;
  final String section;
  final String title;
  final bool isList;
  final Future<void> Function(String content) onSave;

  @override
  State<TopLevelSectionEditor> createState() => _TopLevelSectionEditorState();
}

class _TopLevelSectionEditorState extends State<TopLevelSectionEditor> {
  late Map<String, dynamic> _root;

  @override
  void initState() {
    super.initState();
    _decode();
  }

  @override
  void didUpdateWidget(covariant TopLevelSectionEditor oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.content != widget.content) _decode();
  }

  void _decode() {
    final decoded = jsonDecode(widget.content);
    if (decoded is! Map<String, dynamic>) {
      throw const FormatException('配置根节点必须是 JSON 对象');
    }
    _root = decoded;
  }

  List<dynamic> get _items {
    final value = _root[widget.section];
    return value is List ? List<dynamic>.from(value) : <dynamic>[];
  }

  Future<void> _saveRoot(Map<String, dynamic> root) =>
      widget.onSave(const JsonEncoder.withIndent('  ').convert(root));

  Future<Map<String, dynamic>?> _editObject(
    Map<String, dynamic> initial,
    String title,
  ) async {
    final controller = JsonHighlightController(
      text: const JsonEncoder.withIndent('  ').convert(initial),
    );
    String? error;
    final accepted = await showFullScreenEditor<Map<String, dynamic>>(
      context: context,
      child: StatefulBuilder(
        builder: (context, refresh) => prism.AlertDialog(
          title: title,
          hasFields: true,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              SizedBox(
                height: MediaQuery.sizeOf(context).height * 0.55,
                child: JsonCodeEditor(controller: controller),
              ),
              if (error != null)
                Padding(
                  padding: const EdgeInsets.only(top: 12),
                  child: Text(
                    error!,
                    style: TextStyle(
                      color: prism.Theme.of(context).colorScheme.error,
                      fontSize: 13,
                    ),
                  ),
                ),
            ],
          ),
          actions: [
            prism.TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('取消'),
            ),
            prism.FilledButton(
              onPressed: () {
                try {
                  final value = jsonDecode(controller.text);
                  if (value is! Map<String, dynamic>) {
                    throw const FormatException('必须是 JSON 对象');
                  }
                  Navigator.pop(context, value);
                } catch (e) {
                  refresh(() => error = 'JSON 无效：$e');
                }
              },
              child: const Text('应用'),
            ),
          ],
        ),
      ),
    );
    Future<void>.delayed(
      const Duration(milliseconds: 600),
      controller.dispose,
    );
    return accepted;
  }

  Future<Map<String, dynamic>?> _editForm(
    Map<String, dynamic> initial,
    String title,
  ) {
    return showFullScreenEditor<Map<String, dynamic>>(
      context: context,
      child: _SectionFormPage(
        section: widget.section,
        title: title,
        initial: initial,
        onJsonFallback: (current) => _editObject(current, '$title · JSON'),
      ),
    );
  }

  Future<void> _mutateItem(int? index) async {
    if (widget.saving) return;
    final items = _items;
    final firstType = _schemas(widget.section).keys.first;
    final initial = index == null
        ? <String, dynamic>{
            if (firstType.isNotEmpty) 'type': firstType,
            'tag': '',
          }
        : Map<String, dynamic>.from(items[index] as Map);
    final edited = await _editForm(
      initial,
      index == null ? '添加${widget.title}' : '编辑 ${initial['tag'] ?? ''}',
    );
    if (edited == null || !mounted) return;
    final next = List<dynamic>.from(items);
    if (index == null) {
      next.add(edited);
    } else {
      next[index] = edited;
    }
    await _saveRoot(Map<String, dynamic>.from(_root)
      ..[widget.section] = next);
  }

  Future<void> _deleteItem(int index) async {
    final accepted = await showEditorConfirm(
      context,
      title: '删除${widget.title}',
      message: '删除后会写入配置。',
      confirmLabel: '删除',
      destructive: true,
    );
    if (accepted != true || !mounted) return;
    final next = List<dynamic>.from(_items)..removeAt(index);
    final root = Map<String, dynamic>.from(_root);
    if (next.isEmpty) {
      root.remove(widget.section);
    } else {
      root[widget.section] = next;
    }
    await _saveRoot(root);
  }

  Future<void> _moveItem(int from, int target) async {
    if (from == target) return;
    final next = List<dynamic>.from(_items);
    final item = next.removeAt(from);
    next.insert(target, item);
    await _saveRoot(Map<String, dynamic>.from(_root)
      ..[widget.section] = next);
  }

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    if (!widget.isList) {
      final value = _root[widget.section];
      return ListView(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
        children: [
          EditorGroup(
            title: widget.title,
            rows: [
              EditorRow(
                title: value is Map ? '已配置' : '未配置',
                subtitle: value is Map
                    ? value.keys.take(4).join(' · ')
                    : '点击添加 ${widget.section} 对象',
                chevron: true,
                onTap: widget.saving
                    ? null
                    : () async {
                        final edited = await _editForm(
                          value is Map
                              ? Map<String, dynamic>.from(value)
                              : <String, dynamic>{},
                          '编辑${widget.title}',
                        );
                        if (edited == null || !mounted) return;
                        await _saveRoot(
                          Map<String, dynamic>.from(_root)
                            ..[widget.section] = edited,
                        );
                      },
              ),
              if (value is Map)
                EditorRow(
                  title: '删除整个 ${widget.section} 段',
                  titleColor: colors.error,
                  onTap: widget.saving
                      ? null
                      : () async {
                          final accepted = await showEditorConfirm(
                            context,
                            title: '删除${widget.title}',
                            message: '整段 ${widget.section} 会从配置移除。',
                            confirmLabel: '删除',
                            destructive: true,
                          );
                          if (accepted != true || !mounted) return;
                          await _saveRoot(
                            Map<String, dynamic>.from(_root)
                              ..remove(widget.section),
                          );
                        },
                ),
            ],
          ),
        ],
      );
    }
    final items = _items;
    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                '${items.length} 项 · ${widget.section}',
                style: const TextStyle(fontSize: 12),
              ),
            ),
            prism.FilledButton.icon(
              onPressed: widget.saving ? null : () => _mutateItem(null),
              icon: const Icon(material.Icons.add_rounded, size: 18),
              label: const Text('添加'),
            ),
          ],
        ),
        const SizedBox(height: 12),
        EditorGroup(
          rows: [
            if (items.isEmpty)
              EditorEmptyRow(message: '暂无${widget.title}')
            else
              for (var index = 0; index < items.length; index++)
                if (items[index] is Map)
                  EditorRow(
                    title:
                        (items[index] as Map)['tag']?.toString() ??
                        '${widget.title} ${index + 1}',
                    subtitle: (items[index] as Map)['type']?.toString() ?? '',
                    chevron: true,
                    onTap: widget.saving ? null : () => _mutateItem(index),
                    onSwipeDelete: widget.saving
                        ? null
                        : () => _deleteItem(index),
                    dragIndex: widget.saving ? null : index,
                    onDropIndex: widget.saving
                        ? null
                        : (from) => _moveItem(from, index),
                  )
                else
                  EditorRow(
                    title: '保留的非对象项 #${index + 1}',
                    subtitle: jsonEncode(items[index]),
                  ),
          ],
        ),
        const SizedBox(height: 12),
        Text(
          '可视化表单编辑，JSON 兜底；未知字段与非对象项保留，左滑删除、长按排序。',
          style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
        ),
      ],
    );
  }
}

/// Visual form for the seven advanced sections: type selector,
/// field rows per type, template defaults on add, JSON fallback
/// kept for deep/unknown fields (preserved on save).
typedef _Field = (String, String, String, List<String>);

_Field _t(String k, String l) => (k, l, 'text', const []);
_Field _n(String k, String l) => (k, l, 'number', const []);
_Field _b(String k, String l) => (k, l, 'bool', const []);
_Field _c(String k, String l) => (k, l, 'csv', const []);
_Field _j(String k, String l) => (k, l, 'json', const []);
_Field _s(String k, String l, List<String> o) => (k, l, 'select', o);

List<_Field> _dial() => [
      _t('detour', '前置代理 detour'),
      _t('domain_resolver', '域名解析器'),
      _t('bind_interface', '绑定接口'),
      _n('routing_mark', '路由标记'),
    ];
List<_Field> _server() => [
      _t('tag', '名称 tag'),
      _t('server', '服务器'),
      _n('server_port', '端口'),
      _t('username', '用户名'),
      _t('password', '密码'),
      _c('local_address', '本地地址（逗号分隔）'),
      _n('mtu', 'MTU'),
      ..._dial(),
    ];
List<_Field> _listen() => [
      _t('tag', '名称 tag'),
      _t('listen', '监听地址'),
      _n('listen_port', '监听端口'),
      _j('users', '用户 users（JSON）'),
      _j('tls', 'TLS（JSON）'),
      ..._dial(),
    ];

Map<String, List<_Field>> _schemas(String section) => switch (section) {
      'endpoints' => {
          'wireguard': [
            _t('tag', '名称 tag'), _n('mtu', 'MTU'),
            _c('address', '地址（逗号分隔）'),
            _t('private_key', '私钥'), _j('peers', 'Peers（JSON 数组）'),
            _n('listen_port', '监听端口'), _b('system', '系统接口'),
            _t('name', '接口名'), _t('udp_timeout', 'UDP 超时'),
            _n('workers', 'Workers'), _b('on_demand', '按需断开 on_demand'),
            ..._dial(),
          ],
          'tailscale': [
            _t('tag', '名称 tag'), _t('state_directory', '状态目录'),
            _t('auth_key', 'Auth Key'), _t('control_url', '控制 URL'),
            _b('ephemeral', '临时节点'), _t('hostname', '主机名'),
            _b('accept_routes', '接受路由'), _t('exit_node', '出口节点'),
            _b('exit_node_allow_lan_access', '出口允许局域网'),
            _c('advertise_routes', '广播路由（逗号分隔）'),
            _b('advertise_exit_node', '广播为出口'),
            _c('advertise_tags', '广播标签（逗号分隔）'),
            // derp_*/wireguard_dialer/system_interface*/
            // ssh_server/taildrop_directory are explicit kernel
            // start errors (tsnet sidecar has no such hooks), so
            // they are not offered here; existing values are
            // flagged with a warning + clear action instead.
            _n('listen_port', '监听端口'),
            _t('udp_timeout', 'UDP 超时'),
            _n('relay_server_port', '中继端口'),
            _c('relay_server_static_endpoints', '中继静态端点（逗号分隔）'),
            _b('on_demand', '按需断开 on_demand'), ..._dial(),
          ],
          'openconnect': _server(),
          'openvpn-client': _server(),
          'openvpn-server': _listen(),
          'masque-client': [
            ..._server(), _t('private_key', '私钥'),
            _t('public_key', '公钥'), _t('profile', 'Profile'),
          ],
          'masque-server': _listen(),
          'ikev2-client': [
            ..._server(), _c('remote_address', '远端地址（逗号分隔）'),
          ],
          'ikev2-server': _listen(),
          'sstp-client': _server(),
          'sstp-server': _listen(),
        },
      'http_clients' => {
          '': [
            _t('tag', '名称 tag'),
            _s('engine', '引擎', const ['', 'go', 'apple']),
            _s('version', 'HTTP 版本', const ['', '1.1', '2', '3']),
            _j('headers', '请求头 headers（JSON）'),
            _j('tls', 'TLS（JSON）'),
            _t('connect_timeout', '连接超时'),
            _t('read_idle_timeout', '读空闲超时'),
            _t('ping_timeout', 'Ping 超时'), ..._dial(),
          ],
        },
      'ntp' => {
          '': [
            _b('enabled', '启用'), _t('server', '服务器'),
            _n('server_port', '端口'), _t('interval', '间隔'),
            _b('write_to_system', '写入系统时间'), ..._dial(),
          ],
        },
      'certificate' => {
          '': [
            _s('store', '证书库',
                const ['', 'system', 'mozilla', 'chrome', 'none']),
            _c('certificate', '证书（逗号分隔）'),
            _t('certificate_path', '证书路径'),
            _t('certificate_directory_path', '证书目录'),
          ],
        },
      'certificate_providers' => {
          'acme': [
            _t('tag', '名称 tag'), _c('domain', '域名（逗号分隔）'),
            _t('email', '邮箱'),
            _s('provider', '提供商', const ['', 'letsencrypt', 'zerossl']),
            _t('data_directory', '数据目录'),
            _t('default_server_name', '默认 SNI'),
            _b('disable_http_challenge', '禁用 HTTP 验证'),
            _b('disable_tls_alpn_challenge', '禁用 TLS-ALPN 验证'),
            _n('alternative_http_port', '备用 HTTP 端口'),
            _n('alternative_tls_port', '备用 TLS 端口'),
            _j('external_account', '外部账户（JSON）'), ..._dial(),
          ],
          'cloudflare-origin-ca': [
            _t('tag', '名称 tag'), _c('domain', '域名（逗号分隔）'),
            _t('api_token', 'API Token'),
            _n('requested_validity', '有效期（天）'),
            _t('data_directory', '数据目录'), ..._dial(),
          ],
          'tailscale': [_t('tag', '名称 tag'), _t('endpoint', '端点')],
        },
      'services' => {
          'derp': [
            ..._listen(), _t('config_path', '配置路径'),
            _c('verify_client_endpoint', '验证端点（逗号分隔）'),
            _t('verify_client_url', '验证 URL'), _t('home', 'Home'),
            _c('mesh_with', 'Mesh 节点（逗号分隔）'),
            _t('mesh_psk', 'Mesh PSK'),
          ],
          'resolved': _listen(),
          'ssm-api': [
            ..._listen(), _t('cache_path', '缓存路径'),
            _j('servers', 'Servers（JSON）'),
          ],
          'api': [
            ..._listen(), _t('secret', 'Secret'),
            _j('dashboard', 'Dashboard（JSON）'),
          ],
          'ccm': _listen(),
          'ocm': _listen(),
          'oom-killer': [
            _t('tag', '名称 tag'), _t('memory_limit', '内存上限'),
            _t('interval', '间隔'), _b('disabled', '禁用'),
          ],
          'usbip-server': _listen(),
          'usbip-client': _server(),
          'hysteria-realm': [
            ..._listen(), _j('auth', 'Auth（JSON）'),
          ],
        },
      'network_namespaces' => {
          'default': [_t('tag', '名称 tag'), _t('path', '路径')],
          'unshare': [_t('tag', '名称 tag'), _t('pid_file', 'PID 文件')],
        },
      _ => {'': [_t('tag', '名称 tag')]},
    };

/// Tailscale endpoint fields the kernel rejects at start with
/// an explicit error (the tsnet sidecar has no system-interface,
/// SSH-server, Taildrop, custom-DERP or DERP/WireGuard-dialer
/// hooks). They are not offered in the form; this lists the ones
/// actually present with a value the kernel would reject,
/// mirroring the kernel's own checks (empty dialer objects and
/// disabled ssh_server are accepted there).
List<String> unsupportedTailscaleFieldsPresent(Map<String, dynamic> item) {
  bool nonEmpty(Object? v) =>
      v != null &&
      v != false &&
      v != 0 &&
      v != '' &&
      !(v is List && v.isEmpty) &&
      !(v is Map && v.isEmpty);
  final ssh = item['ssh_server'];
  final sshEnabled = ssh == true || (ssh is Map && ssh['enabled'] == true);
  return [
    if (item['system_interface'] == true) 'system_interface',
    if (nonEmpty(item['system_interface_name'])) 'system_interface_name',
    if (nonEmpty(item['system_interface_mtu'])) 'system_interface_mtu',
    if (item['system_interface_gso'] == true) 'system_interface_gso',
    if (sshEnabled) 'ssh_server',
    if (nonEmpty(item['taildrop_directory'])) 'taildrop_directory',
    if (nonEmpty(item['derp_region'])) 'derp_region',
    if (nonEmpty(item['derp_servers'])) 'derp_servers',
    if (item['disable_control_derp_servers'] == true)
      'disable_control_derp_servers',
    if (nonEmpty(item['derp_dialer'])) 'derp_dialer',
    if (nonEmpty(item['wireguard_dialer'])) 'wireguard_dialer',
  ];
}

class _SectionFormPage extends StatefulWidget {
  const _SectionFormPage({
    required this.section,
    required this.title,
    required this.initial,
    required this.onJsonFallback,
  });
  final String section;
  final String title;
  final Map<String, dynamic> initial;
  final Future<Map<String, dynamic>?> Function(Map<String, dynamic>) onJsonFallback;

  @override
  State<_SectionFormPage> createState() => _SectionFormPageState();
}

class _SectionFormPageState extends State<_SectionFormPage> {
  late Map<String, dynamic> _base;
  late String _type;
  final _controllers = <String, TextEditingController>{};
  final _bools = <String, bool>{};
  final _selects = <String, String>{};
  String? _error;

  Map<String, List<_Field>> get _types => _schemas(widget.section);

  /// Typeless object sections (ntp/certificate/http_clients)
  /// have a single '' schema; typed list sections key by type.
  bool get _typeless => _types.length == 1 && _types.keys.first.isEmpty;
  bool get _knownType => _typeless || _types.containsKey(_type);

  /// Unknown types get a tag-only form: the original type and
  /// every other field are preserved verbatim on save instead
  /// of being coerced to the first known type.
  List<_Field> get _fields => _types[_type] ?? [_t('tag', '名称 tag')];

  @override
  void initState() {
    super.initState();
    _load(widget.initial);
  }

  void _load(Map<String, dynamic> value) {
    _base = Map<String, dynamic>.from(value);
    final rawType = value['type']?.toString() ?? '';
    // Keep an unknown type as-is (tag-only form, preserved on
    // save); only typeless sections and brand-new items fall
    // back to the first schema type.
    _type = _typeless ? '' : (rawType.isEmpty ? _types.keys.first : rawType);
    for (final c in _controllers.values) {
      c.dispose();
    }
    _controllers.clear();
    _bools.clear();
    _selects.clear();
    for (final (key, _, kind, _) in _fields) {
      final v = value[key];
      switch (kind) {
        case 'bool':
          _bools[key] = v == true;
        case 'select':
          _selects[key] = v?.toString() ?? '';
        case 'csv':
          _controllers[key] = TextEditingController(
            text: v is List ? v.join(', ') : (v?.toString() ?? ''),
          );
        case 'json':
          _controllers[key] = TextEditingController(
            text: v == null ? '' : jsonEncode(v),
          );
        default:
          _controllers[key] =
              TextEditingController(text: v?.toString() ?? '');
      }
    }
  }

  @override
  void dispose() {
    for (final c in _controllers.values) {
      c.dispose();
    }
    super.dispose();
  }

  Map<String, dynamic> _collect() {
    final out = Map<String, dynamic>.from(_base);
    if (_types.length > 1 || _type.isNotEmpty) out['type'] = _type;
    for (final (key, label, kind, _) in _fields) {
      switch (kind) {
        case 'bool':
          if (_bools[key] == true) {
            out[key] = true;
          } else {
            out.remove(key);
          }
        case 'select':
          final v = _selects[key] ?? '';
          if (v.isEmpty) {
            out.remove(key);
          } else {
            out[key] = v;
          }
        case 'csv':
          final parts = _controllers[key]!
              .text
              .split(',')
              .map((e) => e.trim())
              .where((e) => e.isNotEmpty)
              .toList();
          if (parts.isEmpty) {
            out.remove(key);
          } else {
            out[key] = parts;
          }
        case 'json':
          final text = _controllers[key]!.text.trim();
          if (text.isEmpty) {
            out.remove(key);
          } else {
            try {
              out[key] = jsonDecode(text);
            } catch (_) {
              throw FormatException('$label 不是有效 JSON');
            }
          }
        case 'number':
          final text = _controllers[key]!.text.trim();
          if (text.isEmpty) {
            out.remove(key);
          } else {
            final parsed = int.tryParse(text) ?? double.tryParse(text);
            if (parsed == null) throw FormatException('$label 必须是数字');
            out[key] = parsed;
          }
        default:
          final text = _controllers[key]!.text.trim();
          if (text.isEmpty) {
            out.remove(key);
          } else {
            out[key] = text;
          }
      }
    }
    return out;
  }

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    final unsupportedTailscale =
        widget.section == 'endpoints' && _type == 'tailscale'
            ? unsupportedTailscaleFieldsPresent(_base)
            : const <String>[];
    return EditorFullScreenPage(
      title: widget.title,
      actions: [
        prism.TextButton(
          onPressed: () => Navigator.pop(context),
          child: const Text('取消'),
        ),
        prism.TextButton(
          onPressed: () async {
            try {
              final edited = await widget.onJsonFallback(_collect());
              if (edited != null && mounted) {
                setState(() => _load(edited));
              }
            } catch (e) {
              setState(() => _error = '$e');
            }
          },
          child: const Text('JSON 编辑'),
        ),
        prism.FilledButton(
          onPressed: () {
            try {
              Navigator.pop(context, _collect());
            } catch (e) {
              setState(() => _error = '$e');
            }
          },
          child: const Text('应用'),
        ),
      ],
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (_types.length > 1)
            EditorGroup(
              title: '类型',
              rows: [
                EditorSelectRow(
                  title: 'type',
                  value: _type,
                  // Current type stays listed even when unknown,
                  // so opening the editor never rewrites it.
                  options: [
                    ..._types.keys,
                    if (!_types.containsKey(_type)) _type,
                  ],
                  onChanged: (value) => setState(() {
                    final current = _collect();
                    current['type'] = value;
                    _load(current);
                  }),
                ),
              ],
            ),
          if (!_knownType)
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Text(
                '未知类型「$_type」：此编辑器不认识该类型，只能改名称；'
                '原类型与全部字段保存时原样保留，深层修改请用 JSON 编辑。',
                style: TextStyle(color: colors.error, fontSize: 13),
              ),
            ),
          if (unsupportedTailscale.isNotEmpty) ...[
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Text(
                '含内核不支持的字段 ${unsupportedTailscale.join('、')}：'
                '内核启动会明确报错。这些字段不在表单里提供，保存时原样保留；'
                '可点下方按钮清除，或用 JSON 编辑处理。',
                style: TextStyle(color: colors.error, fontSize: 13),
              ),
            ),
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: prism.OutlinedButton(
                onPressed: () => setState(() {
                  for (final key in unsupportedTailscale) {
                    _base.remove(key);
                  }
                }),
                child: const Text('清除这些不支持字段'),
              ),
            ),
          ],
          EditorGroup(
            title: '字段',
            rows: [
              for (final (key, label, kind, options) in _fields)
                if (kind == 'bool')
                  EditorSwitchRow(
                    title: label,
                    value: _bools[key] ?? false,
                    onChanged: (v) => setState(() => _bools[key] = v),
                  )
                else if (kind == 'select')
                  EditorSelectRow(
                    title: label,
                    value: _selects[key] ?? '',
                    options: options,
                    onChanged: (v) => setState(() => _selects[key] = v),
                  )
                else
                  EditorTextRow(
                    label: label,
                    controller: _controllers[key]!,
                    hint: '未设置',
                    obscureText: key.contains('password') ||
                        key.contains('private_key') ||
                        key.contains('secret') ||
                        key.contains('token') ||
                        key.contains('auth_key'),
                    keyboardType: kind == 'number'
                        ? TextInputType.number
                        : TextInputType.text,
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
            padding: const EdgeInsets.only(top: 12),
            child: Text(
              '空白字段不写入；深层与未知字段保留，可用 JSON 编辑兜底。',
              style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
            ),
          ),
        ],
      ),
    );
  }
}
