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

/// Page error text: a readable hint for the error classes
/// the user can act on (identity storage, login), with the
/// kernel/host original preserved verbatim after it --
/// never replaced by the hint alone, so logs and reports
/// still carry the exact cause.
String tailscaleErrorText(Object error) {
  final original = switch (error) {
    PlatformException(:final message, :final code) =>
      (message == null || message.isEmpty) ? code : message,
    _ => error.toString(),
  };
  final text = original.toLowerCase();
  bool has(List<String> needles) => needles.any(text.contains);
  final hint = switch (text) {
    _ when has(['needs machine auth', 'needsmachineauth', 'machine auth']) =>
      '设备等待管理员批准后才能加入 tailnet，请联系管理员批准本机。',
    _ when has(['state_directory', 'tailscale-rust', '私有目录', '状态目录']) =>
      'Tailscale 身份状态目录不可用，登录状态无法保存。请重启服务重试；'
          '若反复出现，请导出日志（日志里有具体路径与 errno）。',
    _ when has([
        'keystore', 'seal', 'sealed', 'storage', 'permission denied',
        'read-only', 'no space', 'errno', 'mkdir', 'chmod', '密封',
      ]) =>
      'Tailscale 身份存储失败（系统密钥库或私有存储不可用），'
          '登录状态无法保存或读取。请重启服务重试；若反复出现，请导出日志。',
    _ when has(['authorization url', 'http or https']) =>
      '授权链接无效，无法打开浏览器登录。请重启服务后重新获取授权链接。',
    _ when has([
        'auth_key', 'authkey', 'unauthorized', '401', 'needslogin',
        'needs login', 'login', 'authentication', 'auth_url', '登录', '授权',
      ]) =>
      'Tailscale 需要登录：请在本页打开授权链接完成浏览器登录，'
          '或填写有效的认证密钥后重启服务。',
    _ => null,
  };
  return hint == null ? original : '$hint\n原文：$original';
}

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
      if (mounted) setState(() { _error = tailscaleErrorText(error); _loading = false; });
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
      if (mounted) setState(() => _error = tailscaleErrorText(error));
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
      if (mounted) setState(() => _error = tailscaleErrorText(error));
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
            padding: const EdgeInsets.only(right: 8, bottom: 8),
            child: prism.IconButton(
              tooltip: '保存',
              onPressed: _busy || _data?['enabled'] != true
                  ? null
                  : () => _update(field: key, value: _fields[key]!.text.trim()),
              icon: const Icon(material.Icons.save_rounded),
            ),
          ),
        ],
      );

  String _peerName(Map peer) {
    final dns = (peer['dnsName'] ?? '').toString();
    final host = (peer['hostName'] ?? '').toString();
    if (dns.isNotEmpty) return dns.split('.').first;
    return host.isEmpty ? 'Peer' : host;
  }

  String _exitValue(Map peer) {
    final stable = (peer['stableID'] ?? '').toString();
    if (stable.isNotEmpty) return stable;
    final ips = peer['tailscaleIPs'] as List? ?? const [];
    return ips.isEmpty ? '' : ips.first.toString();
  }

  // Layout follows the FlClash Tailscale settings structure
  // (enable+status, proxy, this device, routing, sign-in,
  // then runtime status with exit-node picker and grouped
  // devices), rendered with SBR full-screen prism cards.
  Widget _tailscaleBody() {
    final data = _data ?? const <String, Object?>{};
    final endpoint = _decodedEndpoint();
    final enabled = data['enabled'] == true;
    final runtimeEndpoints = (_runtime?['endpoints'] as List? ?? const []).whereType<Map>().toList();
    final runtime = runtimeEndpoints.isEmpty ? null : runtimeEndpoints.first;
    final peers = runtimeEndpoints.expand((item) => (item['peers'] as List? ?? const []).whereType<Map>()).toList()
      ..sort((a, b) => _peerName(a).toLowerCase().compareTo(_peerName(b).toLowerCase()));
    final online = peers.where((peer) => peer['online'] == true).toList();
    final offline = peers.where((peer) => peer['online'] != true).toList();
    final exitCandidates = peers.where((peer) => peer['exitNodeOption'] == true).toList();
    final savedExit = (endpoint['exit_node'] ?? '').toString();
    final authURL = (runtime?['authURL'] as String? ?? '');
    final stateText = (runtime?['stateText'] ?? runtime?['backendState'] ?? '').toString();

    Widget peerRow(Map peer) {
      final badge = peer['exitNode'] == true
          ? '当前出口'
          : peer['exitNodeOption'] == true
              ? '可作出口'
              : peer['online'] == true
                  ? '在线'
                  : '离线';
      final ips = (peer['tailscaleIPs'] as List? ?? const []);
      return EditorRow(
        title: _peerName(peer),
        subtitle: [
          if (ips.isNotEmpty) ips.first.toString(),
          (peer['os'] ?? '').toString(),
        ].where((item) => item.isNotEmpty).join(' · '),
        value: badge,
      );
    }

    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      ToolSection(title: 'Tailscale', children: [
        EditorSwitchRow(
          value: enabled,
          onChanged: _busy ? null : (value) => _update(enabled: value),
          title: '启用 Tailscale',
          subtitle: '写入当前配置并注入 tailnet 路由规则；停用时只撤注入的规则。重启服务后生效。',
        ),
        EditorRow(
          title: '状态',
          subtitle: [
            (runtime?['networkName'] ?? '').toString(),
            (runtime?['magicDNSSuffix'] ?? '').toString(),
          ].where((item) => item.isNotEmpty).join(' · '),
          value: !enabled
              ? '未启用'
              : stateText.isEmpty
                  ? '暂无状态'
                  : stateText,
        ),
        if ((data['extraEndpointCount'] as num? ?? 0) > 0)
          const Padding(
            padding: EdgeInsets.all(12),
            child: Text('配置中还有其他 Tailscale endpoint，本页只管理第一个。'),
          ),
      ]),
      if (authURL.isNotEmpty)
        ToolSection(title: '需要登录', children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 12, 8, 8),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text('在浏览器完成授权后会自动连接', style: TextStyle(fontSize: 16)),
                const SizedBox(height: 4),
                prism.SelectableText(authURL),
                Row(mainAxisAlignment: MainAxisAlignment.end, children: [
                  prism.TextButton(
                    onPressed: () => _openAuth(authURL),
                    child: const Text('打开授权链接'),
                  ),
                  prism.IconButton(
                    tooltip: '复制链接',
                    icon: const Icon(material.Icons.copy_rounded),
                    onPressed: () => Clipboard.setData(ClipboardData(text: authURL)),
                  ),
                ]),
              ],
            ),
          ),
        ]),
      ToolSection(title: '前置代理', children: [
        EditorRow(title: '当前', subtitle: (endpoint['detour'] ?? '直连').toString()),
        _textEditor('detour', '前置代理（tag，留空直连）'),
      ]),
      ToolSection(title: '本机', children: [
        _textEditor('hostname', '设备名称'),
        EditorSwitchRow(
          value: endpoint['ephemeral'] == true,
          onChanged: _busy || !enabled
              ? null
              : (value) => _update(field: 'ephemeral', value: value),
          title: '临时设备',
        ),
        if (runtime?['selfPeer'] is Map)
          EditorRow(
            title: _peerName(runtime!['selfPeer'] as Map),
            subtitle: _peerText(runtime['selfPeer'] as Map),
            value: '本机',
          ),
      ]),
      ToolSection(title: '路由', children: [
        for (final entry in [
          ('accept_routes', '接受子网路由'),
          ('exit_node_allow_lan_access', '出口节点允许访问局域网'),
          ('advertise_exit_node', '宣告为出口节点'),
        ])
          EditorSwitchRow(
            value: endpoint[entry.$1] == true,
            onChanged: _busy || !enabled
                ? null
                : (value) => _update(field: entry.$1, value: value),
            title: entry.$2,
          ),
      ]),
      ToolSection(title: '出口节点', children: [
        EditorRow(
          title: '不使用出口节点',
          value: savedExit.isEmpty ? '当前' : null,
          onTap: _busy || !enabled || savedExit.isEmpty
              ? null
              : () => _update(field: 'exit_node', value: ''),
        ),
        if (exitCandidates.isEmpty)
          EditorRow(
            title: savedExit.isEmpty ? '暂无可作出口的设备' : '已保存：$savedExit',
            subtitle: '设备上线并宣告为出口后可在这里选择；选择后重启服务生效。',
          ),
        for (final peer in exitCandidates)
          EditorRow(
            title: _peerName(peer),
            subtitle: _peerText(peer),
            value: peer['exitNode'] == true || savedExit == _exitValue(peer)
                ? '当前'
                : peer['online'] == true
                    ? '在线'
                    : '离线',
            onTap: _busy || !enabled
                ? null
                : () => _update(field: 'exit_node', value: _exitValue(peer)),
          ),
      ]),
      ToolSection(title: '登录', children: [
        _textEditor('control_url', '控制服务器（留空用官方）'),
        _textEditor(
          'auth_key',
          data['hasAuthKey'] == true ? '认证密钥（已设置，输入新值可替换）' : '认证密钥（留空使用浏览器登录）',
          secret: true,
        ),
      ]),
      if (online.isNotEmpty)
        ToolSection(
          title: '在线设备（${online.length}）',
          children: [for (final peer in online) peerRow(peer)],
        ),
      if (offline.isNotEmpty)
        ToolSection(
          title: '离线设备（${offline.length}）',
          children: [for (final peer in offline) peerRow(peer)],
        ),
      if (enabled && peers.isEmpty && authURL.isEmpty)
        const ToolSection(title: '网络设备', children: [
          EditorRow(
            title: '暂无设备',
            subtitle: '服务停止、未登录或正在等待内核状态。',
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
