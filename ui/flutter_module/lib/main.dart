import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';

void main() => runApp(const SbrPreviewApp());

class SbrPreviewApp extends StatelessWidget {
  const SbrPreviewApp({super.key});

  @override
  Widget build(BuildContext context) {
    final theme = ThemeData(
      colorScheme: ColorScheme.fromSeed(
        seedColor: const Color(0xFF007AFF),
        style: ColorStyle.soft,
      ),
    );

    return PrismApp(
      title: 'Singbox R',
      theme: theme,
      darkTheme: theme,
      localizationsDelegates: const [SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN'), Locale('en', 'US')],
      debugShowCheckedModeBanner: false,
      builder: (context, child) {
        final size = MediaQuery.sizeOf(context);
        return ViewScope(
          size: size,
          isMobile: size.width < 600,
          child: child!,
        );
      },
      home: const SbrHomePreview(),
    );
  }
}

class SbrHomePreview extends StatefulWidget {
  const SbrHomePreview({super.key});

  @override
  State<SbrHomePreview> createState() => _SbrHomePreviewState();
}

class _SbrHomePreviewState extends State<SbrHomePreview> {
  final SbrBridgeClient _bridge = SbrBridgeClient();
  final SbrSequenceGate _sequenceGate = SbrSequenceGate();
  StreamSubscription<SbrBridgeEvent>? _events;
  SbrHomeSnapshot? _snapshot;
  Object? _error;
  bool _loading = true;
  bool _showProfiles = false;
  final Set<String> _expandedGroups = <String>{};
  String _trafficPeriod = 'today';
  SbrTrafficSnapshot? _traffic;
  Object? _trafficError;
  bool _trafficLoading = true;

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
          unawaited(_refreshProfiles());
          break;
      }
    } catch (error) {
      setState(() => _error = error);
    }
  }

  Future<void> _refreshProfiles() async {
    try {
      final profiles = await _bridge.getProfilesSnapshot();
      if (!mounted || _snapshot == null) return;
      setState(() => _snapshot = _snapshot!.copyWith(profiles: profiles));
    } catch (error) {
      if (mounted) setState(() => _error = error);
    }
  }

  @override
  void dispose() {
    unawaited(_events?.cancel());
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

    return Surface(
      color: colors.surface,
      child: SafeArea(
        child: ListView(
            padding: const EdgeInsets.fromLTRB(20, 18, 20, 32),
            children: [
              const Text(
                'Singbox R',
                style: TextStyle(fontSize: 32, fontWeight: FontWeight.w700),
              ),
              const SizedBox(height: 6),
              Text(
                '网络代理控制面板',
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 14),
              ),
              const SizedBox(height: 28),
              _sectionLabel('服务', colors),
              const SizedBox(height: 10),
              Surface(
                color: colors.surfaceContainer,
                child: ListRow(
                  title: const Text('运行状态'),
                  subtitle: Text(
                    snapshot == null ? (_loading ? '正在连接宿主…' : '状态不可用') :
                        _statusLabel(snapshot.runtimeStatus),
                  ),
                  trailing: snapshot == null && _loading
                      ? const Text('…')
                      : Text(
                          snapshot?.runtimeStatus == 'Started' ? '●' : '○',
                          style: TextStyle(
                            color: snapshot?.runtimeStatus == 'Started'
                                ? colors.primary
                                : colors.onSurfaceVariant,
                          ),
                        ),
                ),
              ),
              const SizedBox(height: 24),
              _sectionLabel('流量统计', colors),
              const SizedBox(height: 10),
              Row(
                children: [
                  for (final entry in const [
                    ('today', '日'),
                    ('week', '周'),
                    ('month', '月'),
                  ])
                    Expanded(
                      child: GestureDetector(
                        behavior: HitTestBehavior.opaque,
                        onTap: () {
                          if (_trafficPeriod == entry.$1) return;
                          setState(() => _trafficPeriod = entry.$1);
                          unawaited(_loadTraffic(entry.$1));
                        },
                        child: Padding(
                          padding: const EdgeInsets.symmetric(vertical: 10),
                          child: Center(
                            child: Text(
                              entry.$2,
                              style: TextStyle(
                                color: _trafficPeriod == entry.$1
                                    ? colors.primary
                                    : colors.onSurfaceVariant,
                                fontWeight: _trafficPeriod == entry.$1
                                    ? FontWeight.w700
                                    : FontWeight.normal,
                              ),
                            ),
                          ),
                        ),
                      ),
                    ),
                ],
              ),
              Surface(
                color: colors.surfaceContainer,
                child: Padding(
                  padding: const EdgeInsets.all(16),
                  child: _trafficLoading
                      ? const Text('正在读取流量统计…')
                      : _trafficError != null
                          ? Text('流量统计暂时不可用：$_trafficError',
                              style: TextStyle(color: colors.error))
                          : _traffic?.available != true
                              ? Text('暂无记账数据，运行服务后开始统计',
                                  style: TextStyle(color: colors.onSurfaceVariant))
                              : Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(
                                      _formatBytes(_traffic!.totalUp + _traffic!.totalDown),
                                      style: const TextStyle(
                                        fontSize: 25,
                                        fontWeight: FontWeight.w700,
                                      ),
                                    ),
                                    const SizedBox(height: 4),
                                    Text('↑ ${_formatBytes(_traffic!.totalUp)}  ·  ↓ ${_formatBytes(_traffic!.totalDown)}',
                                        style: TextStyle(color: colors.onSurfaceVariant)),
                                    const SizedBox(height: 12),
                                    Row(
                                      children: [
                                        Expanded(
                                          child: Column(
                                            crossAxisAlignment: CrossAxisAlignment.start,
                                            children: [
                                              Text('代理', style: TextStyle(color: colors.primary)),
                                              Text(_formatBytes(_traffic!.proxyUp + _traffic!.proxyDown),
                                                  style: const TextStyle(fontWeight: FontWeight.w600)),
                                            ],
                                          ),
                                        ),
                                        Expanded(
                                          child: Column(
                                            crossAxisAlignment: CrossAxisAlignment.start,
                                            children: [
                                              Text('直连', style: TextStyle(color: colors.onSurfaceVariant)),
                                              Text(_formatBytes(_traffic!.directUp + _traffic!.directDown),
                                                  style: const TextStyle(fontWeight: FontWeight.w600)),
                                            ],
                                          ),
                                        ),
                                      ],
                                    ),
                                  ],
                                ),
                ),
              ),
              const SizedBox(height: 24),
              _sectionLabel('配置', colors),
              const SizedBox(height: 10),
              Surface(
                color: colors.surfaceContainer,
                child: ListRow(
                  title: const Text('当前配置'),
                  subtitle: Text(selectedProfile?.name ??
                      (snapshot?.profiles.selectionState == 'missing'
                          ? '所选配置不存在'
                          : '未选择配置')),
                  trailing: Text(
                    selectedProfile == null ? '—' : '已选择',
                    style: TextStyle(color: colors.onSurfaceVariant),
                  ),
                ),
              ),
              const SizedBox(height: 8),
              GestureDetector(
                onTap: snapshot == null
                    ? null
                    : () => setState(() => _showProfiles = !_showProfiles),
                child: Padding(
                  padding: const EdgeInsets.symmetric(vertical: 10),
                  child: Text(
                    _showProfiles ? '收起配置列表' : '查看全部配置（${snapshot?.profiles.profiles.length ?? 0}）',
                    style: TextStyle(color: colors.primary, fontSize: 13),
                  ),
                ),
              ),
              if (_showProfiles && snapshot != null)
                Surface(
                  color: colors.surfaceContainer,
                  child: snapshot.profiles.profiles.isEmpty
                      ? Padding(
                          padding: const EdgeInsets.all(16),
                          child: Text(
                            '暂无配置',
                            style: TextStyle(color: colors.onSurfaceVariant),
                          ),
                        )
                      : Column(
                          children: [
                            for (final profile in snapshot.profiles.profiles)
                              ListRow(
                                title: Text(profile.name),
                                subtitle: Text(
                                  '${profile.isRemote ? '远程订阅' : '本地配置'} · '
                                  '${profile.autoUpdate ? '每 ${profile.updateInterval} 分钟更新' : '手动更新'}'
                                  '${profile.isDefault ? ' · 默认配置' : ''}',
                                ),
                                trailing: Text(
                                  profile.id == snapshot.profiles.selectedProfileId
                                      ? '当前'
                                      : '只读',
                                  style: TextStyle(
                                    color: profile.id == snapshot.profiles.selectedProfileId
                                        ? colors.primary
                                        : colors.onSurfaceVariant,
                                  ),
                                ),
                              ),
                          ],
                        ),
                ),
              const SizedBox(height: 24),
              _sectionLabel('代理组', colors),
              const SizedBox(height: 10),
              Surface(
                color: colors.surfaceContainer,
                child: snapshot == null || snapshot.groups.groups.isEmpty
                    ? Padding(
                        padding: const EdgeInsets.all(16),
                        child: Text(
                          snapshot?.groups.isLoading == true
                              ? '正在读取代理组…'
                              : '暂无代理组',
                          style: TextStyle(color: colors.onSurfaceVariant),
                        ),
                      )
                    : Column(
                        children: [
                          for (final group in snapshot.groups.groups) ...[
                            GestureDetector(
                              behavior: HitTestBehavior.opaque,
                              onTap: () => setState(() {
                                if (!_expandedGroups.add(group.tag)) {
                                  _expandedGroups.remove(group.tag);
                                }
                              }),
                              child: ListRow(
                                title: Text(group.tag),
                                subtitle: Text(_groupSummary(group)),
                                trailing: Text(
                                  _expandedGroups.contains(group.tag) ? '⌃' : '⌄',
                                  style: TextStyle(color: colors.onSurfaceVariant),
                                ),
                              ),
                            ),
                            if (_expandedGroups.contains(group.tag))
                              for (final item in group.items)
                                Padding(
                                  padding: const EdgeInsets.only(left: 18),
                                  child: ListRow(
                                    title: Text(item.tag),
                                    subtitle: Text(item.displayType),
                                    trailing: Text(
                                      item.tag == group.selected
                                          ? '当前'
                                          : item.urlTestDelay > 0
                                              ? '${item.urlTestDelay} ms'
                                              : '—',
                                      style: TextStyle(
                                        color: item.tag == group.selected
                                            ? colors.primary
                                            : colors.onSurfaceVariant,
                                        fontSize: 12,
                                      ),
                                    ),
                                  ),
                                ),
                          ],
                        ],
                      ),
              ),
              if (_error != null) ...[
                const SizedBox(height: 18),
                Text(
                  '宿主连接或数据读取失败：$_error',
                  style: TextStyle(color: colors.error, fontSize: 12),
                ),
                Align(
                  alignment: Alignment.centerLeft,
                  child: GestureDetector(
                    onTap: _connect,
                    child: const Padding(
                      padding: EdgeInsets.symmetric(vertical: 10),
                      child: Text('重新连接'),
                    ),
                  ),
                ),
              ],
              const SizedBox(height: 18),
              Text(
                '只读界面：服务控制、配置切换和代理组选择仍由原生 Compose 页面负责。',
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
              ),
            ],
          ),
      ),
    );
  }

  String _groupSummary(SbrProxyGroup group) {
    final selected = group.items
        .where((item) => item.tag == group.selected)
        .firstOrNull;
    final parts = <String>[
      group.displayType,
      '${group.items.length} 个节点',
    ];
    if (selected != null && selected.urlTestDelay > 0) {
      parts.add('${selected.urlTestDelay} ms');
    }
    return parts.join(' · ');
  }

  Widget _sectionLabel(String label, dynamic colors) => Text(
        label,
        style: TextStyle(
          color: colors.onSurfaceVariant,
          fontSize: 13,
          fontWeight: FontWeight.w600,
        ),
      );
}

