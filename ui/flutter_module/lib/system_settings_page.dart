import 'dart:async';

// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';

class SystemSettingsPage extends StatefulWidget {
  const SystemSettingsPage({super.key, required this.bridge, required this.onBack});
  final SbrBridgeClient bridge;
  final VoidCallback onBack;

  @override
  State<SystemSettingsPage> createState() => _SystemSettingsPageState();
}

class _SystemSettingsPageState extends State<SystemSettingsPage> {
  WireMap? _settings;
  Object? _error;
  bool _saving = false;

  @override
  void initState() {
    super.initState();
    unawaited(_load());
  }

  Future<void> _load() async {
    try {
      final value = await widget.bridge.getSystemSettings();
      if (mounted) setState(() { _settings = value; _error = null; });
    } catch (error) {
      if (mounted) setState(() => _error = error);
    }
  }

  Future<void> _update(String key, bool value) async {
    final current = _settings;
    if (current == null || _saving) return;
    setState(() { _settings = {...current, key: value}; _saving = true; _error = null; });
    try {
      final fresh = await widget.bridge.updateSystemSettings({key: value});
      if (mounted) setState(() => _settings = fresh);
    } catch (error) {
      if (mounted) setState(() { _settings = current; _error = error; });
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final settings = _settings;
    return material.Scaffold(
      appBar: material.AppBar(
        leading: material.IconButton(
          tooltip: '返回更多功能',
          onPressed: widget.onBack,
          icon: const Icon(material.Icons.arrow_back),
        ),
        title: const Text('系统设置'),
        actions: [material.IconButton(onPressed: _saving ? null : _load,
          tooltip: '刷新', icon: const Icon(material.Icons.refresh))],
      ),
      body: settings == null
          ? Center(child: _error == null
              ? const material.CircularProgressIndicator()
              : material.Padding(padding: const EdgeInsets.all(24),
                  child: material.Column(mainAxisSize: material.MainAxisSize.min, children: [
                    Text('设置加载失败：$_error'),
                    const SizedBox(height: 12),
                    material.OutlinedButton(onPressed: _load, child: const Text('重试')),
                  ])))
          : material.ListView(padding: const EdgeInsets.fromLTRB(16, 12, 16, 28), children: [
              material.Card(child: material.ListTile(
                title: const Text('服务模式'),
                subtitle: Text(settings['serviceMode'] == 'vpn'
                    ? 'VPN（当前配置包含 TUN 入站）'
                    : '普通模式（当前配置不包含 TUN 入站）'),
                trailing: const Icon(material.Icons.lock_outline),
              )),
              const SizedBox(height: 12),
              material.Card(child: Column(children: [
                _switch('动态通知', 'dynamicNotification',
                    '控制前台服务通知的动态信息。', settings),
                const material.Divider(height: 1),
                _switch('系统代理', 'systemProxyEnabled',
                    '系统代理开关，修改后重启服务生效。', settings),
                const material.Divider(height: 1),
                _switch('允许绕过 VPN', 'allowBypass',
                    '允许应用通过 Android VPN bypass 机制绕过隧道。', settings),
                const material.Divider(height: 1),
                _switch('自动重定向（Root）', 'autoRedirect',
                    '启用 Root 环境下的自动流量重定向。', settings),
              ])),
              const SizedBox(height: 12),
              if (_saving) const material.LinearProgressIndicator(),
              if (_error != null) material.Card(
                child: material.Padding(padding: const EdgeInsets.all(16),
                  child: Text('保存失败，已恢复原值：$_error',
                    style: TextStyle(color: material.Theme.of(context).colorScheme.error))),
              ),
              const Padding(padding: EdgeInsets.all(12),
                child: Text('服务模式由当前配置是否包含 TUN 入站自动决定，不能手动指定。设置变更后可能需要重启服务生效。',
                  style: TextStyle(fontSize: 12, color: material.Colors.grey))),
            ]),
    );
  }

  Widget _switch(String title, String key, String subtitle, WireMap settings) =>
      material.SwitchListTile(
        title: Text(title),
        subtitle: Text(subtitle),
        value: settings[key] == true,
        onChanged: _saving ? null : (value) => unawaited(_update(key, value)),
      );
}
