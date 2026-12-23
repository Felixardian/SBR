import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';

/// Flutter replacements for the remaining utility destinations. Native
/// operations stay behind the versioned SBR Host Bridge.
class LegacyToolPage extends StatefulWidget {
  const LegacyToolPage({
    super.key,
    required this.route,
    required this.bridge,
    required this.onBack,
    this.profileId = -1,
    this.profileName = '配置',
    this.onChanged,
    this.remoteSnapshot,
    this.stunSnapshot,
    this.tailscaleRuntime,
  });

  final String route;
  final SbrBridgeClient bridge;
  final VoidCallback onBack;
  final int profileId;
  final String profileName;
  final VoidCallback? onChanged;
  final WireMap? remoteSnapshot;
  final WireMap? stunSnapshot;
  final WireMap? tailscaleRuntime;

  @override
  State<LegacyToolPage> createState() => _LegacyToolPageState();
}

class _LegacyToolPageState extends State<LegacyToolPage> {
  WireMap? _data;
  WireMap? _runtime;
  SbrProfileDocument? _document;
  WireMap? _stun;
  WireMap? _warp;
  String? _error;
  String? _output;
  bool _loading = true;
  bool _busy = false;

  final _remoteName = TextEditingController();
  final _remoteUrl = TextEditingController();
  final _remoteSecret = TextEditingController();
  final _stunServer = TextEditingController();
  final _stunOutbound = TextEditingController();
  final _diagnosticTarget = TextEditingController();
  final _diagnosticDomain = TextEditingController();
  final _warpName = TextEditingController(text: 'WARP');
  final Map<String, TextEditingController> _tailFields = {
    'detour': TextEditingController(),
    'hostname': TextEditingController(),
    'control_url': TextEditingController(),
    'auth_key': TextEditingController(),
  };

  int? _editingRemoteId;
  bool _clearRemoteSecret = false;
  String _warpTransport = 'wireguard';

  @override
  void initState() {
    super.initState();
    _data = widget.remoteSnapshot;
    _stun = widget.stunSnapshot;
    _runtime = widget.tailscaleRuntime;
    unawaited(_load());
  }

