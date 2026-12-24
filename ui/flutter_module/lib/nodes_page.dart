import 'dart:async';
import 'dart:convert';

import 'package:flutter/widgets.dart';
// Prism UI 0.1.3 still targets the in-SDK Material widget types; the
// material import stays only for Icons.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

class NodeManagementPage extends StatefulWidget {
  const NodeManagementPage({
    super.key,
    required this.bridge,
    required this.profileId,
    required this.onBack,
  });

  final SbrBridgeClient bridge;
  final int profileId;
  final VoidCallback onBack;

  @override
  State<NodeManagementPage> createState() => _NodeManagementPageState();
}

class _NodeManagementPageState extends State<NodeManagementPage> {
  static const _groupTypes = {'selector', 'urltest', 'loadbalance'};
  static const _nonNodeTypes = {'direct', 'block', 'dns'};

  SbrProfileDocument? document;
  List<int> nodeRawIndices = [];
  Object? error;
  bool loading = true;
  bool saving = false;
  String query = '';

  @override
  void initState() {
    super.initState();
    unawaited(load());
  }

  Future<void> load() async {
    if (!mounted) return;
    setState(() {
      loading = true;
      error = null;
    });
    try {
      final doc = await widget.bridge.getProfileDocument(widget.profileId);
      final root = jsonDecode(doc.content);
      if (root is! Map<String, dynamic>) {
        throw const FormatException('配置根节点必须是对象');
      }
      final raw = root['outbounds'];
      if (raw is! List) throw const FormatException('outbounds 必须是数组');
      final nodeIndices = <int>[];
      for (var i = 0; i < raw.length; i++) {
        final value = raw[i];
        if (value is! Map) continue;
        final type = value['type'];
        if (type is String &&
            !_groupTypes.contains(type) &&
            !_nonNodeTypes.contains(type)) {
          nodeIndices.add(i);
        }
      }
      if (!mounted) return;
      setState(() {
        document = doc;
        nodeRawIndices = nodeIndices;
        loading = false;
      });
    } catch (e) {
      if (mounted)
        setState(() {
          error = e;
          loading = false;
        });
    }
  }

  Map<String, dynamic>? _nodeAt(int rawIndex) {
    final doc = document;
    if (doc == null) return null;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = root['outbounds'] as List;
    if (rawIndex < 0 || rawIndex >= raw.length || raw[rawIndex] is! Map)
      return null;
    return Map<String, dynamic>.from(raw[rawIndex] as Map);
  }

  List<Map<String, dynamic>> get _visibleNodes {
    final normalized = query.trim().toLowerCase();
    return nodeRawIndices
        .map(_nodeAt)
        .whereType<Map<String, dynamic>>()
        .where((node) {
          if (normalized.isEmpty) return true;
          return [
            node['tag'],
            node['type'],
            node['server'],
            node['server_name'],
            node['server_port'],
            node['username'],
          ].whereType<Object>().any(
            (value) => value.toString().toLowerCase().contains(normalized),
          );
        })
        .toList(growable: false);
  }

  Future<void> _saveOutbounds(List<dynamic> next) async {
    final doc = document;
    if (doc == null || saving || loading) return;
    setState(() {
      saving = true;
      error = null;
    });
    try {
      final root = jsonDecode(doc.content) as Map<String, dynamic>;
      root['outbounds'] = next;
      await widget.bridge.saveProfileContent(
        id: widget.profileId,
        content: const JsonEncoder.withIndent('  ').convert(root),
        revision: doc.revision,
      );
      await load();
    } catch (e) {
      if (mounted) setState(() => error = e);
    } finally {
      if (mounted) setState(() => saving = false);
    }
  }

  static Object? _obfsPassword(Map<String, dynamic> node) =>
      node['obfs'] is Map ? (node['obfs'] as Map)['password'] : null;

  static const _nodeTypes = [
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
    'wireguard',
    'ssh',
  ];

