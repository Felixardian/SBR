import 'dart:async';
import 'dart:convert';

import 'package:flutter/widgets.dart';
import 'package:flutter/cupertino.dart' as cupertino;
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
// Prism UI 0.1.3 still targets the in-SDK Material widget types.
// Keep the alias isolated until Prism publishes its material_ui migration.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart';
import 'package:mobile_scanner/mobile_scanner.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/dns_editor.dart';
import 'package:sbr_flutter_ui/dns_rules_editor.dart';
import 'package:sbr_flutter_ui/inbounds_editor.dart';
import 'package:sbr_flutter_ui/route_rules_editor.dart';
import 'package:sbr_flutter_ui/providers_page.dart';
import 'package:sbr_flutter_ui/rulesets_page.dart';
import 'package:sbr_flutter_ui/nodes_page.dart';
import 'package:sbr_flutter_ui/groups_page.dart';
import 'package:sbr_flutter_ui/system_settings_page.dart';
import 'package:sbr_flutter_ui/tool_detail_page.dart';

part 'app_shell.dart';
part 'profile_domain.dart';
part 'dashboard_page.dart';
part 'profiles_page.dart';
part 'proxy_page.dart';
part 'more_page.dart';
part 'general_config_editor.dart';
part 'localizations.dart';


class SbrHomePage extends StatefulWidget {
  const SbrHomePage({super.key});

  @override
  State<SbrHomePage> createState() => _SbrHomePageState();
}

class _SbrHomePageState extends State<SbrHomePage> {
  final SbrBridgeClient _bridge = SbrBridgeClient();
  final SbrSequenceGate _sequenceGate = SbrSequenceGate();
  StreamSubscription<SbrBridgeEvent>? _events;
  SbrHomeSnapshot? _snapshot;
  Object? _error;
  bool _loading = true;
  int _selectedTab = 0;
  final Set<String> _expandedGroups = <String>{};
  String _trafficPeriod = 'today';
  SbrTrafficSnapshot? _traffic;
  Object? _trafficError;
  bool _trafficLoading = true;
  String? _moreRoute;
  SbrConnectionsSnapshot? _connections;
  WireMap? _remoteSnapshot;
  WireMap? _stunSnapshot;
  WireMap? _tailscaleRuntime;
  SbrLogsSnapshot? _logs;
  String _connectionQuery = '';
  String _connectionNetwork = 'all';
  String _logQuery = '';
  String _logLevel = 'all';
  int _trafficRankTab = 0;
  bool _logsPaused = false;
  bool _profileActionBusy = false;
  bool _serviceActionBusy = false;
  String? _selectingNode;
  SbrProfileSummary? _editingProfile;
  bool _generalEditorMode = false;
  bool _dnsEditorMode = false;
  bool _dnsRulesEditorMode = false;
  bool _inboundsEditorMode = false;
  bool _routeRulesEditorMode = false;
  SbrProfileDocument? _profileDocument;
  TextEditingController? _profileEditorController;
  bool _profileDocumentLoading = false;
  bool _profileDocumentSaving = false;
  Object? _profileDocumentError;
  WireMap? _routeRuleMetadata;
  WireMap? _themeSettings;
  WireMap? _dnsRuleMetadata;
  List<SbrLogSummary> _visibleLogs = const [];

  @override
  void initState() {
    super.initState();
    unawaited(_connect());
    unawaited(_loadTraffic(_trafficPeriod));
  }

