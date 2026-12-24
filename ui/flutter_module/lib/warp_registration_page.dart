import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/tool_shared.dart';

class WarpRegistrationPage extends StatefulWidget {
  const WarpRegistrationPage({
    super.key,
    required this.bridge,
    required this.profileId,
    required this.onBack,
    this.onChanged,
  });

  final SbrBridgeClient bridge;
  final int profileId;
  final VoidCallback onBack;
  final VoidCallback? onChanged;

  @override
  State<WarpRegistrationPage> createState() => _WarpRegistrationPageState();
}

class _WarpRegistrationPageState extends State<WarpRegistrationPage> {
  SbrProfileDocument? _document;
  WireMap? _warp;
  String? _error;
  String? _output;
  bool _loading = true;
  bool _busy = false;
  final _name = TextEditingController(text: 'WARP');
  String _transport = 'wireguard';

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void dispose() {
    _name.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    try {
      if (widget.profileId <= 0) throw StateError('请先创建并选择一个配置。');
      final document = await widget.bridge.getProfileDocument(widget.profileId);
      final warp = await widget.bridge.getWarpSnapshot();
      if (mounted) setState(() {
        _document = document;
        _warp = warp;
        _error = null;
        _loading = false;
      });
    } catch (error) {
      if (mounted) setState(() { _error = error.toString(); _loading = false; });
    }
  }

  void _show(String message) {
    if (mounted) showToolMessage(context, message);
  }

  Future<void> _register() async {
    final document = _document;
    if (document == null || _busy) return;
    final name = _name.text.trim();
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
        transport: _transport,
      );
      if (mounted) {
        setState(() => _output = '已注册并加入当前配置：' + (result['registration']?.toString() ?? ''));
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
    final pending = _warp?['pending'];
    return ToolPageScaffold(
      title: 'WARP 注册',
      onBack: widget.onBack,
      onRefresh: _load,
      loading: _loading,
      busy: _busy,
      error: _error,
      children: [
        ToolSection(title: '注册 WARP 节点', children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 10, 16, 4),
            child: material.TextField(
              controller: _name,
              decoration: const material.InputDecoration(labelText: '节点名称'),
            ),
          ),
          Padding(
            padding: const EdgeInsets.all(12),
            child: material.SegmentedButton<String>(
              segments: const [
                material.ButtonSegment(value: 'wireguard', label: Text('WireGuard')),
                material.ButtonSegment(value: 'http2', label: Text('HTTP/2')),
                material.ButtonSegment(value: 'http3', label: Text('HTTP/3')),
              ],
              selected: {_transport},
              onSelectionChanged: _busy ? null : (selection) => setState(() => _transport = selection.first),
            ),
          ),
          Padding(
            padding: const EdgeInsets.all(12),
            child: material.FilledButton(
              onPressed: _busy ? null : _register,
              child: Text(_busy ? '注册中…' : '注册并添加到当前配置'),
            ),
          ),
        ]),
        if (pending != null)
          ToolSection(title: '待完成操作', children: [
            Padding(padding: const EdgeInsets.all(12), child: Text(pending.toString())),
          ]),
        if (_output != null) Padding(padding: const EdgeInsets.all(8), child: Text(_output!)),
        const Text(
          '向 Cloudflare 注册 WARP 账号。注册结果由原生端写入当前配置；本页不会显示私钥或注册凭据。',
          style: TextStyle(fontSize: 12),
        ),
      ],
    );
  }
}
