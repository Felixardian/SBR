import 'dart:async';
import 'dart:convert';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';
import 'package:sbr_flutter_ui/tool_shared.dart';

class TailscalePage extends StatefulWidget {
  const TailscalePage({
    super.key,
    required this.bridge,
    required this.profileId,
    required this.onBack,
    this.initialRuntime,
    this.onChanged,
  });

  final SbrBridgeClient bridge;
  final int profileId;
  final VoidCallback onBack;
  final WireMap? initialRuntime;
  final VoidCallback? onChanged;

  @override
  State<TailscalePage> createState() => _TailscalePageState();
}

class _TailscalePageState extends State<TailscalePage> {
  WireMap? _data;
  WireMap? _runtime;
  String? _error;
  bool _loading = true;
  bool _busy = false;
  final Map<String, TextEditingController> _fields = {
    'detour': TextEditingController(),
    'hostname': TextEditingController(),
    'control_url': TextEditingController(),
    'auth_key': TextEditingController(),
  };

  @override
  void initState() {
    super.initState();
    _runtime = widget.initialRuntime;
    _load();
  }

  @override
  void didUpdateWidget(covariant TailscalePage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(widget.initialRuntime, oldWidget.initialRuntime) &&
        widget.initialRuntime != null) {
      _runtime = widget.initialRuntime;
    }
  }

  @override
  void dispose() {
    widget.bridge.stopTailscaleStatus();
    for (final controller in _fields.values) {
      controller.dispose();
    }
    super.dispose();
  }

  Future<void> _load() async {
    try {
      if (widget.profileId <= 0) throw StateError('请先创建并选择一个配置。');
      final config = await widget.bridge.getTailscaleConfig(widget.profileId);
      _data = config;
      _syncFields();
      final runtime = await widget.bridge.startTailscaleStatus();
      if (mounted) setState(() { _runtime = runtime; _error = null; _loading = false; });
    } catch (error) {
      if (mounted) setState(() { _error = error.toString(); _loading = false; });
    }
  }

  void _syncFields() {
    final endpoint = _decodedEndpoint();
    for (final key in ['detour', 'hostname', 'control_url']) {
      _fields[key]!.text = endpoint[key]?.toString() ?? '';
    }
    _fields['auth_key']!.clear();
  }

  Map<String, Object?> _decodedEndpoint() {
    final raw = _data?['endpointJson'];
    if (raw is! String || raw.isEmpty) return {};
    try {
      final value = jsonDecode(raw);
      if (value is Map) return value.map((key, value) => MapEntry(key.toString(), value));
    } catch (_) {}
    return {};
  }

  String _peerText(Map peer) {
    final addresses = (peer['tailscaleIPs'] as List? ?? const []).join(', ');
    return [peer['os'], addresses]
        .where((item) => item != null && item.toString().isNotEmpty)
        .join(' · ');
  }

  Future<void> _update({bool? enabled, String? field, Object? value}) async {
    final current = _data;
    if (current == null || _busy) return;
    setState(() { _busy = true; _error = null; });
    try {
      final fresh = await widget.bridge.updateTailscaleConfig(
        profileId: widget.profileId,
        revision: current['revision'] as String,
        enabled: enabled,
        field: field,
        value: value,
      );
      if (!mounted) return;
      setState(() => _data = fresh);
      _syncFields();
      widget.onChanged?.call();
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
      try {
        final fresh = await widget.bridge.getTailscaleConfig(widget.profileId);
        if (mounted) setState(() => _data = fresh);
        _syncFields();
      } catch (_) {}
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _openAuth(String url) async {
    try {
      await widget.bridge.openTailscaleAuthUrl(url);
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    }
  }

  Widget _textEditor(String key, String label, {bool secret = false}) => Row(
        crossAxisAlignment: CrossAxisAlignment.end,
        children: [
          Expanded(child: EditorTextRow(
            label: label,
            controller: _fields[key]!,
            obscureText: secret,
            enabled: !_busy && (_data?['enabled'] == true),
          )),
          Padding(
            padding: const EdgeInsets.only(right: 8, bottom: 6),
            child: prism.IconButton(
              tooltip: '保存',
              onPressed: _busy || _data?['enabled'] != true
                  ? null
                  : () => _update(field: key, value: _fields[key]!.text.trim()),
              icon: const Icon(material.Icons.save_outlined),
            ),
          ),
        ],
      );

  Widget _tailscaleBody() {
    final data = _data ?? const <String, Object?>{};
    final endpoint = _decodedEndpoint();
    final runtimeEndpoints = (_runtime?['endpoints'] as List? ?? const []).whereType<Map>().toList();
    final peers = runtimeEndpoints.expand((item) => (item['peers'] as List? ?? const []).whereType<Map>()).toList();
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      ToolSection(title: '配置', children: [
        EditorSwitchRow(
          value: data['enabled'] == true,
          onChanged: _busy ? null : (value) => _update(enabled: value),
          title: '启用 Tailscale',
          subtitle: '修改当前配置的 Tailscale endpoint；重启服务后生效。',
        ),
        EditorRow(title: '前置代理', subtitle: (endpoint['detour'] ?? '直连').toString()),
        for (final entry in [('hostname', '设备名称'), ('control_url', '控制服务器')])
          _textEditor(entry.$1, entry.$2),
        for (final entry in [
          ('ephemeral', '临时设备'),
          ('accept_routes', '接受子网路由'),
          ('exit_node_allow_lan_access', '出口节点允许访问局域网'),
          ('advertise_exit_node', '宣告为出口节点'),
        ])
          EditorSwitchRow(
            value: endpoint[entry.$1] == true,
            onChanged: _busy || data['enabled'] != true
                ? null
                : (value) => _update(field: entry.$1, value: value),
            title: entry.$2,
          ),
        _textEditor('detour', '前置代理（tag）'),
        _textEditor(
          'auth_key',
          data['hasAuthKey'] == true ? '认证密钥（已设置，输入新值可替换）' : '认证密钥（留空使用浏览器登录）',
          secret: true,
        ),
        if ((data['extraEndpointCount'] as num? ?? 0) > 0)
          const Padding(
            padding: EdgeInsets.all(12),
            child: Text('配置中还有其他 Tailscale endpoint，本页只管理第一个。'),
          ),
      ]),
      ToolSection(title: '运行状态', children: [
        if (runtimeEndpoints.isEmpty)
          const EditorRow(
            title: '暂无运行时状态',
            subtitle: '服务停止、未启用或正在等待内核状态。',
          ),
        for (final runtime in runtimeEndpoints) ...[
          EditorRow(
            title: (runtime['endpointTag'] ?? 'tailscale').toString(),
            subtitle: [
              (runtime['stateText'] ?? runtime['backendState'] ?? '').toString(),
              (runtime['networkName'] ?? '').toString(),
              (runtime['magicDNSSuffix'] ?? '').toString(),
            ].where((item) => item.isNotEmpty).join(' · '),
          ),
          if (runtime['selfPeer'] is Map)
            EditorRow(title: '本机', subtitle: _peerText(runtime['selfPeer'] as Map)),
          if ((runtime['authURL'] as String? ?? '').isNotEmpty)
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 12, 8, 8),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text('浏览器授权链接', style: TextStyle(fontSize: 16)),
                  const SizedBox(height: 4),
                  prism.SelectableText(runtime['authURL'] as String),
                  Row(mainAxisAlignment: MainAxisAlignment.end, children: [
                    prism.TextButton(
                      onPressed: () => _openAuth(runtime['authURL'] as String),
                      child: const Text('打开'),
                    ),
                    prism.IconButton(
                      tooltip: '复制链接',
                      icon: const Icon(material.Icons.copy_rounded),
                      onPressed: () => Clipboard.setData(ClipboardData(text: runtime['authURL'] as String)),
                    ),
                  ]),
                ],
              ),
            ),
        ],
        if (peers.isNotEmpty) const EditorRow(title: '网络设备'),
        for (final peer in peers)
          EditorRow(
            title: (peer['dnsName'] ?? peer['hostName'] ?? 'Peer').toString(),
            subtitle: _peerText(peer),
            value: peer['online'] == true ? '在线' : '离线',
          ),
      ]),
    ]);
  }

  @override
  Widget build(BuildContext context) => ToolPageScaffold(
        title: 'Tailscale 设置',
        onBack: widget.onBack,
        onRefresh: _load,
        loading: _loading,
        busy: _busy,
        error: _error,
        children: [_tailscaleBody()],
      );
}