class SbrUiLocalizations extends UiLocalizations {
  SbrUiLocalizations();

  static const delegate = _SbrUiLocalizationsDelegate();

  @override
  String get back => '返回';
  @override
  String get cancel => '取消';
  @override
  String get clearSearch => '清除搜索';
  @override
  String get close => '关闭';
  @override
  String get copy => '复制';
  @override
  String get cut => '剪切';
  @override
  String get dialog => '对话框';
  @override
  String get hidePassword => '隐藏密码';
  @override
  String get more => '更多';
  @override
  String get noSearchResults => '没有搜索结果';
  @override
  String get paste => '粘贴';
  @override
  String get reset => '重置';
  @override
  String get select => '选择';
  @override
  String get search => '搜索';
  @override
  String get selectAll => '全选';
  @override
  String get showLess => '收起';
  @override
  String get showMore => '显示更多';
  @override
  String get showPassword => '显示密码';
  @override
  String get sort => '排序';
  @override
  String get submit => '确定';
}

class _SbrUiLocalizationsDelegate
    extends LocalizationsDelegate<UiLocalizations> {
  const _SbrUiLocalizationsDelegate();

  @override
  bool isSupported(Locale locale) =>
      locale.languageCode == 'zh' || locale.languageCode == 'en';

  @override
  Future<UiLocalizations> load(Locale locale) async =>
      SbrUiLocalizations();

  @override
  bool shouldReload(_SbrUiLocalizationsDelegate old) => false;
}
