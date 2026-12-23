import 'dart:async';
import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/tool_shared.dart';

class DiagnosticsPage extends StatefulWidget {
  const DiagnosticsPage({
    super.key,
    required this.bridge,
    required this.onBack,
    this.initialSnapshot,
  });

  final SbrBridgeClient bridge;
  final VoidCallback onBack;
  final WireMap? initialSnapshot;

  @override
  State<DiagnosticsPage> createState() => _DiagnosticsPageState();
}

class _DiagnosticsPageState extends State<DiagnosticsPage> {
  WireMap? _stun;
  String? _error;
  String? _output;
  bool _loading = true;
  bool _busy = false;
  final _stunServer = TextEditingController();
  final _stunOutbound = TextEditingController();
  final _target = TextEditingController();
  final _domain = TextEditingController();

  @override
  void initState() {
    super.initState();
    _stun = widget.initialSnapshot;
    _load();
  }

  @override
  void didUpdateWidget(covariant DiagnosticsPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(widget.initialSnapshot, oldWidget.initialSnapshot) &&
        widget.initialSnapshot != null) {
      _stun = widget.initialSnapshot;
    }
  }

  @override
  void dispose() {
    widget.bridge.cancelStunTest();
    _stunServer.dispose();
    _stunOutbound.dispose();
    _target.dispose();
    _domain.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    try {
      final value = await widget.bridge.getStunSnapshot();
      _stunServer.text = (value['server'] as String?) ?? 'stun.l.google.com:19302';
      _stunOutbound.text = (value['selectedOutbound'] as String?) ?? '';
      if (mounted) setState(() { _stun = value; _error = null; _loading = false; });
    } catch (error) {
      if (mounted) setState(() { _error = error.toString(); _loading = false; });
    }
  }

  Future<void> _runDiagnostic(String operation) async {
    setState(() { _busy = true; _error = null; _output = '$operation 运行中…'; });
    try {
      final output = await widget.bridge.executeDiagnostic(
        operation,
        target: _target.text.trim(),
        domain: _domain.text.trim(),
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

  Widget _diagnosticsBody() {
    final stun = _stun ?? const <String, Object?>{};
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      ToolSection(title: 'STUN / NAT', children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 8, 16, 4),
          child: material.TextField(controller: _stunServer, decoration: const material.InputDecoration(labelText: 'STUN 服务器')),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 8),
          child: material.TextField(controller: _stunOutbound, decoration: const material.InputDecoration(labelText: '指定出站（留空为自动）')),
        ),
        material.ListTile(title: const Text('外部地址'), trailing: Text((stun['externalAddr'] ?? '—').toString())),
        material.ListTile(title: const Text('延迟'), trailing: Text((stun['latencyMs'] ?? 0).toString() + ' ms')),
        material.ListTile(title: const Text('NAT 映射'), trailing: Text((stun['natMappingText'] ?? '—').toString())),
        material.ListTile(title: const Text('NAT 过滤'), trailing: Text((stun['natFilteringText'] ?? '—').toString())),
        Padding(
          padding: const EdgeInsets.all(12),
          child: material.FilledButton(
            onPressed: _busy ? null : _toggleStun,
            child: Text(stun['isRunning'] == true ? '停止 STUN 测试' : '开始 STUN 测试'),
          ),
        ),
      ]),
      ToolSection(title: '路由匹配 / DNS 查询', children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 8, 16, 4),
          child: material.TextField(controller: _target, decoration: const material.InputDecoration(labelText: '目标（域名或 IP）')),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(12, 4, 12, 4),
          child: Row(children: [
            Expanded(child: material.OutlinedButton(
              onPressed: _busy ? null : () => _runDiagnostic('routeMatch'),
              child: const Text('路由匹配'),
            )),
            const SizedBox(width: 8),
            Expanded(child: material.OutlinedButton(
              onPressed: _busy ? null : () => _runDiagnostic('endpointProbe'),
              child: const Text('端点探测'),
            )),
          ]),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 4),
          child: material.TextField(controller: _domain, decoration: const material.InputDecoration(labelText: 'DNS 查询域名')),
        ),
        Padding(
          padding: const EdgeInsets.all(12),
          child: Row(children: [
            Expanded(child: material.OutlinedButton(
              onPressed: _busy ? null : () => _runDiagnostic('dnsQuery'),
              child: const Text('DNS 查询'),
            )),
            const SizedBox(width: 8),
            Expanded(child: material.OutlinedButton(
              onPressed: _busy ? null : () => _runDiagnostic('dnsClear'),
              child: const Text('清 DNS 缓存'),
            )),
          ]),
        ),
      ]),
      if (_output != null)
        ToolSection(title: '诊断输出', children: [
          Padding(
            padding: const EdgeInsets.all(14),
            child: material.SelectableText(_output!, style: const TextStyle(fontFamily: 'monospace')),
          ),
        ]),
    ]);
  }

  @override
  Widget build(BuildContext context) => ToolPageScaffold(
        title: '诊断',
        onBack: widget.onBack,
        onRefresh: _load,
        loading: _loading,
        busy: _busy,
        error: _error,
        children: [_diagnosticsBody()],
      );
}
