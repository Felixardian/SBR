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

/// Tailscale settings, structured after the FlClash client page
/// (enable + status, front proxy, this device, routing, inbound
/// ports, sign-in, sign-out) and rendered with RsBox full-screen
/// prism cards in the blue-mint theme. Values sit right-aligned on
/// tappable rows; text fields edit through a dialog, never inline.
/// Fields the kernel has not implemented are shown disabled with an
/// explicit note instead of a fake entry.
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
  bool _showStatus = false;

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
    super.dispose();
  }

  Future<void> _load() async {
    try {
      if (widget.profileId <= 0) throw StateError('请先创建并选择一个配置。');
      final config = await widget.bridge.getTailscaleConfig(widget.profileId);
      _data = config;
      final runtime = await widget.bridge.startTailscaleStatus();
      if (mounted) {
        setState(() {
          _runtime = runtime;
          _error = null;
          _loading = false;
        });
      }
    } catch (error) {
      if (mounted) {
        setState(() {
          _error = tailscaleErrorText(error);
          _loading = false;
        });
      }
    }
  }

  Map<String, Object?> _endpoint() {
    final raw = _data?['endpointJson'];
    if (raw is! String || raw.isEmpty) return {};
    try {
      final value = jsonDecode(raw);
      if (value is Map) {
        return value.map((key, value) => MapEntry(key.toString(), value));
      }
    } catch (_) {}
    return {};
  }

  List<Map> _runtimeEndpoints() =>
      (_runtime?['endpoints'] as List? ?? const []).whereType<Map>().toList();

  Map? _runtimeEndpoint() {
    final endpoints = _runtimeEndpoints();
    return endpoints.isEmpty ? null : endpoints.first;
  }

  List<Map> _peers() {
    final peers = _runtimeEndpoints()
        .expand((item) => (item['peers'] as List? ?? const []).whereType<Map>())
        .toList()
      ..sort((a, b) =>
          _peerName(a).toLowerCase().compareTo(_peerName(b).toLowerCase()));
    return peers;
  }

  bool get _enabled => _data?['enabled'] == true;

  bool get _running {
    final runtime = _runtimeEndpoint();
    if (runtime == null) return false;
    return runtime['backendState'] == 'Running' || runtime['selfPeer'] is Map;
  }

  String _peerName(Map peer) {
    final dns = (peer['dnsName'] ?? '').toString();
    final host = (peer['hostName'] ?? '').toString();
    if (dns.isNotEmpty) return dns.split('.').first;
    return host.isEmpty ? 'Peer' : host;
  }

  String _peerText(Map peer) {
    final addresses = (peer['tailscaleIPs'] as List? ?? const []).join(', ');
    return [peer['os'], addresses]
        .where((item) => item != null && item.toString().isNotEmpty)
        .join(' · ');
  }

  String _exitValue(Map peer) {
    final stable = (peer['stableID'] ?? '').toString();
    if (stable.isNotEmpty) return stable;
    final ips = peer['tailscaleIPs'] as List? ?? const [];
    return ips.isEmpty ? '' : ips.first.toString();
  }

  Future<void> _update({bool? enabled, String? field, Object? value}) async {
    final current = _data;
    if (current == null || _busy) return;
    setState(() {
      _busy = true;
      _error = null;
    });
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
      widget.onChanged?.call();
    } catch (error) {
      if (mounted) setState(() => _error = tailscaleErrorText(error));
      try {
        final fresh = await widget.bridge.getTailscaleConfig(widget.profileId);
        if (mounted) setState(() => _data = fresh);
      } catch (_) {}
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  /// FlClash confirms changes that reconnect or stop the node.
  Future<bool> _confirmChange({required bool disabling}) async {
    if (!_running && !disabling) return true;
    if (!mounted) return false;
    return showEditorConfirm(
      context,
      title: disabling ? '关闭 Tailscale？' : '更改 Tailscale 设置？',
      message: disabling
          ? '如有正在使用的 Tailscale 连接，它会断开。本机将不再自动连接。'
          : 'Tailscale 会断开并重新连接，重启服务后生效。',
      confirmLabel: disabling ? '关闭' : '更改并重连',
      destructive: disabling,
    );
  }

  Future<void> _toggleEnabled(bool value) async {
    if (!value && !await _confirmChange(disabling: true)) return;
    await _update(enabled: value);
  }

  Future<void> _toggleField(String field, bool value) async {
    if (!await _confirmChange(disabling: false)) return;
    await _update(field: field, value: value);
  }

  Future<void> _editText({
    required String field,
    required String title,
    required String initial,
    String? hint,
    bool secret = false,
    TextInputType? keyboardType,
    String? Function(String text)? validate,
  }) async {
    final controller = TextEditingController(text: initial);
    String? error;
    final accepted = await showEditorFormDialog(
      context,
      title: title,
      builder: (context) => StatefulBuilder(
        builder: (context, setLocal) => Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            EditorTextRow(
              label: title,
              controller: controller,
              hint: hint,
              obscureText: secret,
              keyboardType: keyboardType,
              onChanged: (_) {
                if (error != null) setLocal(() => error = null);
              },
            ),
            if (error != null)
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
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
      ),
    );
    final text = controller.text.trim();
    controller.dispose();
    if (!accepted || !mounted || text == initial) return;
    final problem = validate?.call(text);
    if (problem != null) {
      setState(() => _error = problem);
      return;
    }
    if (!await _confirmChange(disabling: false)) return;
    await _update(field: field, value: text);
  }

  Future<void> _chooseDetour(String current) async {
    final targets = (_data?['detourTargets'] as List? ?? const [])
        .whereType<Map>()
        .map((item) => (
              tag: (item['tag'] ?? '').toString(),
              type: (item['type'] ?? '').toString(),
            ))
        .where((item) => item.tag.isNotEmpty)
        .toList();
    final picked = await showEditorSelectDialog(
      context,
      title: '前置代理',
      value: current.isEmpty ? '直连' : current,
      options: [
        '直连',
        for (final target in targets) target.tag,
      ],
    );
    if (picked == null || !mounted) return;
    final next = picked == '直连' ? '' : picked;
    if (next == current) return;
    if (!await _confirmChange(disabling: false)) return;
    await _update(field: 'detour', value: next);
  }

  Future<void> _openAuth(String url) async {
    try {
      await widget.bridge.openTailscaleAuthUrl(url);
    } catch (error) {
      if (mounted) setState(() => _error = tailscaleErrorText(error));
    }
  }

  Widget _footer(String text) => Padding(
        padding: const EdgeInsets.fromLTRB(4, 6, 4, 0),
        child: Builder(
          builder: (context) => Text(
            text,
            style: TextStyle(
              color: prism.Theme.of(context).colorScheme.onSurfaceVariant,
              fontSize: 13,
            ),
          ),
        ),
      );

  Widget _settingsBody() {
    final data = _data ?? const <String, Object?>{};
    final endpoint = _endpoint();
    final runtime = _runtimeEndpoint();
    final stateText =
        (runtime?['stateText'] ?? runtime?['backendState'] ?? '').toString();
    final authURL = (runtime?['authURL'] as String? ?? '');
    final profileName = (data['profileName'] ?? '').toString();
    final detour = (endpoint['detour'] ?? '').toString();
    final hostname = (endpoint['hostname'] ?? '').toString();
    final selfPeer = runtime?['selfPeer'];
    final defaultHostname =
        selfPeer is Map ? (selfPeer['hostName'] ?? '').toString() : '';
    final controlUrl = (endpoint['control_url'] ?? '').toString();
    final hasAuthKey = data['hasAuthKey'] == true;
    final lanAccess = endpoint['exit_node_allow_lan_access'] == true;
    final advertiseExit = endpoint['advertise_exit_node'] == true;
    final colors = prism.Theme.of(context).colorScheme;

    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      ToolSection(title: 'Tailscale', children: [
        EditorSwitchRow(
          value: _enabled,
          onChanged: _busy ? null : _toggleEnabled,
          title: '启用 Tailscale',
          subtitle: '写入当前配置并注入 tailnet 路由规则；停用时只撤注入的规则。重启服务后生效。',
        ),
        EditorRow(
          title: '状态',
          subtitle: [
            (runtime?['networkName'] ?? '').toString(),
            (runtime?['magicDNSSuffix'] ?? '').toString(),
          ].where((item) => item.isNotEmpty).join(' · '),
          value: !_enabled
              ? '未启用'
              : stateText.isEmpty
                  ? '暂无状态'
                  : stateText,
          chevron: true,
          onTap: () => setState(() => _showStatus = true),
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
                const Text('在浏览器完成授权后会自动连接',
                    style: TextStyle(fontSize: 16)),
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
                    onPressed: () =>
                        Clipboard.setData(ClipboardData(text: authURL)),
                  ),
                ]),
              ],
            ),
          ),
        ]),
      ToolSection(title: '前置代理', children: [
        EditorRow(
          title: '前置代理',
          value: detour.isEmpty ? '直连' : detour,
          chevron: true,
          onTap: _busy ? null : () => _chooseDetour(detour),
        ),
      ]),
      _footer(profileName.isEmpty
          ? '仅对当前配置生效'
          : '仅对当前配置「$profileName」生效'),
      ToolSection(title: '本机', children: [
        EditorRow(
          title: '设备名称',
          value: hostname.isNotEmpty
              ? hostname
              : defaultHostname.isNotEmpty
                  ? defaultHostname
                  : '未设置',
          chevron: true,
          onTap: _busy
              ? null
              : () => _editText(
                    field: 'hostname',
                    title: '设备名称',
                    initial: hostname,
                    hint: defaultHostname.isEmpty
                        ? '留空使用系统设备名'
                        : '留空使用 $defaultHostname',
                    validate: (text) =>
                        text.isEmpty ||
                                RegExp(r'^[A-Za-z0-9][A-Za-z0-9-]*$')
                                    .hasMatch(text)
                            ? null
                            : '设备名称只能用字母、数字和连字符',
                  ),
        ),
        EditorSwitchRow(
          value: endpoint['ephemeral'] == true,
          onChanged:
              _busy ? null : (value) => _toggleField('ephemeral', value),
          title: '临时设备',
        ),
      ]),
      ToolSection(title: '路由', children: [
        EditorSwitchRow(
          value: endpoint['accept_routes'] == true,
          onChanged:
              _busy ? null : (value) => _toggleField('accept_routes', value),
          title: '接受子网路由',
        ),
        EditorSwitchRow(
          value: lanAccess,
          // Kernel host does not pass LAN prefixes yet; turning it on
          // is rejected at start, so only allow turning it off.
          onChanged: _busy || !lanAccess
              ? null
              : (value) =>
                  _toggleField('exit_node_allow_lan_access', value),
          title: '出口节点允许访问局域网',
          subtitle: lanAccess ? null : '内核宿主未传局域网前缀，暂不可开启',
        ),
        EditorSwitchRow(
          value: advertiseExit,
          // Rust backend rejects advertise_exit_node until the
          // advertise batch lands; only allow turning it off.
          onChanged: _busy || !advertiseExit
              ? null
              : (value) => _toggleField('advertise_exit_node', value),
          title: '宣告为出口节点',
          subtitle: advertiseExit ? null : '内核未实装，暂不可开启',
        ),
      ]),
      const ToolSection(title: '入站端口', children: [
        EditorRow(title: 'TCP', value: '无'),
        EditorRow(title: 'UDP', value: '无'),
      ]),
      _footer('内核入站转发未实装，暂不能设置。实装后 tailnet 设备可经本机 '
          'Tailscale 地址访问这些本机端口。'),
      ToolSection(title: '登录', children: [
        EditorRow(
          title: '控制服务器',
          value: controlUrl.isEmpty ? 'Tailscale 官方' : controlUrl,
          chevron: true,
          onTap: _busy
              ? null
              : () => _editText(
                    field: 'control_url',
                    title: '控制服务器',
                    initial: controlUrl,
                    hint: '留空使用 Tailscale 官方',
                    keyboardType: TextInputType.url,
                    validate: (text) => text.isEmpty ||
                            text.startsWith('https://') ||
                            text.startsWith('http://')
                        ? null
                        : '控制服务器地址必须以 http:// 或 https:// 开头',
                  ),
        ),
        EditorRow(
          title: '认证密钥',
          subtitle: hasAuthKey ? null : '内核交互登录未实装，请填认证密钥',
          value: hasAuthKey ? '••••••••' : '未设置',
          chevron: true,
          onTap: _busy
              ? null
              : () => _editText(
                    field: 'auth_key',
                    title: '认证密钥',
                    initial: '',
                    hint: hasAuthKey ? '输入新值可替换，留空清除' : '留空清除',
                    secret: true,
                  ),
        ),
      ]),
      if (_running)
        ToolSection(title: '账号', children: [
          EditorRow(
            title: '退出登录',
            subtitle: '内核未提供退出登录接口，暂不可用',
            titleColor: colors.onSurfaceVariant,
          ),
        ]),
    ]);
  }

  Widget _statusBody() {
    final endpoint = _endpoint();
    final runtime = _runtimeEndpoint();
    final peers = _peers();
    final online = peers.where((peer) => peer['online'] == true).toList();
    final offline = peers.where((peer) => peer['online'] != true).toList();
    final exitCandidates =
        peers.where((peer) => peer['exitNodeOption'] == true).toList();
    final savedExit = (endpoint['exit_node'] ?? '').toString();

    Widget peerRow(Map peer) {
      final badge = peer['exitNode'] == true
          ? '当前出口'
          : peer['exitNodeOption'] == true
              ? '可作出口'
              : peer['online'] == true
                  ? '在线'
                  : '离线';
      return EditorRow(
        title: _peerName(peer),
        subtitle: _peerText(peer),
        value: badge,
      );
    }

    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      ToolSection(title: '出口节点', children: [
        EditorRow(
          title: '不使用',
          value: savedExit.isEmpty ? '当前' : null,
          onTap: _busy || savedExit.isEmpty
              ? null
              : () async {
                  if (!await _confirmChange(disabling: false)) return;
                  await _update(field: 'exit_node', value: '');
                },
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
            onTap: _busy
                ? null
                : () async {
                    if (!await _confirmChange(disabling: false)) return;
                    await _update(
                        field: 'exit_node', value: _exitValue(peer));
                  },
          ),
      ]),
      if (runtime?['selfPeer'] is Map)
        ToolSection(title: '本机', children: [
          EditorRow(
            title: _peerName(runtime!['selfPeer'] as Map),
            subtitle: _peerText(runtime['selfPeer'] as Map),
            value: '本机',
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
      if (peers.isEmpty)
        const ToolSection(title: '网络设备', children: [
          EditorRow(
            title: '暂无其他设备',
            subtitle: '服务停止、未登录或正在等待内核状态。',
          ),
        ]),
    ]);
  }

  @override
  Widget build(BuildContext context) => ToolPageScaffold(
        title: _showStatus ? 'Tailscale 状态' : 'Tailscale 设置',
        onBack: _showStatus
            ? () => setState(() => _showStatus = false)
            : widget.onBack,
        onRefresh: _load,
        loading: _loading,
        busy: _busy,
        error: _error,
        children: [_showStatus ? _statusBody() : _settingsBody()],
      );
}
