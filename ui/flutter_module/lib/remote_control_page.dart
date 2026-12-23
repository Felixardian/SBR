import 'dart:async';
import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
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

  Widget _remoteBody() {
    final servers = (_data?['servers'] as List? ?? const [])
        .whereType<Map>()
        .map((item) => item.map((key, value) => MapEntry(key.toString(), value)))
        .toList();
    final activeId = (_data?['activeId'] as num?)?.toInt() ?? 0;
    final connected = _data?['connected'] == true;
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      ToolSection(title: '服务器', children: [
        if (servers.isEmpty) const material.ListTile(title: Text('暂无远程服务器')),
        for (final server in servers) ...[
          material.ListTile(
            title: Text((server['displayName'] ?? server['name'] ?? '远程服务器').toString()),
            subtitle: Text(
              (server['url'] ?? '').toString() + ' · ' +
              (server['hasSecret'] == true ? '已配置密钥' : '无密钥'),
            ),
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
      ToolSection(title: _editingRemoteId == null ? '添加服务器' : '编辑服务器', children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 8, 16, 4),
          child: material.TextField(controller: _name, decoration: const material.InputDecoration(labelText: '名称')),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 4),
          child: material.TextField(controller: _url, decoration: const material.InputDecoration(labelText: '地址（host:port 或 HTTP(S) URL）')),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 4),
          child: material.TextField(
            controller: _secret,
            obscureText: true,
            decoration: const material.InputDecoration(labelText: '密钥（编辑时留空表示不修改）'),
          ),
        ),
        material.CheckboxListTile(
          value: _clearRemoteSecret,
          onChanged: _editingRemoteId == null ? null : (value) => setState(() => _clearRemoteSecret = value ?? false),
          title: const Text('清除已保存的密钥'),
          controlAffinity: material.ListTileControlAffinity.leading,
        ),
        Padding(
          padding: const EdgeInsets.all(12),
          child: Row(children: [
            Expanded(child: material.FilledButton(
              onPressed: _busy ? null : _saveRemote,
              child: Text(_busy ? '保存中…' : '保存服务器'),
            )),
            if (_editingRemoteId != null)
              material.TextButton(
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
      const Text(
        '远程控制期间，节点选择和测速作用于远程服务器；本机配置编辑仍受宿主保护。',
        style: TextStyle(fontSize: 12),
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
