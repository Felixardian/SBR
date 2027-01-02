import 'dart:async';

import 'package:flutter/widgets.dart';
// Prism UI 0.1.3 still targets the in-SDK Material widget types; the
// material import stays only for Icons.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

class SystemSettingsPage extends StatefulWidget {
  const SystemSettingsPage({
    super.key,
    required this.bridge,
    required this.onBack,
  });
  final SbrBridgeClient bridge;
  final VoidCallback onBack;

  @override
  State<SystemSettingsPage> createState() => _SystemSettingsPageState();
}

class _SystemSettingsPageState extends State<SystemSettingsPage>
    with WidgetsBindingObserver {
  WireMap? _settings;
  Object? _error;
  bool _saving = false;
  bool? _batteryIgnored;
  bool _requestingBattery = false;
  int _batteryRead = 0;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    unawaited(_load());
  }

  Future<void> _load() async {
    try {
      final value = await widget.bridge.getSystemSettings();
      if (mounted) await _refreshBattery();
      if (mounted)
        setState(() {
          _settings = value;
          _error = null;
        });
    } catch (error) {
      if (mounted) setState(() => _error = error);
    }
  }

  Future<void> _update(String key, bool value) async {
    final current = _settings;
    if (current == null || _saving) return;
    setState(() {
      _settings = {...current, key: value};
      _saving = true;
      _error = null;
    });
    try {
      final fresh = await widget.bridge.updateSystemSettings({key: value});
      if (mounted) setState(() => _settings = fresh);
    } catch (error) {
      if (mounted)
        setState(() {
          _settings = current;
          _error = error;
        });
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final settings = _settings;
    final colors = prism.Theme.of(context).colorScheme;
    return EdgeSwipeBack(
      onBack: widget.onBack,
      child: Column(
        children: [
          PrismPageHeader(
            title: '系统设置',
            onBack: widget.onBack,
            trailing: prism.IconButton(
              tooltip: '刷新',
              onPressed: _saving ? null : _load,
              icon: Icon(
                material.Icons.refresh_rounded,
                color: colors.onSurface,
              ),
            ),
          ),
          Expanded(
            child: settings == null
                ? Center(
                    child: _error == null
                        ? const prism.ActivityIndicator.page()
                        : Padding(
                            padding: const EdgeInsets.all(24),
                            child: Column(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Text('设置加载失败：$_error'),
                                const SizedBox(height: 12),
                                prism.OutlinedButton(
                                  onPressed: _load,
                                  child: const Text('重试'),
                                ),
                              ],
                            ),
                          ),
                  )
                : ListView(
                    padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
                    children: [
                      EditorGroup(
                        rows: [
                          EditorRow(
                            title: '服务模式',
                            subtitle: settings['serviceMode'] == 'vpn'
                                ? 'VPN（当前配置包含 TUN 入站）'
                                : '普通模式（当前配置不包含 TUN 入站）',
                            trailing: Icon(
                              material.Icons.lock_outline_rounded,
                              color: colors.onSurfaceVariant,
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 16),
                      EditorGroup(
                        rows: [
                          EditorRow(
                            title: '忽略电池优化',
                            subtitle: _batteryIgnored == true
                                ? '已豁免，息屏保活正常。三星另需电池设为不受限制、关闭深度睡眠。'
                                : '未豁免，息屏可能被系统停止（VPN 图标在但已断开）。点按前往系统设置允许；三星另需电池设为不受限制、关闭深度睡眠。',
                            value: _batteryIgnored == null
                                ? '检测中'
                                : _batteryIgnored!
                                ? '已豁免'
                                : '未豁免',
                            chevron: true,
                            onTap: () => unawaited(_requestBattery()),
                          ),
                        ],
                      ),
                      const SizedBox(height: 16),
                      EditorGroup(
                        rows: [
                          _switch(
                            '动态通知',
                            'dynamicNotification',
                            '控制前台服务通知的动态信息。',
                            settings,
                          ),
                          _switch(
                            '系统代理',
                            'systemProxyEnabled',
                            '系统代理开关，修改后重启服务生效。',
                            settings,
                          ),
                          _switch(
                            'auto_redirect（需 root）',
                            'autoRedirectEnabled',
                            '安卓 root netfilter 重定向，默认关；失败自动回退普通 TUN，重启服务生效。',
                            settings,
                          ),
                          _switch(
                            '允许绕过 VPN',
                            'allowBypass',
                            '允许应用通过 Android VPN bypass 机制绕过隧道。',
                            settings,
                          ),
                        ],
                      ),
                      if (_saving) ...[
                        const SizedBox(height: 16),
                        const prism.LinearProgressIndicator(),
                      ],
                      if (_error != null) ...[
                        const SizedBox(height: 16),
                        EditorGroup(
                          rows: [
                            Padding(
                              padding: const EdgeInsets.all(16),
                              child: Text(
                                '保存失败，已恢复原值：$_error',
                                style: TextStyle(color: colors.error),
                              ),
                            ),
                          ],
                        ),
                      ],
                      Padding(
                        padding: const EdgeInsets.fromLTRB(4, 16, 4, 0),
                        child: Text(
                          '服务模式由当前配置是否包含 TUN 入站自动决定，不能手动指定。设置变更后可能需要重启服务生效。',
                          style: TextStyle(
                            fontSize: 12,
                            color: colors.onSurfaceVariant,
                          ),
                        ),
                      ),
                    ],
                  ),
          ),
        ],
      ),
    );
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) unawaited(_refreshBattery());
  }

  Future<void> _refreshBattery() async {
    final read = ++_batteryRead;
    try {
      final battery = await widget.bridge.batteryOptimizationIgnored();
      if (mounted && read == _batteryRead) {
        setState(() => _batteryIgnored = battery);
      }
    } catch (_) {
      // Retain the last known status if a host query was interrupted.
    }
  }

  Future<void> _requestBattery() async {
    if (_requestingBattery || _batteryIgnored == true) return;
    _requestingBattery = true;
    try {
      await widget.bridge.requestBatteryOptimizationExemption();
      if (mounted) await _refreshBattery();
    } catch (error) {
      if (mounted) setState(() => _error = error);
    } finally {
      _requestingBattery = false;
    }
  }

  Widget _switch(String title, String key, String subtitle, WireMap settings) =>
      EditorSwitchRow(
        title: title,
        subtitle: subtitle,
        value: settings[key] == true,
        onChanged: _saving ? null : (value) => unawaited(_update(key, value)),
      );
}
