import 'dart:async';
import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';
import 'package:sbr_flutter_ui/tool_shared.dart';

/// Remote control: server records plus a live session against a
/// remote sing-box instance (kernel hub remote.* via the host
/// bridge). Remote state is shown only while really connected;
/// the page polls a fresh snapshot about every 2s while visible
/// and stops when it leaves the tree.
class RemoteControlPage extends StatefulWidget {
  const RemoteControlPage({
    super.key,
    required this.bridge,
    required this.onBack,
    this.initialSnapshot,
  });

  final SbrBridgeClient bridge;
  final VoidCallback onBack;
  final WireMap? initialSnapshot;

  @override
  State<RemoteControlPage> createState() => _RemoteControlPageState();
}

class _RemoteControlPageState extends State<RemoteControlPage> {
  WireMap? _data;
  String? _error;
  bool _loading = true;

  /// Tag of the in-flight user action ('connect:3', 'select:g:n',
  /// 'urltest:g', 'mode:rule', ...); null when idle. Polling does
  /// not count as busy.
  String? _busyAction;
  Timer? _pollTimer;
  bool _pollInFlight = false;

  final _name = TextEditingController();
  final _url = TextEditingController();
  final _secret = TextEditingController();
  int? _editingRemoteId;
  bool _clearRemoteSecret = false;

  bool get _busy => _busyAction != null;
  bool get _connected => _data?['connected'] == true;

  @override
  void initState() {
    super.initState();
    _data = widget.initialSnapshot;
    _load();
  }

