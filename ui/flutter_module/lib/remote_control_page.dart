import 'dart:async';
import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';
import 'package:sbr_flutter_ui/tool_shared.dart';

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
  bool _busy = false;
  final _name = TextEditingController();
  final _url = TextEditingController();
  final _secret = TextEditingController();
  int? _editingRemoteId;
  bool _clearRemoteSecret = false;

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
    }
  }

  @override
  void dispose() {
    widget.bridge.stopRemote();
    _name.dispose();
    _url.dispose();
    _secret.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    try {
      final value = await widget.bridge.getRemoteSnapshot();
      await widget.bridge.startRemote();
      if (mounted) setState(() { _data = value; _error = null; _loading = false; });
    } catch (error) {
      if (mounted) setState(() { _error = error.toString(); _loading = false; });
    }
  }

  void _show(String message) {
    if (mounted) showToolMessage(context, message);
  }

  Future<void> _saveRemote() async {
    if (_busy) return;
    setState(() { _busy = true; _error = null; });
    try {
      final values = <String, Object?>{
        if (_editingRemoteId != null) 'id': _editingRemoteId,
        'name': _name.text.trim(),
        'url': _url.text.trim(),
        if (_secret.text.isNotEmpty) 'secret': _secret.text,
        'clearSecret': _clearRemoteSecret,
      };
      final result = await widget.bridge.saveRemoteServer(values);
      if (!mounted) return;
      setState(() {
        _data = result;
        _editingRemoteId = null;
        _clearRemoteSecret = false;
        _name.clear();
        _url.clear();
        _secret.clear();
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
    try {
      final value = await widget.bridge.deleteRemoteServer(id);
      if (mounted) setState(() => _data = value);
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

  Future<void> _disconnectRemote() async {
    try {
      final value = await widget.bridge.disconnectRemoteServer();
      if (mounted) setState(() => _data = value);
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    }
  }

  Widget _remoteBody() {
    final servers = (_data?['servers'] as List? ?? const [])
        .whereType<Map>()
        .map((item) => item.map((key, value) => MapEntry(key.toString(), value)))
        .toList();
    final activeId = (_data?['activeId'] as num?)?.toInt() ?? 0;
    final connected = _data?['connected'] == true;
    final connectSupported = _data?['connectSupported'] == true;
    final notice = _data?['error']?.toString();
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      if (!connectSupported)
        Padding(
          padding: const EdgeInsets.fromLTRB(4, 0, 4, 12),
          child: Text(
            '远程连接尚未实装：内核暂无远程 command client，目前只能保存和编辑服务器记录，'
            '不能连接控制。实装后这里会出现连接入口。',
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
              color: prism.Theme.of(context).colorScheme.onSurfaceVariant,
            ),
          ),
        ),
      ToolSection(title: '服务器', children: [
        if (servers.isEmpty) const EditorEmptyRow(message: '暂无远程服务器'),
        for (final server in servers) ...[
          EditorRow(
            title: (server['displayName'] ?? server['name'] ?? '远程服务器').toString(),
            subtitle: (server['url'] ?? '').toString() + ' · ' +
                (server['hasSecret'] == true ? '已配置密钥' : '无密钥'),
            value: activeId == (server['id'] as num).toInt()
                ? (connected ? '已连接' : '连接中')
                : '未连接',
            chevron: true,
            onTap: () => _editRemote(server),
          ),
          // No connect entry until the kernel grows a remote command
          // client; disconnect stays so a legacy active session can
          // always be exited explicitly.
          if (activeId == (server['id'] as num).toInt())
            EditorRow(
              leading: const Icon(material.Icons.link_off_rounded),
              title: '断开远程控制',
              onTap: _busy ? null : _disconnectRemote,
            ),
          EditorRow(
            leading: Icon(
              material.Icons.delete_outline_rounded,
              color: prism.Theme.of(context).colorScheme.error,
            ),
            title: '删除服务器',
            titleColor: prism.Theme.of(context).colorScheme.error,
            onTap: _busy ? null : () => _deleteRemote((server['id'] as num).toInt()),
          ),
        ],
      ]),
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
          onChanged: _editingRemoteId == null ? null : (value) => setState(() => _clearRemoteSecret = value ?? false),
          title: '清除已保存的密钥',
        ),
        Padding(
          padding: const EdgeInsets.all(12),
          child: Row(children: [
            Expanded(child: EditorActionButton(
              label: _busy ? '保存中…' : '保存服务器',
              onPressed: _busy ? null : _saveRemote,
            )),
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
          '连接实装后，节点选择和测速将作用于远程服务器；现在保存的记录届时可直接使用。',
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