  @override
  void didUpdateWidget(covariant LegacyToolPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(widget.remoteSnapshot, oldWidget.remoteSnapshot) &&
        widget.remoteSnapshot != null && widget.route == 'remote') {
      _data = widget.remoteSnapshot;
    }
    if (!identical(widget.stunSnapshot, oldWidget.stunSnapshot) &&
        widget.stunSnapshot != null && widget.route == 'diagnostics') {
      _stun = widget.stunSnapshot;
    }
    if (!identical(widget.tailscaleRuntime, oldWidget.tailscaleRuntime) &&
        widget.tailscaleRuntime != null && widget.route == 'tailscale') {
      _runtime = widget.tailscaleRuntime;
    }
  }

  @override
  void dispose() {
    if (widget.route == 'remote') unawaited(widget.bridge.stopRemote());
    if (widget.route == 'tailscale') unawaited(widget.bridge.stopTailscaleStatus());
    if (widget.route == 'diagnostics') unawaited(widget.bridge.cancelStunTest());
    _remoteName.dispose();
    _remoteUrl.dispose();
    _remoteSecret.dispose();
    _stunServer.dispose();
    _stunOutbound.dispose();
    _diagnosticTarget.dispose();
    _diagnosticDomain.dispose();
    _warpName.dispose();
    for (final controller in _tailFields.values) {
      controller.dispose();
    }
    super.dispose();
  }

  Future<void> _load() async {
    try {
      switch (widget.route) {
        case 'backup':
        case 'warp':
          if (widget.profileId <= 0) throw StateError('请先创建并选择一个配置。');
          _document = await widget.bridge.getProfileDocument(widget.profileId);
          if (widget.route == 'warp') _warp = await widget.bridge.getWarpSnapshot();
          break;
        case 'remote':
          _data = await widget.bridge.getRemoteSnapshot();
          await widget.bridge.startRemote();
          break;
        case 'diagnostics':
          _stun = await widget.bridge.getStunSnapshot();
          _stunServer.text = (_stun?['server'] as String?) ?? 'stun.l.google.com:19302';
          _stunOutbound.text = (_stun?['selectedOutbound'] as String?) ?? '';
          break;
        case 'tailscale':
          if (widget.profileId <= 0) throw StateError('请先创建并选择一个配置。');
          _data = await widget.bridge.getTailscaleConfig(widget.profileId);
          _syncTailscaleFields();
          _runtime = await widget.bridge.startTailscaleStatus();
          break;
        case 'about':
          _data = await widget.bridge.getAboutSnapshot();
          break;
        default:
          throw StateError('未知工具页面：${widget.route}');
      }
      if (mounted) setState(() { _loading = false; _error = null; });
    } catch (error) {
      if (mounted) setState(() { _loading = false; _error = error.toString(); });
    }
  }

  void _syncTailscaleFields() {
    final raw = _data?['endpointJson'];
    Map<String, Object?> endpoint = {};
    if (raw is String && raw.isNotEmpty) {
      final decoded = jsonDecode(raw);
      if (decoded is Map) endpoint = decoded.map((key, value) => MapEntry(key.toString(), value));
    }
    for (final key in ['detour', 'hostname', 'control_url']) {
      _tailFields[key]!.text = endpoint[key]?.toString() ?? '';
    }
    _tailFields['auth_key']!.clear();
  }

  void _show(String message) {
    if (!mounted) return;
    material.ScaffoldMessenger.of(context).showSnackBar(
      material.SnackBar(content: Text(message)),
    );
  }

  Future<void> _saveRemote() async {
    if (_busy) return;
    setState(() { _busy = true; _error = null; });
    try {
      final values = <String, Object?>{
        if (_editingRemoteId != null) 'id': _editingRemoteId,
        'name': _remoteName.text.trim(),
        'url': _remoteUrl.text.trim(),
        if (_remoteSecret.text.isNotEmpty) 'secret': _remoteSecret.text,
        'clearSecret': _clearRemoteSecret,
      };
      final result = await widget.bridge.saveRemoteServer(values);
      if (!mounted) return;
      setState(() {
        _data = result;
        _editingRemoteId = null;
        _clearRemoteSecret = false;
        _remoteName.clear();
        _remoteUrl.clear();
        _remoteSecret.clear();
      });
      _show('远程服务器已保存');
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  void _editRemote(WireMap server) {
    setState(() {
      _editingRemoteId = (server['id'] as num).toInt();
      _remoteName.text = server['name']?.toString() ?? '';
      _remoteUrl.text = server['url']?.toString() ?? '';
      _remoteSecret.clear();
      _clearRemoteSecret = false;
      _error = null;
    });
  }

  Future<void> _deleteRemote(int id) async {
    final confirmed = await material.showDialog<bool>(
      context: context,
      builder: (dialogContext) => material.AlertDialog(
        title: const Text('删除远程服务器？'),
        content: const Text('删除后需要重新添加才能连接。'),
        actions: [
          material.TextButton(onPressed: () => Navigator.pop(dialogContext, false), child: const Text('取消')),
          material.TextButton(onPressed: () => Navigator.pop(dialogContext, true), child: const Text('删除')),
        ],
      ),
    );
    if (confirmed != true) return;
    try {
      final value = await widget.bridge.deleteRemoteServer(id);
      if (mounted) setState(() => _data = value);
      final undoToken = value['undoToken'] as String?;
      if (undoToken != null && mounted) {
        material.ScaffoldMessenger.of(context).showSnackBar(material.SnackBar(
          content: const Text('已删除远程服务器'),
          action: material.SnackBarAction(
            label: '撤销',
            onPressed: () => unawaited(_restoreRemoteServer(undoToken)),
          ),
        ));
      }
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    }
  }

  Future<void> _restoreRemoteServer(String undoToken) async {
    try {
      final value = await widget.bridge.restoreRemoteServer(undoToken);
      if (mounted) setState(() => _data = value);
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    }
  }

  Future<void> _connectRemote(int id) async {
    setState(() { _busy = true; _error = null; });
    try {
      final value = await widget.bridge.connectRemoteServer(id);
      if (mounted) setState(() => _data = value);
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _disconnectRemote() async {
    try {
      final value = await widget.bridge.disconnectRemoteServer();
      if (mounted) setState(() => _data = value);
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    }
  }

  Future<void> _exportBackup() async {
    if (_busy) return;
    setState(() { _busy = true; _error = null; });
    try {
      final safeName = widget.profileName.replaceAll(RegExp(r'[/\\:*?"<>|]'), '_');
      final result = await widget.bridge.exportProfileFile(
        profileId: widget.profileId,
        fileName: '$safeName.json',
      );
      _show(result['exported'] == true ? '配置已导出' : '已取消导出');
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _importBackup() async {
    if (_busy) return;
    setState(() { _busy = true; _error = null; });
    try {
      final result = await widget.bridge.importProfileFile();
      if (result['imported'] == true) {
        widget.onChanged?.call();
        _show('已恢复为新配置');
      } else {
        _show('已取消恢复');
      }
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _runDiagnostic(String operation) async {
    setState(() { _busy = true; _error = null; _output = '$operation 运行中…'; });
    try {
      final output = await widget.bridge.executeDiagnostic(
        operation,
        target: _diagnosticTarget.text.trim(),
        domain: _diagnosticDomain.text.trim(),
      );
      if (mounted) setState(() => _output = output);
    } catch (error) {
      if (mounted) setState(() { _error = error.toString(); _output = null; });
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _toggleStun() async {
    setState(() { _busy = true; _error = null; });
    try {
      await widget.bridge.updateStun(
        server: _stunServer.text.trim(),
        outbound: _stunOutbound.text.trim(),
      );
      final value = (_stun?['isRunning'] == true)
          ? await widget.bridge.cancelStunTest()
          : await widget.bridge.startStunTest();
      if (mounted) setState(() => _stun = value);
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _updateTailscale({bool? enabled, String? field, Object? value}) async {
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
      _syncTailscaleFields();
      widget.onChanged?.call();
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
      try {
        final fresh = await widget.bridge.getTailscaleConfig(widget.profileId);
        if (mounted) setState(() => _data = fresh);
        _syncTailscaleFields();
      } catch (_) {}
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _openTailscaleAuthUrl(String url) async {
    try {
      await widget.bridge.openTailscaleAuthUrl(url);
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    }
  }

  Future<void> _registerWarp() async {
    final document = _document;
    if (document == null || _busy) return;
    final name = _warpName.text.trim();
    if (name.isEmpty) {
      _show('请输入节点名称');
      return;
    }
    setState(() { _busy = true; _error = null; _output = '正在向 Cloudflare 注册 WARP…'; });
    try {
      final result = await widget.bridge.registerWarp(
        profileId: widget.profileId,
        revision: document.revision,
        name: name,
        transport: _warpTransport,
      );
      final registration = result['registration'];
      if (mounted) {
        setState(() => _output = '已注册并加入当前配置：$registration');
        _warp = await widget.bridge.getWarpSnapshot();
      }
      widget.onChanged?.call();
    } catch (error) {
      if (mounted) setState(() { _error = error.toString(); _output = null; });
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final title = switch (widget.route) {
      'backup' => '备份与恢复',
      'remote' => '远程控制',
      'diagnostics' => '诊断',
      'tailscale' => 'Tailscale 设置',
      'warp' => 'WARP 注册',
      'about' => '关于',
      _ => '工具',
    };
    return material.Scaffold(
      appBar: material.AppBar(
        title: Text(title),
        leading: material.IconButton(
          tooltip: '返回更多功能',
          onPressed: widget.onBack,
          icon: const material.Icon(material.Icons.arrow_back),
        ),
        actions: [
          material.IconButton(
            tooltip: '刷新',
            onPressed: _loading || _busy ? null : () => unawaited(_load()),
            icon: const material.Icon(material.Icons.refresh),
          ),
        ],
      ),
      body: _loading
          ? const Center(child: material.CircularProgressIndicator())
          : material.ListView(
              padding: const EdgeInsets.fromLTRB(16, 12, 16, 28),
              children: [
                if (_error != null) _errorPanel(_error!),
                if (widget.route == 'backup') _backupBody(),
                if (widget.route == 'remote') _remoteBody(),
                if (widget.route == 'diagnostics') _diagnosticsBody(),
                if (widget.route == 'tailscale') _tailscaleBody(),
                if (widget.route == 'warp') _warpBody(),
                if (widget.route == 'about') _aboutBody(),
              ],
            ),
    );
  }

  Widget _errorPanel(String message) => material.Card(
        child: Padding(
          padding: const EdgeInsets.all(14),
          child: Text(message, style: TextStyle(color: material.Theme.of(context).colorScheme.error)),
        ),
      );

  Widget _section(String title, List<Widget> children) => Padding(
        padding: const EdgeInsets.only(bottom: 16),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Padding(padding: const EdgeInsets.only(left: 4, bottom: 8), child: Text(title,
            style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600))),
          material.Card(child: Column(children: children)),
        ]),
      );

  Widget _backupBody() {
    final document = _document;
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      _section('当前配置', [
        material.ListTile(
          title: Text(widget.profileName),
          subtitle: Text(document == null ? '读取中' : '${document.content.length} 个字符 · revision ${document.revision.substring(0, document.revision.length.clamp(0, 10).toInt())}'),
        ),
        const material.Divider(height: 1),
        material.ListTile(
          leading: const material.Icon(material.Icons.file_upload_outlined),
          title: const Text('导出当前配置 JSON'),
          subtitle: const Text('通过 Android 文件选择器选择保存位置'),
          onTap: _busy ? null : _exportBackup,
        ),
        const material.Divider(height: 1),
        material.ListTile(
          leading: const material.Icon(material.Icons.file_download_outlined),
          title: const Text('从文件恢复为新配置'),
          subtitle: const Text('不会覆盖现有配置'),
          onTap: _busy ? null : _importBackup,
        ),
      ]),
      const Text('导出的配置可能包含节点凭据，请妥善保管。恢复操作会新建配置。', style: TextStyle(fontSize: 12)),
    ]);
  }

  Widget _remoteBody() {
    final servers = (_data?['servers'] as List? ?? const []).whereType<Map>().map((item) =>
        item.map((key, value) => MapEntry(key.toString(), value))).toList();
    final activeId = (_data?['activeId'] as num?)?.toInt() ?? 0;
    final connected = _data?['connected'] == true;
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      _section('服务器', [
        if (servers.isEmpty) const material.ListTile(title: Text('暂无远程服务器')),
        for (final server in servers) ...[
          material.ListTile(
            title: Text((server['displayName'] ?? server['name'] ?? '远程服务器').toString()),
            subtitle: Text('${server['url']} · ${server['hasSecret'] == true ? '已配置密钥' : '无密钥'}'),
            trailing: activeId == (server['id'] as num).toInt()
                ? Text(connected ? '已连接' : '连接中')
                : const Text('未连接'),
            onTap: () => _editRemote(server),
          ),
          if (activeId == (server['id'] as num).toInt())
            material.ListTile(
              leading: const material.Icon(material.Icons.link_off),
              title: const Text('断开远程控制'),
              onTap: _busy ? null : _disconnectRemote,
            )
          else
            material.ListTile(
              leading: const material.Icon(material.Icons.link),
              title: const Text('连接此服务器'),
              onTap: _busy ? null : () => _connectRemote((server['id'] as num).toInt()),
            ),
          material.ListTile(
            leading: const material.Icon(material.Icons.delete_outline),
            title: const Text('删除服务器'),
            onTap: _busy ? null : () => _deleteRemote((server['id'] as num).toInt()),
          ),
          const material.Divider(height: 1),
        ],
      ]),
      _section(_editingRemoteId == null ? '添加服务器' : '编辑服务器', [
        Padding(padding: const EdgeInsets.fromLTRB(16, 8, 16, 4), child: material.TextField(
          controller: _remoteName, decoration: const material.InputDecoration(labelText: '名称'))),
        Padding(padding: const EdgeInsets.fromLTRB(16, 4, 16, 4), child: material.TextField(
          controller: _remoteUrl, decoration: const material.InputDecoration(labelText: '地址（host:port 或 HTTP(S) URL）'))),
        Padding(padding: const EdgeInsets.fromLTRB(16, 4, 16, 4), child: material.TextField(
          controller: _remoteSecret, obscureText: true,
          decoration: const material.InputDecoration(labelText: '密钥（编辑时留空表示不修改）'))),
        material.CheckboxListTile(
          value: _clearRemoteSecret,
          onChanged: _editingRemoteId == null ? null : (value) => setState(() => _clearRemoteSecret = value ?? false),
          title: const Text('清除已保存的密钥'),
          controlAffinity: material.ListTileControlAffinity.leading,
        ),
        Padding(padding: const EdgeInsets.all(12), child: Row(children: [
          Expanded(child: material.FilledButton(onPressed: _busy ? null : _saveRemote,
            child: Text(_busy ? '保存中…' : '保存服务器'))),
          if (_editingRemoteId != null) material.TextButton(onPressed: () => setState(() {
            _editingRemoteId = null; _remoteName.clear(); _remoteUrl.clear();
            _remoteSecret.clear(); _clearRemoteSecret = false;
          }), child: const Text('取消编辑')),
        ])),
      ]),
      const Text('远程控制期间，节点选择和测速作用于远程服务器；本机配置编辑仍受宿主保护。', style: TextStyle(fontSize: 12)),
    ]);
  }

  Widget _diagnosticsBody() {
    final stun = _stun ?? const <String, Object?>{};
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      _section('STUN / NAT', [
        Padding(padding: const EdgeInsets.fromLTRB(16, 8, 16, 4), child: material.TextField(
          controller: _stunServer, decoration: const material.InputDecoration(labelText: 'STUN 服务器'))),
        Padding(padding: const EdgeInsets.fromLTRB(16, 4, 16, 8), child: material.TextField(
          controller: _stunOutbound, decoration: const material.InputDecoration(labelText: '指定出站（留空为自动）'))),
        material.ListTile(title: const Text('外部地址'), trailing: Text((stun['externalAddr'] ?? '—').toString())),
        material.ListTile(title: const Text('延迟'), trailing: Text((stun['latencyMs'] ?? 0).toString() + ' ms')),
        material.ListTile(title: const Text('NAT 映射'), trailing: Text((stun['natMappingText'] ?? '—').toString())),
        material.ListTile(title: const Text('NAT 过滤'), trailing: Text((stun['natFilteringText'] ?? '—').toString())),
        Padding(padding: const EdgeInsets.all(12), child: material.FilledButton(
          onPressed: _busy ? null : _toggleStun,
          child: Text(stun['isRunning'] == true ? '停止 STUN 测试' : '开始 STUN 测试'))),
      ]),
      _section('路由匹配 / DNS 查询', [
        Padding(padding: const EdgeInsets.fromLTRB(16, 8, 16, 4), child: material.TextField(
          controller: _diagnosticTarget, decoration: const material.InputDecoration(labelText: '目标（域名或 IP）'))),
        Padding(padding: const EdgeInsets.fromLTRB(12, 4, 12, 4), child: Row(children: [
          Expanded(child: material.OutlinedButton(onPressed: _busy ? null : () => _runDiagnostic('routeMatch'), child: const Text('路由匹配'))),
          const SizedBox(width: 8),
          Expanded(child: material.OutlinedButton(onPressed: _busy ? null : () => _runDiagnostic('endpointProbe'), child: const Text('端点探测'))),
        ])),
        Padding(padding: const EdgeInsets.fromLTRB(16, 4, 16, 4), child: material.TextField(
          controller: _diagnosticDomain, decoration: const material.InputDecoration(labelText: 'DNS 查询域名'))),
        Padding(padding: const EdgeInsets.all(12), child: Row(children: [
          Expanded(child: material.OutlinedButton(onPressed: _busy ? null : () => _runDiagnostic('dnsQuery'), child: const Text('DNS 查询'))),
          const SizedBox(width: 8),
          Expanded(child: material.OutlinedButton(onPressed: _busy ? null : () => _runDiagnostic('dnsClear'), child: const Text('清 DNS 缓存'))),
        ])),
      ]),
      if (_output != null) _section('诊断输出', [Padding(padding: const EdgeInsets.all(14),
        child: material.SelectableText(_output!, style: const TextStyle(fontFamily: 'monospace')))]),
    ]);
  }

  Widget _tailscaleBody() {
    final data = _data ?? const <String, Object?>{};
    final endpoint = _decodedEndpoint();
    final runtimeEndpoints = (_runtime?['endpoints'] as List? ?? const []).whereType<Map>().toList();
    final peers = runtimeEndpoints.expand((item) => (item['peers'] as List? ?? const []).whereType<Map>()).toList();
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      _section('配置', [
        material.SwitchListTile(
          value: data['enabled'] == true,
          onChanged: _busy ? null : (value) => _updateTailscale(enabled: value),
          title: const Text('启用 Tailscale'),
          subtitle: const Text('修改当前配置的 Tailscale endpoint；重启服务后生效。'),
        ),
        material.ListTile(title: const Text('前置代理'), subtitle: Text((endpoint['detour'] ?? '直连').toString())),
        for (final entry in [
          ('hostname', '设备名称'),
          ('control_url', '控制服务器'),
        ]) _tailTextEditor(entry.$1, entry.$2),
        for (final entry in [
          ('ephemeral', '临时设备'),
          ('accept_routes', '接受子网路由'),
          ('exit_node_allow_lan_access', '出口节点允许访问局域网'),
          ('advertise_exit_node', '宣告为出口节点'),
        ]) material.SwitchListTile(
          value: endpoint[entry.$1] == true,
          onChanged: _busy || data['enabled'] != true ? null : (value) => _updateTailscale(field: entry.$1, value: value),
          title: Text(entry.$2),
        ),
        _tailTextEditor('detour', '前置代理（tag）'),
        _tailTextEditor('auth_key', data['hasAuthKey'] == true ? '认证密钥（已设置，输入新值可替换）' : '认证密钥（留空使用浏览器登录）', secret: true),
        if ((data['extraEndpointCount'] as num? ?? 0) > 0)
          const Padding(padding: EdgeInsets.all(12), child: Text('配置中还有其他 Tailscale endpoint，本页只管理第一个。')),
      ]),
      _section('运行状态', [
        if (runtimeEndpoints.isEmpty) const material.ListTile(title: Text('暂无运行时状态'), subtitle: Text('服务停止、未启用或正在等待内核状态。')),
        for (final runtime in runtimeEndpoints) ...[
          material.ListTile(
            title: Text((runtime['endpointTag'] ?? 'tailscale').toString()),
            subtitle: Text([
              (runtime['stateText'] ?? runtime['backendState'] ?? '').toString(),
              (runtime['networkName'] ?? '').toString(),
              (runtime['magicDNSSuffix'] ?? '').toString(),
            ].where((item) => item.isNotEmpty).join(' · ')),
          ),
          if (runtime['selfPeer'] is Map)
            material.ListTile(title: const Text('本机'), subtitle: Text(_peerText(runtime['selfPeer'] as Map))),
          if ((runtime['authURL'] as String? ?? '').isNotEmpty)
            material.ListTile(
              title: const Text('浏览器授权链接'),
              subtitle: material.SelectableText(runtime['authURL'] as String),
              trailing: Row(mainAxisSize: MainAxisSize.min, children: [
                material.TextButton(
                  onPressed: () => _openTailscaleAuthUrl(runtime['authURL'] as String),
                  child: const Text('打开'),
                ),
                material.IconButton(
                  tooltip: '复制链接', icon: const material.Icon(material.Icons.copy),
                  onPressed: () => Clipboard.setData(ClipboardData(text: runtime['authURL'] as String)),
                ),
              ]),
            ),
        ],
        if (peers.isNotEmpty) const material.ListTile(title: Text('网络设备')),
        for (final peer in peers)
          material.ListTile(
            title: Text((peer['dnsName'] ?? peer['hostName'] ?? 'Peer').toString()),
            subtitle: Text(_peerText(peer)),
            trailing: Text(peer['online'] == true ? '在线' : '离线'),
          ),
      ]),
    ]);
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
    return [peer['os'], addresses].where((item) => item != null && item.toString().isNotEmpty).join(' · ');
  }

  Widget _tailTextEditor(String key, String label, {bool secret = false}) => Padding(
        padding: const EdgeInsets.fromLTRB(16, 6, 16, 6),
        child: Row(children: [
          Expanded(child: material.TextField(
            controller: _tailFields[key],
            obscureText: secret,
            enabled: !_busy && (_data?['enabled'] == true),
            decoration: material.InputDecoration(labelText: label),
          )),
          const SizedBox(width: 8),
          material.IconButton(
            tooltip: '保存',
            onPressed: _busy || _data?['enabled'] != true
                ? null
                : () => _updateTailscale(field: key, value: _tailFields[key]!.text.trim()),
            icon: const material.Icon(material.Icons.save_outlined),
          ),
        ]),
      );

  Widget _warpBody() {
    final pending = _warp?['pending'];
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      _section('注册 WARP 节点', [
        Padding(padding: const EdgeInsets.fromLTRB(16, 10, 16, 4), child: material.TextField(
          controller: _warpName, decoration: const material.InputDecoration(labelText: '节点名称'))),
        Padding(padding: const EdgeInsets.all(12), child: material.SegmentedButton<String>(
          segments: const [
            material.ButtonSegment(value: 'wireguard', label: Text('WireGuard')),
            material.ButtonSegment(value: 'http2', label: Text('HTTP/2')),
            material.ButtonSegment(value: 'http3', label: Text('HTTP/3')),
          ],
          selected: {_warpTransport},
          onSelectionChanged: _busy ? null : (selection) => setState(() => _warpTransport = selection.first),
        )),
        Padding(padding: const EdgeInsets.all(12), child: material.FilledButton(
          onPressed: _busy ? null : _registerWarp,
          child: Text(_busy ? '注册中…' : '注册并添加到当前配置'))),
      ]),
      if (pending != null) _section('待完成操作', [Padding(padding: const EdgeInsets.all(12),
        child: Text(pending.toString()))]),
      if (_output != null) Padding(padding: const EdgeInsets.all(8), child: Text(_output!)),
      const Text('向 Cloudflare 注册 WARP 账号。注册结果由原生端写入当前配置；本页不会显示私钥或注册凭据。', style: TextStyle(fontSize: 12)),
    ]);
  }

  Widget _aboutBody() {
    final data = _data ?? const <String, Object?>{};
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      _section('Singbox R', [
        material.ListTile(title: const Text('应用版本'), trailing: Text((data['appVersion'] ?? '—').toString())),
        const material.Divider(height: 1),
        material.ListTile(title: const Text('内核'), subtitle: Text((data['coreVersion'] ?? '—').toString())),
        const material.Divider(height: 1),
        material.ListTile(title: const Text('界面'), trailing: Text((data['ui'] ?? 'Flutter + Prism UI').toString())),
        const material.Divider(height: 1),
        material.ListTile(
          title: const Text('项目仓库'),
          subtitle: Text((data['repository'] ?? 'https://github.com/Felixardian/SBR').toString()),
          onTap: () => Clipboard.setData(ClipboardData(text: (data['repository'] ?? '').toString())),
        ),
      ]),
      const Text('sing-box 分支客户端，包含 providers、规则集、可视化配置及相关扩展功能。', style: TextStyle(fontSize: 12)),
    ]);
  }
}