  @override
  void didUpdateWidget(covariant RemoteControlPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(widget.initialSnapshot, oldWidget.initialSnapshot) &&
        widget.initialSnapshot != null) {
      _data = widget.initialSnapshot;
      _syncPolling();
    }
  }

  @override
  void dispose() {
    _pollTimer?.cancel();
    _pollTimer = null;
    widget.bridge.stopRemote();
    _name.dispose();
    _url.dispose();
    _secret.dispose();
    super.dispose();
  }

  /// Poll only while connected and on screen; leaving the page
  /// (dispose) or disconnecting stops the timer.
  void _syncPolling() {
    if (_connected && _pollTimer == null) {
      _pollTimer = Timer.periodic(
        const Duration(seconds: 2),
        (_) => _poll(),
      );
    } else if (!_connected && _pollTimer != null) {
      _pollTimer?.cancel();
      _pollTimer = null;
    }
  }

  Future<void> _poll() async {
    if (_pollInFlight || _busy || !mounted) return;
    _pollInFlight = true;
    try {
      final value = await widget.bridge.refreshRemoteSnapshot();
      if (mounted) {
        setState(() => _data = value);
        _syncPolling();
      }
    } catch (_) {
      // The host snapshot carries the classified reason (and drops
      // the session after repeated failures); a bridge-level throw
      // here must not spam errors over the last good state.
    } finally {
      _pollInFlight = false;
    }
  }

  void _apply(WireMap value) {
    if (!mounted) return;
    setState(() {
      _data = value;
      _error = null;
    });
    _syncPolling();
  }

  Future<void> _load() async {
    try {
      final value = await widget.bridge.getRemoteSnapshot();
      await widget.bridge.startRemote();
      if (mounted) {
        setState(() {
          _data = value;
          _error = null;
          _loading = false;
        });
        _syncPolling();
      }
    } catch (error) {
      if (mounted) {
        setState(() {
          _error = error.toString();
          _loading = false;
        });
      }
    }
  }

  void _show(String message) {
    if (mounted) showToolMessage(context, message);
  }

  /// Run one user action: busy tag, error surfaced verbatim (the
  /// host already classifies auth/TLS/unreachable/kernel support).
  Future<void> _run(
    String action,
    Future<WireMap> Function() body, {
    String? doneMessage,
  }) async {
    if (_busy) return;
    setState(() {
      _busyAction = action;
      _error = null;
    });
    try {
      final value = await body();
      _apply(value);
      if (doneMessage != null) _show(doneMessage);
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
      // Re-read the host state so a failed connect never leaves a
      // stale "connected" on screen.
      try {
        final value = await widget.bridge.getRemoteSnapshot();
        if (mounted) {
          setState(() => _data = value);
          _syncPolling();
        }
      } catch (_) {
        // Keep the action error; it is the useful one.
      }
    } finally {
      if (mounted) setState(() => _busyAction = null);
    }
  }

  Future<void> _saveRemote() async {
    await _run('save', () async {
      final values = <String, Object?>{
        if (_editingRemoteId != null) 'id': _editingRemoteId,
        'name': _name.text.trim(),
        'url': _url.text.trim(),
        if (_secret.text.isNotEmpty) 'secret': _secret.text,
        'clearSecret': _clearRemoteSecret,
      };
      final result = await widget.bridge.saveRemoteServer(values);
      if (mounted) {
        setState(() {
          _editingRemoteId = null;
          _clearRemoteSecret = false;
          _name.clear();
          _url.clear();
          _secret.clear();
        });
      }
      return result;
    }, doneMessage: '远程服务器已保存');
  }

  void _editRemote(WireMap server) {
    setState(() {
      _editingRemoteId = (server['id'] as num).toInt();
      _name.text = server['name']?.toString() ?? '';
      _url.text = server['url']?.toString() ?? '';
      _secret.clear();
      _clearRemoteSecret = false;
      _error = null;
    });
  }

  Future<void> _deleteRemote(int id) async {
    final confirmed = await showEditorConfirm(
      context,
      title: '删除远程服务器？',
      message: '删除后需要重新添加才能连接。',
      confirmLabel: '删除',
      destructive: true,
    );
    if (!confirmed) return;
    await _run('delete:$id', () async {
      final value = await widget.bridge.deleteRemoteServer(id);
      final undoToken = value['undoToken'] as String?;
      if (undoToken != null && mounted) {
        material.ScaffoldMessenger.of(context).showSnackBar(material.SnackBar(
          content: const Text('已删除远程服务器'),
          action: material.SnackBarAction(
            label: '撤销',
            onPressed: () => _restoreRemoteServer(undoToken),
          ),
        ));
      }
      return value;
    });
  }

  Future<void> _restoreRemoteServer(String undoToken) async {
    await _run('restore', () => widget.bridge.restoreRemoteServer(undoToken));
  }

  // --- Remote session sections -------------------------------------------

  List<WireMap> _wireList(Object? value) => (value as List? ?? const [])
      .whereType<Map>()
      .map((item) => item.map((key, v) => MapEntry(key.toString(), v)))
      .toList();

  WireMap? _wireMapOrNull(Object? value) => value is Map
      ? value.map((key, v) => MapEntry(key.toString(), v))
      : null;

  int _intOf(Object? value) => (value as num?)?.toInt() ?? 0;

  String _formatBytes(int bytes) {
    if (bytes < 1024) return '$bytes B';
    const units = ['KB', 'MB', 'GB', 'TB'];
    var size = bytes / 1024;
    var unit = 0;
    while (size >= 1024 && unit < units.length - 1) {
      size /= 1024;
      unit++;
    }
    return '${size.toStringAsFixed(size >= 100 ? 0 : 1)} ${units[unit]}';
  }

  String _formatRate(int bytesPerSecond) => '${_formatBytes(bytesPerSecond)}/s';

  /// Remote startedAt may be epoch seconds or milliseconds.
  String _formatUptime(int startedAt) {
    if (startedAt <= 0) return '未知';
    final startedMs = startedAt < 100000000000 ? startedAt * 1000 : startedAt;
    final elapsed = DateTime.now().millisecondsSinceEpoch - startedMs;
    if (elapsed < 0) return '未知';
    final seconds = elapsed ~/ 1000;
    final days = seconds ~/ 86400;
    final hours = (seconds % 86400) ~/ 3600;
    final minutes = (seconds % 3600) ~/ 60;
    final rest = seconds % 60;
    if (days > 0) return '$days 天 $hours 小时';
    if (hours > 0) return '$hours 小时 $minutes 分钟';
    if (minutes > 0) return '$minutes 分钟 $rest 秒';
    return '$rest 秒';
  }

  List<Widget> _remoteSessionSections(WireMap remote) {
    final clashMode = _wireMapOrNull(remote['clashMode']);
    final modes = (clashMode?['modes'] as List? ?? const [])
        .map((mode) => mode.toString())
        .where((mode) => mode.isNotEmpty)
        .toList();
    final currentMode = clashMode?['current']?.toString() ?? '';
    final status = _wireMapOrNull(remote['status']);
    final groups = _wireList(remote['groups']);
    final connections = _wireList(remote['connections']);
    final connectionsTotal = _intOf(remote['connectionsTotal']);
    final logs = _wireList(remote['logs']);
    final logsTotal = _intOf(remote['logsTotal']);
    final version = remote['version']?.toString() ?? '';
    final apiVersion = _intOf(remote['apiVersion']);

    return [
      ToolSection(title: '远程状态', children: [
        EditorRow(
          title: '远程版本',
          value: version.isEmpty ? '未知' : version,
        ),
        if (apiVersion > 0)
          EditorRow(title: 'API 版本', value: '$apiVersion'),
        EditorRow(
          title: '运行时长',
          value: _formatUptime(_intOf(remote['startedAt'])),
        ),
        if (status != null) ...[
          EditorRow(
            title: '上行 / 下行',
            value:
                '${_formatRate(_intOf(status['uplink']))} / ${_formatRate(_intOf(status['downlink']))}',
          ),
          EditorRow(
            title: '累计上行 / 下行',
            value:
                '${_formatBytes(_intOf(status['uplinkTotal']))} / ${_formatBytes(_intOf(status['downlinkTotal']))}',
          ),
          EditorRow(
            title: '连接（入 / 出）',
            value:
                '${_intOf(status['connectionsIn'])} / ${_intOf(status['connectionsOut'])}',
          ),
          if (_intOf(status['memory']) > 0)
            EditorRow(
              title: '远程内存',
              value: _formatBytes(_intOf(status['memory'])),
            ),
        ],
      ]),
      // Only modes the remote actually reports; none are invented.
      if (modes.isNotEmpty)
        ToolSection(title: '出站模式', children: [
          for (final mode in modes)
            EditorRow(
              title: mode,
              value: mode == currentMode ? '当前' : '',
              leading: mode == currentMode
                  ? const Icon(material.Icons.check_rounded, size: 20)
                  : const SizedBox(width: 20),
              onTap: _busy || mode == currentMode
                  ? null
                  : () => _run(
                        'mode:$mode',
                        () => widget.bridge.setRemoteMode(mode),
                      ),
            ),
        ]),
      for (final group in groups) _groupSection(group),
      ToolSection(
        title: connectionsTotal > connections.length
            ? '活动连接（显示 ${connections.length} / 共 $connectionsTotal）'
            : '活动连接（${connections.length}）',
        children: [
          if (connections.isEmpty)
            const EditorEmptyRow(message: '暂无活动连接'),
          if (connections.isNotEmpty)
            EditorRow(
              leading: const Icon(material.Icons.link_off_rounded),
              title: '关闭全部连接',
              onTap: _busy
                  ? null
                  : () => _run(
                        'closeAll',
                        () => widget.bridge.closeAllRemoteConnections(),
                      ),
            ),
          for (final connection in connections)
            EditorRow(
              title: _connectionTitle(connection),
              subtitle: _connectionSubtitle(connection),
              value:
                  '↑${_formatBytes(_intOf(connection['upload']))} ↓${_formatBytes(_intOf(connection['download']))}',
              trailing: Semantics(
                button: true,
                label: '关闭连接',
                child: GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: _busy
                      ? null
                      : () => _run(
                            'close:${connection['id']}',
                            () => widget.bridge.closeRemoteConnection(
                              connection['id']?.toString() ?? '',
                            ),
                          ),
                  child: const Padding(
                    padding: EdgeInsets.all(8),
                    child: Icon(material.Icons.close_rounded, size: 20),
                  ),
                ),
              ),
            ),
        ],
      ),
      ToolSection(
        title: logsTotal > logs.length
            ? '远程日志（最近 ${logs.length} / 共 $logsTotal）'
            : '远程日志',
        children: [
          if (logs.isEmpty) const EditorEmptyRow(message: '暂无日志'),
          if (logs.isNotEmpty)
            EditorRow(
              leading: const Icon(material.Icons.delete_sweep_outlined),
              title: '清空远程日志',
              onTap: _busy
                  ? null
                  : () => _run(
                        'clearLogs',
                        () => widget.bridge.clearRemoteLogs(),
                      ),
            ),
          for (final log in logs)
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
              child: Text(
                '[${log['level'] ?? ''}] ${log['message'] ?? ''}',
                style: TextStyle(
                  fontSize: 12,
                  color: prism.Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
            ),
        ],
      ),
    ];
  }

  String _connectionTitle(WireMap connection) {
    final host = connection['host']?.toString() ?? '';
    if (host.isNotEmpty) return host;
    final destination = connection['destination']?.toString() ?? '';
    return destination.isEmpty ? '未知目标' : destination;
  }

  String _connectionSubtitle(WireMap connection) {
    final chain = (connection['chain'] as List? ?? const [])
        .map((hop) => hop.toString())
        .where((hop) => hop.isNotEmpty)
        .join(' › ');
    final rule = connection['rule']?.toString() ?? '';
    final parts = [
      if (chain.isNotEmpty) chain,
      if (rule.isNotEmpty) '规则 $rule',
    ];
    return parts.join(' · ');
  }

  Widget _groupSection(WireMap group) {
    final tag = group['tag']?.toString() ?? '';
    final type = group['type']?.toString() ?? '';
    final selected = group['selected']?.toString() ?? '';
    final items = _wireList(group['items']);
    final itemsTotal = _intOf(group['itemsTotal']);
    final testing = _busyAction == 'urltest:$tag';
    return ToolSection(
      title: itemsTotal > items.length
          ? '$tag（显示 ${items.length} / 共 $itemsTotal）'
          : tag,
      children: [
        EditorRow(
          title: type.isEmpty ? '策略组' : type,
          subtitle: selected.isEmpty ? null : '当前：$selected',
          value: testing ? '测速中…' : '测速',
          leading: const Icon(material.Icons.speed_rounded, size: 20),
          onTap: _busy
              ? null
              : () => _run(
                    'urltest:$tag',
                    () => widget.bridge.urlTestRemoteGroup(tag),
                  ),
        ),
        if (items.isEmpty) const EditorEmptyRow(message: '该组暂无节点'),
        for (final item in items)
          EditorRow(
            title: item['tag']?.toString() ?? '',
            subtitle: item['type']?.toString(),
            value: _delayText(item),
            leading: item['tag']?.toString() == selected
                ? const Icon(material.Icons.check_rounded, size: 20)
                : const SizedBox(width: 20),
            onTap: _busy || item['tag']?.toString() == selected
                ? null
                : () => _run(
                      'select:$tag:${item['tag']}',
                      () => widget.bridge.selectRemoteOutbound(
                        tag,
                        item['tag']?.toString() ?? '',
                      ),
                    ),
          ),
      ],
    );
  }

  String _delayText(WireMap item) {
    final delay = _intOf(item['urlTestDelay']);
    return delay > 0 ? '$delay ms' : '未测';
  }

  Widget _remoteBody() {
    final servers = _wireList(_data?['servers']);
    final activeId = _intOf(_data?['activeId']);
    final connected = _connected;
    final connectSupported = _data?['connectSupported'] != false;
    final notice = _data?['error']?.toString();
    final remote = connected ? _wireMapOrNull(_data?['remote']) : null;
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      if (!connectSupported)
        Padding(
          padding: const EdgeInsets.fromLTRB(4, 0, 4, 12),
          child: Text(
            '当前内核不支持远程连接，只能保存和编辑服务器记录。',
            style: TextStyle(
              fontSize: 13,
              color: prism.Theme.of(context).colorScheme.error,
            ),
          ),
        ),
      if (notice != null && notice.isNotEmpty)
        Padding(
          padding: const EdgeInsets.fromLTRB(4, 0, 4, 12),
          child: Text(
            notice,
            style: TextStyle(
              fontSize: 13,
              color: prism.Theme.of(context).colorScheme.error,
            ),
          ),
        ),
      ToolSection(title: '服务器', children: [
        if (servers.isEmpty) const EditorEmptyRow(message: '暂无远程服务器'),
        for (final server in servers) ...[
          EditorRow(
            title: (server['displayName'] ?? server['name'] ?? '远程服务器').toString(),
            subtitle: (server['url'] ?? '').toString() +
                ' · ' +
                (server['hasSecret'] == true ? '已配置密钥' : '无密钥'),
            value: activeId == _intOf(server['id']) && connected
                ? '已连接'
                : '未连接',
            chevron: true,
            onTap: () => _editRemote(server),
          ),
          if (connectSupported && activeId == _intOf(server['id']) && connected)
            EditorRow(
              leading: const Icon(material.Icons.link_off_rounded),
              title: _busyAction == 'disconnect' ? '断开中…' : '断开远程控制',
              onTap: _busy
                  ? null
                  : () => _run(
                        'disconnect',
                        () => widget.bridge.disconnectRemoteServer(),
                      ),
            )
          else if (connectSupported)
            EditorRow(
              leading: const Icon(material.Icons.link_rounded),
              title: _busyAction == 'connect:${_intOf(server['id'])}'
                  ? '连接中…'
                  : '连接',
              subtitle: connected ? '连接后将断开当前远程会话' : null,
              onTap: _busy
                  ? null
                  : () => _run(
                        'connect:${_intOf(server['id'])}',
                        () => widget.bridge
                            .connectRemoteServer(_intOf(server['id'])),
                      ),
            ),
          if (!(activeId == _intOf(server['id']) && connected))
            EditorRow(
              leading: Icon(
                material.Icons.delete_outline_rounded,
                color: prism.Theme.of(context).colorScheme.error,
              ),
              title: '删除服务器',
              titleColor: prism.Theme.of(context).colorScheme.error,
              onTap: _busy ? null : () => _deleteRemote(_intOf(server['id'])),
            ),
        ],
      ]),
      if (connected && remote != null) ..._remoteSessionSections(remote),
      if (connected && remote == null)
        const Padding(
          padding: EdgeInsets.fromLTRB(4, 12, 4, 0),
          child: Text('已连接，正在等待远程状态…', style: TextStyle(fontSize: 13)),
        ),
      ToolSection(title: _editingRemoteId == null ? '添加服务器' : '编辑服务器', children: [
        EditorTextRow(label: '名称', controller: _name),
        EditorTextRow(label: '地址（host:port 或 HTTP(S) URL）', controller: _url),
        EditorTextRow(
          label: '密钥（编辑时留空表示不修改）',
          controller: _secret,
          obscureText: true,
        ),
        EditorCheckboxRow(
          value: _clearRemoteSecret,
          onChanged: _editingRemoteId == null
              ? null
              : (value) =>
                  setState(() => _clearRemoteSecret = value ?? false),
          title: '清除已保存的密钥',
        ),
        Padding(
          padding: const EdgeInsets.all(12),
          child: Row(children: [
            Expanded(
              child: EditorActionButton(
                label: _busyAction == 'save' ? '保存中…' : '保存服务器',
                onPressed: _busy ? null : _saveRemote,
              ),
            ),
            if (_editingRemoteId != null)
              prism.TextButton(
                onPressed: () => setState(() {
                  _editingRemoteId = null;
                  _name.clear();
                  _url.clear();
                  _secret.clear();
                  _clearRemoteSecret = false;
                }),
                child: const Text('取消编辑'),
              ),
          ]),
        ),
      ]),
      Padding(
        padding: const EdgeInsets.fromLTRB(4, 12, 4, 0),
        child: Text(
          '节点选择、测速、模式切换与关闭连接都作用于远程服务器，不影响本地配置。'
          '本地 VPN 开启时，连接远程服务器的流量按本地路由规则走：'
          '局域网地址需要直连（私有 IP 直连）规则，公网地址可能经代理出站。',
          style: TextStyle(
            fontSize: 12,
            color: prism.Theme.of(context).colorScheme.onSurfaceVariant,
          ),
        ),
      ),
    ]);
  }

  @override
  Widget build(BuildContext context) => ToolPageScaffold(
        title: '远程控制',
        onBack: widget.onBack,
        onRefresh: _load,
        loading: _loading,
        busy: _busy,
        error: _error,
        children: [_remoteBody()],
      );
}