  /// Screenshot-style node form (.42): 基础信息 / 认证 / 选项
  /// grouped rows, values right-aligned, full-screen. Fields are
  /// shown per protocol; every other key in the node object is
  /// preserved verbatim, blank optional fields are removed.
  Future<void> edit({int? rawIndex}) async {
    final current = rawIndex == null
        ? <String, dynamic>{
            'type': 'socks',
            'tag': '',
            'server': '',
            'server_port': 1080,
          }
        : _nodeAt(rawIndex);
    if (current == null) return;
    var type = current['type']?.toString() ?? 'socks';
    final controllers = <String, TextEditingController>{};
    TextEditingController ctl(String key, [Object? initial]) =>
        controllers.putIfAbsent(
          key,
          () => TextEditingController(
            text: (initial ?? current[key])?.toString() ?? '',
          ),
        );
    final tls = current['tls'] is Map
        ? Map<String, dynamic>.from(current['tls'] as Map)
        : <String, dynamic>{};
    final transport = current['transport'] is Map
        ? Map<String, dynamic>.from(current['transport'] as Map)
        : <String, dynamic>{};
    var tlsEnabled = tls['enabled'] == true;
    var tlsInsecure = tls['insecure'] == true;
    var udpEnabled = current['udp'] != false;
    var transportType = transport['type']?.toString() ?? '';
    String? dialogError;

    bool has(Set<String> types) => types.contains(type);
    const uuidTypes = {'vless', 'vmess', 'tuic'};
    const passwordTypes = {
      'shadowsocks',
      'trojan',
      'anytls',
      'hysteria2',
      'hysteria',
      'tuic',
      'naive',
      'shadowtls',
      'snell',
      'cns',
      'http',
      'socks',
      'ssh',
    };
    const usernameTypes = {'http', 'socks', 'naive', 'ssh', 'cns'};
    const tlsTypes = {
      'vless',
      'vmess',
      'trojan',
      'anytls',
      'hysteria2',
      'hysteria',
      'tuic',
      'naive',
      'shadowtls',
      'http',
    };
    const transportTypes = {'vless', 'vmess', 'trojan'};

    final result = await showFullScreenEditor<Map<String, dynamic>>(
      context: context,
      child: StatefulBuilder(
        builder: (ctx, update) => prism.AlertDialog(
          title: rawIndex == null ? '添加本地节点' : '编辑 ${current['tag']}',
          hasFields: true,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              EditorGroup(
                title: '基础信息',
                rows: [
                  EditorSelectRow(
                    title: '类型',
                    value: type,
                    options: _nodeTypes,
                    onChanged: (value) => update(() => type = value),
                  ),
                  EditorValueTextRow(label: '名称', controller: ctl('tag')),
                  EditorValueTextRow(
                    label: '服务器',
                    controller: ctl('server'),
                  ),
                  EditorValueTextRow(
                    label: '端口',
                    controller: ctl('server_port'),
                    keyboardType: TextInputType.number,
                  ),
                ],
              ),
              EditorGroup(
                title: '认证',
                rows: [
                  if (has(usernameTypes))
                    EditorValueTextRow(
                      label: '用户名',
                      controller: ctl('username'),
                    ),
                  if (has(uuidTypes))
                    EditorValueTextRow(label: 'UUID', controller: ctl('uuid')),
                  if (has(passwordTypes))
                    EditorValueTextRow(
                      label: '密码',
                      controller: ctl('password'),
                      obscureText: true,
                    ),
                  if (type == 'shadowsocks')
                    EditorValueTextRow(
                      label: '加密方法',
                      controller: ctl('method'),
                      hint: '如 aes-128-gcm',
                    ),
                  if (type == 'vmess')
                    EditorValueTextRow(
                      label: 'Alter ID',
                      controller: ctl('alter_id'),
                      keyboardType: TextInputType.number,
                    ),
                  if (type == 'vless') ...[
                    EditorValueTextRow(
                      label: 'Flow',
                      controller: ctl('flow'),
                      hint: '如 xtls-rprx-vision',
                    ),
                    EditorValueTextRow(
                      label: 'Encryption',
                      controller: ctl('encryption'),
                      hint: 'none',
                    ),
                  ],
                  if (type == 'hysteria2')
                    EditorValueTextRow(
                      label: '混淆密码',
                      controller: ctl('obfs_password', _obfsPassword(current)),
                      obscureText: true,
                    ),
                  if (!has(usernameTypes) &&
                      !has(uuidTypes) &&
                      !has(passwordTypes))
                    const EditorEmptyRow(message: '此协议无认证字段'),
                ],
              ),
              EditorGroup(
                title: '选项',
                rows: [
                  if (has(tlsTypes)) ...[
                    EditorSwitchRow(
                      title: 'TLS',
                      value: tlsEnabled,
                      onChanged: (value) => update(() => tlsEnabled = value),
                    ),
                    if (tlsEnabled) ...[
                      EditorValueTextRow(
                        label: 'SNI',
                        controller: ctl('tls_server_name', tls['server_name']),
                      ),
                      EditorSwitchRow(
                        title: '跳过证书验证',
                        value: tlsInsecure,
                        onChanged: (value) =>
                            update(() => tlsInsecure = value),
                      ),
                    ],
                  ],
                  if (has(transportTypes)) ...[
                    EditorSelectRow(
                      title: '传输',
                      value: transportType.isEmpty ? 'tcp' : transportType,
                      options: const ['tcp', 'ws', 'grpc', 'httpupgrade'],
                      onChanged: (value) => update(
                        () => transportType = value == 'tcp' ? '' : value,
                      ),
                    ),
                    if (transportType.isNotEmpty)
                      EditorValueTextRow(
                        label: '路径',
                        controller: ctl('transport_path', transport['path']),
                      ),
                  ],
                  EditorSwitchRow(
                    title: 'UDP 转发',
                    value: udpEnabled,
                    onChanged: (value) => update(() => udpEnabled = value),
                  ),
                  EditorValueTextRow(
                    label: '前置代理',
                    controller: ctl('detour'),
                    hint: 'detour tag',
                  ),
                  EditorValueTextRow(
                    label: '域名解析器',
                    controller: ctl('domain_resolver'),
                  ),
                ],
              ),
              if (dialogError != null)
                Padding(
                  padding: const EdgeInsets.only(top: 12),
                  child: Text(
                    dialogError!,
                    style: TextStyle(
                      color: prism.Theme.of(ctx).colorScheme.error,
                      fontSize: 13,
                    ),
                  ),
                ),
              const Padding(
                padding: EdgeInsets.only(top: 12),
                child: Text(
                  '表单外的字段原样保留；清空的可选字段会移除。',
                  style: TextStyle(fontSize: 12),
                ),
              ),
            ],
          ),
          actions: [
            prism.TextButton(
              onPressed: () => Navigator.pop(ctx),
              child: const Text('取消'),
            ),
            prism.FilledButton(
              onPressed: () {
                try {
                  final value = Map<String, dynamic>.from(current);
                  String text(String key) =>
                      controllers[key]?.text.trim() ?? '';
                  void put(String key, [String? raw]) {
                    final v = (raw ?? text(key)).trim();
                    if (v.isEmpty) {
                      value.remove(key);
                    } else {
                      value[key] = v;
                    }
                  }

                  value['type'] = type;
                  if (text('tag').isEmpty) {
                    throw const FormatException('名称不能为空');
                  }
                  if (text('server').isEmpty) {
                    throw const FormatException('服务器不能为空');
                  }
                  final port = int.tryParse(text('server_port'));
                  if (port == null || port < 1 || port > 65535) {
                    throw const FormatException('端口必须是 1-65535');
                  }
                  value['tag'] = text('tag');
                  value['server'] = text('server');
                  value['server_port'] = port;
                  // Protocol fields: write shown ones, strip known
                  // fields of other protocols (type switch).
                  final shown = <String>{
                    if (has(usernameTypes)) 'username',
                    if (has(uuidTypes)) 'uuid',
                    if (has(passwordTypes)) 'password',
                    if (type == 'shadowsocks') 'method',
                    if (type == 'vmess') 'alter_id',
                    if (type == 'vless') ...['flow', 'encryption'],
                  };
                  const known = {
                    'username',
                    'uuid',
                    'password',
                    'method',
                    'alter_id',
                    'flow',
                    'encryption',
                  };
                  for (final key in known) {
                    if (shown.contains(key)) {
                      if (key == 'alter_id') {
                        final alter = int.tryParse(text(key));
                        if (text(key).isNotEmpty && alter == null) {
                          throw const FormatException('Alter ID 必须是数字');
                        }
                        if (alter == null || alter == 0) {
                          value.remove(key);
                        } else {
                          value[key] = alter;
                        }
                      } else {
                        put(key);
                      }
                    } else if (type != current['type']) {
                      value.remove(key);
                    }
                  }
                  if (type == 'hysteria2') {
                    final obfs = text('obfs_password');
                    if (obfs.isEmpty) {
                      value.remove('obfs');
                    } else {
                      final old = current['obfs'] is Map
                          ? Map<String, dynamic>.from(current['obfs'] as Map)
                          : <String, dynamic>{'type': 'salamander'};
                      old['password'] = obfs;
                      value['obfs'] = old;
                    }
                  }
                  if (has(tlsTypes)) {
                    if (tlsEnabled) {
                      final nextTls = Map<String, dynamic>.from(tls)
                        ..['enabled'] = true;
                      final sni = text('tls_server_name');
                      if (sni.isEmpty) {
                        nextTls.remove('server_name');
                      } else {
                        nextTls['server_name'] = sni;
                      }
                      if (tlsInsecure) {
                        nextTls['insecure'] = true;
                      } else {
                        nextTls.remove('insecure');
                      }
                      value['tls'] = nextTls;
                    } else if (current.containsKey('tls')) {
                      value['tls'] = Map<String, dynamic>.from(tls)
                        ..['enabled'] = false;
                    }
                  }
                  if (has(transportTypes)) {
                    if (transportType.isEmpty) {
                      if (current.containsKey('transport')) {
                        value.remove('transport');
                      }
                    } else {
                      final nextTransport =
                          Map<String, dynamic>.from(transport)
                            ..['type'] = transportType;
                      final path = text('transport_path');
                      if (path.isEmpty) {
                        nextTransport.remove('path');
                      } else {
                        nextTransport['path'] = path;
                      }
                      value['transport'] = nextTransport;
                    }
                  }
                  if (udpEnabled) {
                    value.remove('udp');
                  } else {
                    value['udp'] = false;
                  }
                  put('detour');
                  put('domain_resolver');
                  Navigator.pop(ctx, value);
                } catch (e) {
                  update(() => dialogError = '输入无效：$e');
                }
              },
              child: const Text('保存'),
            ),
          ],
        ),
      ),
    );
    Future<void>.delayed(const Duration(milliseconds: 600), () {
      for (final controller in controllers.values) {
        controller.dispose();
      }
    });
    if (result == null || !mounted) return;

    final doc = document;
    if (doc == null) return;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = List<dynamic>.from(root['outbounds'] as List);
    final duplicate = raw.asMap().entries.any((entry) {
      if (entry.key == rawIndex || entry.value is! Map) return false;
      return (entry.value as Map)['tag'] == result['tag'];
    });
    if (duplicate) {
      setState(() => error = StateError('Tag 已存在：${result['tag']}'));
      return;
    }
    if (rawIndex == null) {
      raw.add(result);
    } else {
      if (rawIndex < 0 || rawIndex >= raw.length) return;
      raw[rawIndex] = result;
    }
    await _saveOutbounds(raw);
  }

  Future<void> _delete(int rawIndex) async {
    final node = _nodeAt(rawIndex);
    if (node == null || saving || loading) return;
    final tag = node['tag']?.toString() ?? '未命名节点';
    final confirmed = await showEditorConfirm(
      context,
      title: '删除节点',
      message: '确定删除「$tag」？引用该节点的策略组可能需要同步调整。',
      confirmLabel: '删除',
      destructive: true,
    );
    if (!confirmed || !mounted) return;
    final doc = document;
    if (doc == null) return;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = List<dynamic>.from(root['outbounds'] as List);
    if (rawIndex < 0 || rawIndex >= raw.length) return;
    raw.removeAt(rawIndex);
    await _saveOutbounds(raw);
  }

  Future<void> _move(int rawIndex, int direction) async {
    if (saving || loading) return;
    final position = nodeRawIndices.indexOf(rawIndex);
    final targetPosition = position + direction;
    if (position < 0 ||
        targetPosition < 0 ||
        targetPosition >= nodeRawIndices.length)
      return;
    final doc = document;
    if (doc == null) return;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = List<dynamic>.from(root['outbounds'] as List);
    final targetRaw = nodeRawIndices[targetPosition];
    final value = raw[rawIndex];
    raw[rawIndex] = raw[targetRaw];
    raw[targetRaw] = value;
    await _saveOutbounds(raw);
  }

  @override
  Widget build(BuildContext context) {
    final visible = _visibleNodes;
    final colors = prism.Theme.of(context).colorScheme;
    return EdgeSwipeBack(
      onBack: widget.onBack,
      child: Column(
        children: [
          PrismPageHeader(
            title: '本地节点',
            onBack: widget.onBack,
            trailing: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                prism.IconButton(
                  tooltip: '刷新',
                  onPressed: loading || saving ? null : load,
                  icon: Icon(
                    material.Icons.refresh_rounded,
                    color: colors.onSurface,
                  ),
                ),
                const SizedBox(width: 8),
                prism.FilledButton.icon(
                  onPressed: loading || saving ? null : () => edit(),
                  icon: const Icon(material.Icons.add_rounded),
                  label: const Text('添加'),
                ),
              ],
            ),
          ),
          Expanded(
            child: ListView(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
              children: [
                if (loading || saving) ...[
                  const prism.LinearProgressIndicator(),
                  const SizedBox(height: 12),
                ],
                if (nodeRawIndices.isNotEmpty) ...[
                  prism.SearchField(
                    onChanged: (value) => setState(() => query = value),
                    hintText: '搜索 Tag、类型、服务器或用户名',
                  ),
                  const SizedBox(height: 16),
                ],
                if (error != null)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 12),
                    child: Text(
                      '操作失败：$error',
                      style: TextStyle(color: colors.error),
                    ),
                  ),
                if (!loading && nodeRawIndices.isEmpty)
                  const EditorGroup(
                    rows: [EditorEmptyRow(message: '当前配置没有本地节点。')],
                  ),
                if (!loading && nodeRawIndices.isNotEmpty && visible.isEmpty)
                  const EditorGroup(
                    rows: [EditorEmptyRow(message: '没有匹配的节点。')],
                  ),
                if (visible.isNotEmpty)
                  EditorGroup(
                    rows: [
                      for (var i = 0; i < visible.length; i++)
                        EditorRow(
                          onSwipeDelete: saving || loading
                              ? null
                              : () => unawaited(
                                  _delete(
                                    nodeRawIndices.firstWhere(
                                      (index) =>
                                          _nodeAt(index)?['tag'] ==
                                          visible[i]['tag'],
                                    ),
                                  ),
                                ),
                          title: visible[i]['tag']?.toString() ?? '未命名节点',
                          subtitle: [
                            visible[i]['type']?.toString() ?? '未知类型',
                            if (visible[i]['server'] != null)
                              visible[i]['server'].toString(),
                            if (visible[i]['server_port'] != null)
                              visible[i]['server_port'].toString(),
                          ].join(' · '),
                          trailing: prism.PopupAnchor(
                            targetBuilder: (open) => prism.IconButton(
                              tooltip: '操作',
                              onPressed: saving || loading ? null : open,
                              icon: Icon(
                                material.Icons.more_vert_rounded,
                                color: colors.onSurfaceVariant,
                              ),
                            ),
                            popupBuilder: (ctx) {
                              final rawIndex = nodeRawIndices.firstWhere(
                                (index) =>
                                    _nodeAt(index)?['tag'] == visible[i]['tag'],
                              );
                              final position = nodeRawIndices.indexOf(rawIndex);
                              return prism.PopupMenu(
                                items: [
                                  prism.PopupMenuItem(
                                    label: '编辑',
                                    onPressed: () =>
                                        unawaited(edit(rawIndex: rawIndex)),
                                  ),
                                  if (position > 0)
                                    prism.PopupMenuItem(
                                      label: '上移',
                                      onPressed: () =>
                                          unawaited(_move(rawIndex, -1)),
                                    ),
                                  if (position < nodeRawIndices.length - 1)
                                    prism.PopupMenuItem(
                                      label: '下移',
                                      onPressed: () =>
                                          unawaited(_move(rawIndex, 1)),
                                    ),
                                  prism.PopupMenuItem(
                                    label: '删除',
                                    danger: true,
                                    onPressed: () =>
                                        unawaited(_delete(rawIndex)),
                                  ),
                                ],
                              );
                            },
                          ),
                        ),
                    ],
                  ),
                if (document != null)
                  Padding(
                    padding: const EdgeInsets.only(top: 16),
                    child: Text(
                      '写入使用配置 revision ${document!.revision.substring(0, document!.revision.length > 12 ? 12 : document!.revision.length)}；非节点出站与其他配置字段不会被重建。',
                      style: TextStyle(
                        color: colors.onSurfaceVariant,
                        fontSize: 12,
                      ),
                    ),
                  ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