  Future<void> _connect() async {
    if (mounted) {
      setState(() {
        _loading = true;
        _error = null;
      });
    }
    await _events?.cancel();
    try {
      // The native StateFlows replay their latest values to a new listener.
      // Fetching the snapshot first and subscribing second therefore closes
      // the gap without allowing an older snapshot to overwrite newer events.
      final snapshot = await _bridge.getHomeSnapshot();
      if (!mounted) return;
      _sequenceGate.reset(snapshot.sequence);
      setState(() {
        _snapshot = snapshot;
        _loading = false;
      });
      _events = _bridge.events().listen(
        _applyEvent,
        onError: (Object error, StackTrace stack) {
          if (!mounted) return;
          setState(() => _error = error);
        },
      );
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _error = error;
      });
    }
  }

  Future<void> _toggleService() async {
    final status = _snapshot?.runtimeStatus;
    if (_serviceActionBusy || status == null || status == 'Starting' || status == 'Stopping') {
      return;
    }
    setState(() => _serviceActionBusy = true);
    try {
      if (status == 'Started') {
        await _bridge.stopService();
      } else {
        await _bridge.startService();
      }
    } catch (error) {
      if (mounted) setState(() => _error = error);
    } finally {
      if (mounted) setState(() => _serviceActionBusy = false);
    }
  }

  Future<void> _loadTraffic(String period) async {
    setState(() {
      _trafficLoading = true;
      _trafficError = null;
    });
    try {
      final snapshot = await _bridge.getTrafficSnapshot(period);
      if (!mounted || _trafficPeriod != period) return;
      setState(() {
        _traffic = snapshot;
        _trafficLoading = false;
      });
    } catch (error) {
      if (!mounted || _trafficPeriod != period) return;
      setState(() {
        _trafficError = error;
        _trafficLoading = false;
      });
    }
  }

  String _formatBytes(int bytes) {
    const units = ['B', 'KB', 'MB', 'GB', 'TB'];
    var value = bytes.toDouble();
    var unit = 0;
    while (value >= 1024 && unit < units.length - 1) {
      value /= 1024;
      unit++;
    }
    return unit == 0 ? '${value.toStringAsFixed(0)} ${units[unit]}'
        : '${value.toStringAsFixed(1)} ${units[unit]}';
  }

  void _applyEvent(SbrBridgeEvent event) {
    if (!_sequenceGate.accept(event) || !mounted) return;
    final current = _snapshot;
    if (current == null) return;
    try {
      switch (event.name) {
        case 'runtime.status':
          final status = event.payload['status'];
          if (status is! String ||
              !const {'Stopped', 'Starting', 'Started', 'Stopping'}
                  .contains(status)) {
            throw FormatException('Invalid runtime.status event payload');
          }
          setState(() => _snapshot = current.copyWith(runtimeStatus: status));
          break;
        case 'groups.snapshot':
          final groups = SbrGroupsSnapshot.fromWire(event.payload);
          setState(() => _snapshot = current.copyWith(groups: groups));
          break;
        case 'profile.selection':
          unawaited(_SbrProfileDomain(this)._refreshProfiles());
          break;
        case 'connections.snapshot':
          setState(() => _connections = SbrConnectionsSnapshot.fromWire(event.payload));
          break;
        case 'logs.snapshot':
          final logs = SbrLogsSnapshot.fromWire(event.payload);
          setState(() { _logs = logs; if (!_logsPaused) _visibleLogs = logs.logs; });
          break;
        case 'remote.snapshot':
          setState(() => _remoteSnapshot = event.payload);
          break;
        case 'stun.snapshot':
          setState(() => _stunSnapshot = event.payload);
          break;
        case 'tailscale.snapshot':
          setState(() => _tailscaleRuntime = event.payload);
          break;
        case 'external.import':
          final text = event.payload['text'];
          final nameHint = event.payload['nameHint'];
          if (text is! String || (nameHint != null && nameHint is! String)) {
            throw const FormatException('Invalid external import payload');
          }
          unawaited(_SbrProfileDomain(this)._handleSharedText(text, nameHint: nameHint as String?));
          break;
      }
    } catch (error) {
      setState(() => _error = error);
    }
  }

  @override
  void dispose() {
    unawaited(_events?.cancel());
    _profileEditorController?.dispose();
    super.dispose();
  }

  String _statusLabel(String status) => switch (status) {
        'Started' => '运行中',
        'Starting' => '正在启动',
        'Stopping' => '正在停止',
        _ => '未运行',
      };

  @override
  Widget build(BuildContext context) {
    final colors = context.colorScheme;
    final snapshot = _snapshot;
    final selectedProfile = snapshot == null
        ? null
        : snapshot.profiles.profiles
            .where((profile) => profile.id == snapshot.profiles.selectedProfileId)
            .firstOrNull;
    final destinations = [
      ('首页', cupertino.CupertinoIcons.house_fill),
      ('配置', cupertino.CupertinoIcons.square_stack_3d_up_fill),
      ('代理', cupertino.CupertinoIcons.arrow_left_right),
      ('更多', cupertino.CupertinoIcons.ellipsis),
    ];

    return PopScope<Object?>(
      // Keep the embedded Flutter route alive. Android back is forwarded by
      // FlutterPreviewPage; this scope first unwinds Flutter's own route state.
      canPop: false,
      onPopInvokedWithResult: (didPop, result) {
        if (!didPop) _handleSystemBack();
      },
      child: Surface(
      color: colors.surface,
      child: SafeArea(
        child: Column(
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(22, 18, 22, 14),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.center,
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          (_routeRulesEditorMode ? '路由规则' : (_dnsRulesEditorMode ? 'DNS 规则' : (_dnsEditorMode ? 'DNS' : (_generalEditorMode ? '通用设置' : _editingProfile?.name)))) ??
                              (_selectedTab == 3 && _moreRoute != null
                                  ? (_moreRoute == 'connections' ? '连接管理' : (_moreRoute == 'logs' ? '运行日志' : (_moreRoute == 'providers' ? '节点订阅' : '规则集')))
                                  : destinations[_selectedTab].$1),
                          style: const TextStyle(
                            fontSize: 30,
                            fontWeight: FontWeight.w700,
                            letterSpacing: -0.8,
                          ),
                        ),
                        const SizedBox(height: 3),
                        Text(
                          'Singbox R  ·  网络代理',
                          style: TextStyle(
                            color: colors.onSurfaceVariant,
                            fontSize: 12,
                          ),
                        ),
                      ],
                    ),
                  ),
                  if (_editingProfile != null)
                    material.IconButton(
                      tooltip: '返回配置列表',
                      onPressed: _profileDocumentSaving ? null : _SbrProfileDomain(this)._closeProfileEditor,
                      icon: const Icon(material.Icons.arrow_back),
                    )
                  else if (_selectedTab == 0)
                    GestureDetector(
                      onTap: _connect,
                      child: Padding(
                        padding: const EdgeInsets.all(8),
                        child: Text('刷新',
                            style: TextStyle(color: colors.primary)),
                      ),
                    ),
                ],
              ),
            ),
            Expanded(
              child: AnimatedSwitcher(
                duration: const Duration(milliseconds: 220),
                child: KeyedSubtree(
                  key: ValueKey('$_selectedTab:$_moreRoute'),
                  child: _editingProfile != null
                      ? (_routeRulesEditorMode ? _SbrProfileDomain(this)._buildRouteRulesEditor(colors) : (_inboundsEditorMode ? _SbrProfileDomain(this)._buildInboundsEditor(colors) : (_dnsRulesEditorMode ? _SbrProfileDomain(this)._buildDnsRulesEditor(colors) : (_dnsEditorMode ? _SbrProfileDomain(this)._buildDnsEditor(colors) : (_generalEditorMode ? _SbrProfileDomain(this)._buildGeneralEditor(colors) : _SbrProfileDomain(this)._buildProfileEditor(colors))))))
                      : _selectedTab == 0
                          ? _SbrDashboardPage(this)._buildHome(colors, snapshot, selectedProfile)
                      : _selectedTab == 1
                          ? _SbrProfilesPage(this)._buildProfiles(colors, snapshot)
                          : _selectedTab == 2
                              ? _SbrProxyPage(this)._buildProxyGroups(colors, snapshot)
                              : _SbrMorePage(this)._buildMore(colors),
                ),
              ),
            ),
            if (_editingProfile == null)
            Container(
              padding: const EdgeInsets.fromLTRB(8, 8, 8, 6),
              decoration: BoxDecoration(
                color: colors.surface,
                border: Border(
                  top: BorderSide(
                    color: colors.outlineVariant.withValues(alpha: 0.45),
                  ),
                ),
              ),
              child: Row(
                children: [
                  for (var i = 0; i < destinations.length; i++)
                    Expanded(
                      child: GestureDetector(
                        behavior: HitTestBehavior.opaque,
                        onTap: () { if (i != 3 && _moreRoute != null) { unawaited(_SbrMorePage(this)._stopMoreRoute(_moreRoute!)); _moreRoute = null; } setState(() => _selectedTab = i); },
                        child: Padding(
                          padding: const EdgeInsets.symmetric(vertical: 5),
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Text(
                                destinations[i].$2,
                                style: TextStyle(
                                  fontSize: 21,
                                  color: _selectedTab == i
                                      ? colors.primary
                                      : colors.onSurfaceVariant,
                                ),
                              ),
                              const SizedBox(height: 3),
                              Text(
                                destinations[i].$1,
                                style: TextStyle(
                                  fontSize: 11,
                                  fontWeight: _selectedTab == i
                                      ? FontWeight.w700
                                      : FontWeight.normal,
                                  color: _selectedTab == i
                                      ? colors.primary
                                      : colors.onSurfaceVariant,
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                    ),
                ],
              ),
            ),
          ],
        ),
      ),
      ),
    );
  }

  void _handleSystemBack() {
    if (_profileDocumentSaving) return;
    if (_editingProfile != null) {
      _SbrProfileDomain(this)._closeProfileEditor();
      return;
    }
    if (_selectedTab == 3 && _moreRoute != null) {
      final route = _moreRoute!;
      setState(() => _moreRoute = null);
      unawaited(_SbrMorePage(this)._stopMoreRoute(route));
      return;
    }
    if (_selectedTab != 0) {
      setState(() => _selectedTab = 0);
      return;
    }
    // Flutter is the launcher root now; leave the Android task at its root.
    SystemNavigator.pop();
  }
}            Padding(
              padding: const EdgeInsets.fromLTRB(22, 10, 18, 12),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.end,
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          (_routeRulesEditorMode ? '路由规则' : (_dnsRulesEditorMode ? 'DNS 规则' : (_dnsEditorMode ? 'DNS' : (_generalEditorMode ? '通用设置' : _editingProfile?.name)))) ??
                              (_selectedTab == 3 && _moreRoute != null
                                  ? (_moreRoute == 'connections' ? '连接管理' : (_moreRoute == 'logs' ? '运行日志' : (_moreRoute == 'providers' ? '节点订阅' : '规则集')))
                                  : destinations[_selectedTab].$1),
                          style: const TextStyle(
                            fontSize: 34,
                            fontWeight: FontWeight.w800,
                            letterSpacing: -1.15,
                            height: 1.08,
                          ),
                        ),
                      ],
                    ),
                  ),
                  if (_editingProfile != null)
                    cupertino.CupertinoButton(
                      padding: const EdgeInsets.all(8),
                      onPressed: _profileDocumentSaving ? null : _SbrProfileDomain(this)._closeProfileEditor,
                      child: const Icon(cupertino.CupertinoIcons.back, size: 23),
                    )
                  else if (_selectedTab == 0)
                    cupertino.CupertinoButton(
                      padding: const EdgeInsets.all(8),
                      onPressed: _connect,
                      child: const Icon(cupertino.CupertinoIcons.refresh, size: 22),
                    ),
                ],
              ),
            ),
            if (_editingProfile == null)
              cupertino.CupertinoTabBar(
                currentIndex: _selectedTab,
                backgroundColor: colors.surface,
                activeColor: colors.primary,
                inactiveColor: colors.onSurfaceVariant,
                border: Border(top: BorderSide(
                  color: colors.outlineVariant.withValues(alpha: .45), width: .5)),
                onTap: (index) {
                  if (index != 3 && _moreRoute != null) {
                    unawaited(_SbrMorePage(this)._stopMoreRoute(_moreRoute!));
                    _moreRoute = null;
                  }
                  setState(() => _selectedTab = index);
                },
                items: [
                  for (var i = 0; i < destinations.length; i++)
                    material.BottomNavigationBarItem(
                      icon: Icon(destinations[i].$2, size: 22),
                      label: destinations[i].$1,
                    ),
                ],
              ),

