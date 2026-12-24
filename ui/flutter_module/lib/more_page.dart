// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

// Tools-page values (theme mode, app version) loaded lazily once.
String? _toolsThemeMode;
String? _toolsAppVersion;
bool _toolsValuesLoading = false;

extension _SbrMorePage on _SbrHomePageState {
  // ---- rust-core Stash primitives on prism components ----
  Widget _groupTitle(dynamic colors, String label) => Padding(
    padding: const EdgeInsets.only(left: 4, top: 18, bottom: 6),
    child: Text(
      label,
      style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13),
    ),
  );

  Widget _hairline(double inset) => Padding(
    padding: EdgeInsets.only(left: inset),
    child: const Divider(height: 1),
  );

  /// Grouped form row: label left, value right-aligned, chevron.
  Widget _formRow(
    dynamic colors,
    String label,
    String value, {
    VoidCallback? onTap,
    Color? labelColor,
    bool chevron = true,
  }) {
    final row = ListRow(
      padding: const EdgeInsets.symmetric(horizontal: 16),
      minHeight: 48,
      minVerticalPadding: 12,
      title: Text(
        label,
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
        style: TextStyle(color: labelColor ?? colors.onSurface, fontSize: 16),
      ),
      trailing: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (value.isNotEmpty)
            Flexible(
              child: Text(
                value,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                textAlign: TextAlign.end,
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 16),
              ),
            ),
          if (chevron)
            Text(
              ' ›',
              style: TextStyle(color: const Color(0xFFC7C7CC), fontSize: 18),
            ),
        ],
      ),
    );
    return _PressRow(onTap: onTap, child: row);
  }

  /// Icon row: 30dp coloured squircle icon, label, right value.
  Widget _iconRow(
    dynamic colors,
    IconData icon,
    Color tint,
    String label, {
    String value = '',
    bool blueLabel = false,
    VoidCallback? onTap,
  }) {
    final row = ListRow(
      padding: const EdgeInsets.symmetric(horizontal: 16),
      minHeight: 52,
      minVerticalPadding: 11,
      leading: Container(
        width: 30,
        height: 30,
        decoration: BoxDecoration(
          color: tint,
          borderRadius: BorderRadius.circular(8),
        ),
        child: Icon(icon, color: material.Colors.white, size: 18),
      ),
      horizontalTitleGap: 12,
      title: Text(
        label,
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
        style: TextStyle(
          color: blueLabel ? colors.primary : colors.onSurface,
          fontSize: 16,
        ),
      ),
      trailing: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (value.isNotEmpty)
            Flexible(
              child: Text(
                value,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                textAlign: TextAlign.end,
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 16),
              ),
            ),
          Text(
            ' ›',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 18),
          ),
        ],
      ),
    );
    return _PressRow(onTap: onTap, child: row);
  }

  /// Grouped card built row by row from prism Cards: each row is a
  /// real press surface (ink highlight, 200ms fastOutSlowIn like
  /// FlClash/prism motion) with squircle corners only on the outer
  /// edges, hairlines between. No hand-drawn container/ink.
  Widget _groupCard({double hairlineInset = 16, required List<Widget> rows}) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        for (var i = 0; i < rows.length; i++) ...[
          if (i > 0)
            // Not a Card: its 40dp minimum would band the group.
            Builder(
              builder: (context) => Container(
                color: Theme.of(context).colorScheme.surfaceBright,
                child: _hairline(hairlineInset),
              ),
            ),
          Builder(
            builder: (context) {
              final row = rows[i];
              final onTap = row is _PressRow ? row.onTap : null;
              final child = row is _PressRow ? row.child : row;
              return Card(
                inert: onTap == null,
                onPressed: onTap,
                shape: AppShape.vertical(
                  top: i == 0 ? 16 : 0,
                  bottom: i == rows.length - 1 ? 16 : 0,
                ),
                padding: EdgeInsets.zero,
                child: child,
              );
            },
          ),
        ],
      ],
    );
  }

  Widget _backRow(dynamic colors, {VoidCallback? onTap}) => Align(
    alignment: Alignment.centerLeft,
    child: LiquidGlass(
      style: LiquidGlassStyle.pill(colors),
      child: GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap:
            onTap ??
            () => setState(() {
              _moreRoute = null;
              _selectedTab = _moreReturnTab;
              _moreReturnTab = 3;
            }),
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(
                material.Icons.chevron_left_rounded,
                size: 20,
                color: colors.onSurface,
              ),
              Text(
                _moreReturnTab == 0
                    ? '首页'
                    : _moreReturnTab == 1
                    ? '配置列表'
                    : '工具',
                style: TextStyle(color: colors.onSurface, fontSize: 15),
              ),
            ],
          ),
        ),
      ),
    ),
  );

  Future<void> _openMoreRoute(String route) async {
    if (_moreRoute == 'editor') _moreReturnRoute = 'editor';
    setState(() => _moreRoute = route);
    try {
      if (route == 'connections') {
        await _bridge.startConnections();
        final value = await _bridge.getConnectionsSnapshot();
        if (mounted && _moreRoute == route) {
          setState(() => _connections = value);
        }
      } else if (route == 'logs') {
        await _bridge.startLogs();
        final value = await _bridge.getLogsSnapshot();
        if (mounted && _moreRoute == route) {
          setState(() {
            _logs = value;
            _visibleLogs = value.logs;
            _logsPaused = false;
          });
        }
      }
    } catch (error) {
      if (mounted) setState(() => _error = error);
    }
  }

  Future<void> _stopMoreRoute(String route) async {
    if (route == 'connections') {
      await _bridge.stopConnections();
    } else if (route == 'logs') {
      await _bridge.stopLogs();
    }
  }

  void _syncToolsValues() {
    if (_toolsValuesLoading ||
        (_toolsThemeMode != null && _toolsAppVersion != null)) {
      return;
    }
    _toolsValuesLoading = true;
    scheduleMicrotask(() async {
      try {
        final settings = await _bridge.getThemeSettings();
        _toolsThemeMode = settings['mode'] as String? ?? 'system';
        _themeSettings ??= settings;
      } catch (_) {
        _toolsThemeMode = 'system';
      }
      try {
        final about = await _bridge.getAboutSnapshot();
        _toolsAppVersion = about['appVersion']?.toString() ?? '';
      } catch (_) {
        _toolsAppVersion = '';
      }
      _toolsValuesLoading = false;
      if (mounted) setState(() {});
    });
  }

  Widget _buildThemeColor(dynamic colors) {
    return ListView(
      padding: const EdgeInsets.all(16),
      children: [
        _backRow(colors),
        _groupTitle(colors, '主题色'),
        Card(
          inert: true,
          radius: 16,
          padding: EdgeInsets.zero,
          child: Padding(
            padding: const EdgeInsets.all(12),
            child: ValueListenableBuilder<int>(
              valueListenable: sbrAccentIndex,
              builder: (context, accent, _) => Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  for (var i = 0; i < sbrAccentNames.length; i++)
                    Chip(
                      label: sbrAccentNames[i],
                      selected: accent == i,
                      onPressed: () {
                        sbrAccentIndex.value = i;
                        unawaited(_bridge.updateThemeSettings({'accentIndex': i}));
                      },
                    ),
                ],
              ),
            ),
          ),
        ),
        _groupTitle(colors, '色彩风格'),
        Card(
          inert: true,
          radius: 16,
          padding: EdgeInsets.zero,
          child: Padding(
            padding: const EdgeInsets.all(12),
            child: ValueListenableBuilder<ColorStyle>(
              valueListenable: sbrColorStyle,
              builder: (context, style, _) => Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  for (final (value, label) in sbrColorStyles)
                    Chip(
                      label: label,
                      selected: style == value,
                      onPressed: () {
                        sbrColorStyle.value = value;
                        unawaited(_bridge
                            .updateThemeSettings({'colorStyle': value.name}));
                      },
                    ),
                ],
              ),
            ),
          ),
        ),
      ],
    );
  }

  Widget _buildMore(dynamic colors) {
    if (_moreRoute == 'theme') return _buildThemeColor(colors);
    if (_moreRoute == 'traffic') {
      return _SbrDashboardPage(this)._buildTrafficPage(colors);
    }
    if (_moreRoute == 'memory') {
      return _SbrDashboardPage(this)._buildMemoryPage(colors);
    }
    if (_moreRoute == 'editor') return _buildEditorHub(colors);
    if (_moreRoute == 'settings') {
      return SystemSettingsPage(
        key: const ValueKey('system-settings'),
        bridge: _bridge,
        onBack: () => setState(() => _moreRoute = null),
      );
    }
    if (const {
      'backup',
      'remote',
      'diagnostics',
      'tailscale',
      'warp',
      'about',
    }.contains(_moreRoute)) {
      final profileId = _snapshot?.profiles.selectedProfileId ?? -1;
      if (const {'backup', 'tailscale', 'warp'}.contains(_moreRoute) &&
          profileId <= 0) {
        return ListView(
          padding: const EdgeInsets.all(20),
          children: [
            _backRow(colors),
            const SizedBox(height: 12),
            _emptyPanel('请先创建并选择一个配置。', colors),
          ],
        );
      }
      final profileName =
          _snapshot?.profiles.profiles
              .where((profile) => profile.id == profileId)
              .map((profile) => profile.name)
              .firstOrNull ??
          '配置';
      return ToolDetailPage(
        key: ValueKey('tool-$_moreRoute-$profileId'),
        route: _moreRoute!,
        bridge: _bridge,
        profileId: profileId,
        profileName: profileName,
        remoteSnapshot: _remoteSnapshot,
        stunSnapshot: _stunSnapshot,
        tailscaleRuntime: _tailscaleRuntime,
        onBack: () => setState(() => _moreRoute = null),
        onChanged: () => unawaited(_SbrProfileDomain(this)._refreshProfiles()),
      );
    }
    if (_moreRoute == 'providers' ||
        _moreRoute == 'rulesets' ||
        _moreRoute == 'nodes' ||
        _moreRoute == 'groups') {
      final profileId = _snapshot?.profiles.selectedProfileId ?? -1;
      if (profileId <= 0) {
        return ListView(
          padding: const EdgeInsets.all(20),
          children: [
            _backRow(colors),
            const SizedBox(height: 12),
            _emptyPanel('请先创建并选择一个配置。', colors),
          ],
        );
      }
      if (_moreRoute == 'groups') {
        return GroupManagementPage(
          key: ValueKey('groups-$profileId'),
          bridge: _bridge,
          profileId: profileId,
          onBack: () => setState(() {
              _moreRoute = _moreReturnRoute;
              _moreReturnRoute = null;
              if (_moreRoute == null) {
                _selectedTab = _moreReturnTab;
                _moreReturnTab = 3;
              }
            }),
        );
      }
      if (_moreRoute == 'nodes') {
        return NodeManagementPage(
          key: ValueKey('nodes-$profileId'),
          bridge: _bridge,
          profileId: profileId,
          onBack: () => setState(() {
              _moreRoute = _moreReturnRoute;
              _moreReturnRoute = null;
              if (_moreRoute == null) {
                _selectedTab = _moreReturnTab;
                _moreReturnTab = 3;
              }
            }),
        );
      }
      if (_moreRoute == 'providers') {
        return ProviderManagementPage(
          key: ValueKey('providers-$profileId'),
          bridge: _bridge,
          profileId: profileId,
          onBack: () => setState(() {
              _moreRoute = _moreReturnRoute;
              _moreReturnRoute = null;
              if (_moreRoute == null) {
                _selectedTab = _moreReturnTab;
                _moreReturnTab = 3;
              }
            }),
        );
      }
      return RuleSetsManagementPage(
        key: ValueKey('rulesets-$profileId'),
        bridge: _bridge,
        profileId: profileId,
        onBack: () => setState(() {
              _moreRoute = _moreReturnRoute;
              _moreReturnRoute = null;
              if (_moreRoute == null) {
                _selectedTab = _moreReturnTab;
                _moreReturnTab = 3;
              }
            }),
      );
    }
    if (_moreRoute == 'connections') {
      final items = _connections?.connections ?? const <SbrConnectionSummary>[];
      final filtered = items.where((item) {
        final query = _connectionQuery.trim().toLowerCase();
        final matches =
            query.isEmpty ||
            item.displayDestination.toLowerCase().contains(query) ||
            item.destination.toLowerCase().contains(query) ||
            item.outbound.toLowerCase().contains(query) ||
            item.rule.toLowerCase().contains(query) ||
            item.packageName.toLowerCase().contains(query) ||
            item.chain.any((part) => part.toLowerCase().contains(query));
        return matches &&
            (_connectionNetwork == 'all' ||
                item.network.toLowerCase() == _connectionNetwork);
      }).toList()
        ..sort(
          (a, b) => _connectionSortDesc
              ? b.createdAt.compareTo(a.createdAt)
              : a.createdAt.compareTo(b.createdAt),
        );
      final networks =
          items.map((item) => item.network.toLowerCase()).toSet().toList()
            ..sort();
      DateTime createdOf(SbrConnectionSummary item) =>
          DateTime.fromMillisecondsSinceEpoch(
            item.createdAt < 100000000000
                ? item.createdAt * 1000
                : item.createdAt,
          );
      String two(int v) => v.toString().padLeft(2, '0');
      String durationOf(SbrConnectionSummary item) {
        final seconds = DateTime.now()
            .difference(createdOf(item))
            .inSeconds
            .clamp(0, 1 << 31);
        final m = seconds ~/ 60;
        return m >= 60
            ? '${m ~/ 60}:${two(m % 60)}:${two(seconds % 60)}'
            : '$m:${two(seconds % 60)}';
      }

      // Fig2 grouping: one header per minute, rows in one rounded card.
      final groups = <String, List<SbrConnectionSummary>>{};
      for (final item in filtered) {
        final t = createdOf(item);
        groups
            .putIfAbsent('${two(t.hour)}:${two(t.minute)}', () => [])
            .add(item);
      }
      Widget filterChip(
        String label,
        VoidCallback onTap, {
        bool accent = false,
      }) {
        return GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: onTap,
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 9),
            decoration: BoxDecoration(
              color: colors.surfaceBright,
              borderRadius: BorderRadius.circular(999),
            ),
            child: Text(
              label,
              style: TextStyle(
                color: accent ? colors.primary : colors.onSurface,
                fontSize: 14,
                fontWeight: FontWeight.w600,
              ),
            ),
          ),
        );
      }

      return ListView(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
        children: [
          Row(
            children: [
              _backRow(
                colors,
                onTap: () {
                  unawaited(_stopMoreRoute('connections'));
                  setState(() {
                    _moreRoute = null;
                    _selectedTab = _moreReturnTab;
                    _moreReturnTab = 3;
                  });
                },
              ),
              const SizedBox(width: 12),
              Text(
                '连接',
                style: TextStyle(
                  color: colors.onSurface,
                  fontSize: 20,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ],
          ),
          const SizedBox(height: 14),
          SearchField(
            fill: colors.surfaceBright,
            onChanged: (value) => setState(() => _connectionQuery = value),
            hintText: '搜索主机、出站、规则或应用',
          ),
          const SizedBox(height: 12),
          Row(
            children: [
              filterChip('活动 ${filtered.length}', () {}, accent: true),
              const SizedBox(width: 10),
              filterChip(
                _connectionNetwork == 'all'
                    ? '全部网络'
                    : _connectionNetwork.toUpperCase(),
                () {
                  final options = ['all', ...networks];
                  final next =
                      options[(options.indexOf(_connectionNetwork) + 1) %
                          options.length];
                  setState(() => _connectionNetwork = next);
                },
              ),
              const SizedBox(width: 10),
              filterChip(
                _connectionSortDesc ? '时间 ↓' : '时间 ↑',
                () =>
                    setState(() => _connectionSortDesc = !_connectionSortDesc),
              ),
            ],
          ),
          if (_connections?.isLoading == true) ...[
            const SizedBox(height: 12),
            Text(
              '正在更新连接…',
              style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
            ),
          ],
          if (_connections != null && filtered.isEmpty)
            const SizedBox(
              height: 320,
              child: NullStatus(
                label: '暂无连接',
                description: '运行服务后连接会显示在这里',
                illustration: Illustration.search,
              ),
            ),
          for (final entry in groups.entries) ...[
            Padding(
              padding: const EdgeInsets.fromLTRB(4, 18, 4, 8),
              child: Text(
                '${entry.key}  ${entry.value.length}',
                style: TextStyle(
                  color: colors.onSurfaceVariant,
                  fontSize: 13,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ),
            Card(
              inert: true,
              radius: 20,
              padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4),
              child: Column(
                children: [
                  for (var i = 0; i < entry.value.length; i++) ...[
                    if (i > 0)
                      const Padding(
                        padding: EdgeInsets.only(left: 58),
                        child: Divider(height: 1),
                      ),
                    Padding(
                      padding: const EdgeInsets.symmetric(vertical: 12),
                      child: Row(
                        children: [
                          _appIconTile(
                            colors,
                            entry.value[i].packageName,
                            fallbackLetter: entry.value[i].packageName.isEmpty
                                ? 'C'
                                : entry.value[i].packageName
                                      .split('.')
                                      .last
                                      .characters
                                      .first
                                      .toUpperCase(),
                          ),
                          const SizedBox(width: 14),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  entry.value[i].displayDestination.isEmpty
                                      ? entry.value[i].destination
                                      : entry.value[i].displayDestination,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(
                                    color: colors.onSurface,
                                    fontSize: 16,
                                    fontWeight: FontWeight.w600,
                                  ),
                                ),
                                const SizedBox(height: 6),
                                Wrap(
                                  spacing: 6,
                                  runSpacing: 4,
                                  children: [
                                    _metaChip(
                                      colors,
                                      entry.value[i].outbound.isEmpty
                                          ? 'DIRECT'
                                          : entry.value[i].outbound,
                                      accent: true,
                                    ),
                                    _metaChip(
                                      colors,
                                      entry.value[i].network.toUpperCase(),
                                    ),
                                    _metaChip(
                                      colors,
                                      durationOf(entry.value[i]),
                                    ),
                                  ],
                                ),
                              ],
                            ),
                          ),
                          const SizedBox(width: 10),
                          Column(
                            crossAxisAlignment: CrossAxisAlignment.end,
                            children: [
                              Text(
                                _formatRate(
                                  _connectionRates[entry.value[i].id] ?? 0,
                                ),
                                style: TextStyle(
                                  color: colors.onSurface,
                                  fontSize: 14,
                                  fontWeight: FontWeight.w700,
                                ),
                              ),
                              const SizedBox(height: 4),
                              Text(
                                _formatBytes(
                                  entry.value[i].uploadTotal +
                                      entry.value[i].downloadTotal,
                                ),
                                style: TextStyle(
                                  color: colors.onSurfaceVariant,
                                  fontSize: 12,
                                ),
                              ),
                              Text(
                                '↑${_formatBytes(entry.value[i].uploadTotal)} ↓${_formatBytes(entry.value[i].downloadTotal)}',
                                style: TextStyle(
                                  color: colors.onSurfaceVariant,
                                  fontSize: 11,
                                ),
                              ),
                            ],
                          ),
                        ],
                      ),
                    ),
                  ],
                ],
              ),
            ),
          ],
        ],
      );
    }
    if (_moreRoute == 'logs') {
      final query = _logQuery.trim().toLowerCase();
      final filtered = _visibleLogs
          .where((item) {
            final matches =
                query.isEmpty ||
                item.message.toLowerCase().contains(query) ||
                item.level.toLowerCase().contains(query);
            return matches &&
                (_logLevel == 'all' || item.level.toLowerCase() == _logLevel);
          })
          .toList()
          .reversed
          .toList();
      return ListView(
        padding: const EdgeInsets.all(20),
        children: [
          _backRow(
            colors,
            onTap: () {
              unawaited(_stopMoreRoute('logs'));
              setState(() {
                _moreRoute = null;
                _selectedTab = _moreReturnTab;
                _moreReturnTab = 3;
              });
            },
          ),
          SearchField(
            fill: colors.surfaceBright,
            onChanged: (value) => setState(() => _logQuery = value),
            hintText: '搜索日志内容或级别',
          ),
          const SizedBox(height: 12),
          Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              Expanded(
                child: EditorGroup(rows: [
                  EditorSelectRow(
                    title: '级别',
                    value: const {
                      'all': '全部级别',
                      'trace': 'Trace',
                      'debug': 'Debug',
                      'info': 'Info',
                      'warn': 'Warn',
                      'error': 'Error',
                      'fatal': 'Fatal',
                      'panic': 'Panic',
                    }[_logLevel]!,
                    options: const [
                      '全部级别',
                      'Trace',
                      'Debug',
                      'Info',
                      'Warn',
                      'Error',
                      'Fatal',
                      'Panic',
                    ],
                    onChanged: (label) => setState(
                      () => _logLevel = const {
                        '全部级别': 'all',
                        'Trace': 'trace',
                        'Debug': 'debug',
                        'Info': 'info',
                        'Warn': 'warn',
                        'Error': 'error',
                        'Fatal': 'fatal',
                        'Panic': 'panic',
                      }[label]!,
                    ),
                  ),
                ]),
              ),
              GestureDetector(
                onTap: () => setState(() {
                  _logsPaused = !_logsPaused;
                  if (!_logsPaused) _visibleLogs = _logs?.logs ?? const [];
                }),
                child: Container(
                  margin: const EdgeInsets.only(left: 8),
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                  decoration: BoxDecoration(
                    color: colors.surfaceBright,
                    borderRadius: BorderRadius.circular(999),
                  ),
                  child: Text(_logsPaused ? '继续' : '暂停'),
                ),
              ),
              GestureDetector(
                onTap: () async {
                  try {
                    await _bridge.clearLogs();
                    if (mounted) {
                      setState(() {
                        _visibleLogs = const [];
                        _logs = null;
                      });
                    }
                    final fresh = await _bridge.getLogsSnapshot();
                    if (mounted) {
                      setState(() {
                        _logs = fresh;
                        _visibleLogs = fresh.logs;
                      });
                    }
                  } catch (error) {
                    if (mounted) setState(() => _error = error);
                  }
                },
                child: Container(
                  margin: const EdgeInsets.only(left: 8),
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                  decoration: BoxDecoration(
                    color: colors.surfaceBright,
                    borderRadius: BorderRadius.circular(999),
                  ),
                  child: const Text('清空'),
                ),
              ),
            ],
          ),
          const SizedBox(height: 12),
          Text(
            '日志（${filtered.length}）${_logs?.defaultLevel == null ? '' : ' · 配置级别 ${_logs!.defaultLevel}'}',
          ),
          Wrap(spacing: 16, children: [
            for (final action in ['复制', '分享', '保存', '崩溃报告'])
              GestureDetector(
                onTap: () async {
                  final text = filtered.reversed
                      .map((e) => '[${e.level}] ${e.message}')
                      .join('\n');
                  if (action == '复制') {
                    await Clipboard.setData(ClipboardData(text: text));
                    if (mounted) BannerHost.maybeOf(context)?.show('日志已复制', level: BannerLevel.success);
                  } else if (action == '分享') {
                    await const MethodChannel('sbr/navigation')
                        .invokeMethod('shareText', {'text': text});
                  } else if (action == '保存') {
                    await const MethodChannel('sbr/navigation').invokeMethod(
                        'saveText', {'text': text, 'name': 'sbr-log.txt'});
                  } else {
                    final reports = await _bridge.crashReports();
                    if (!mounted) return;
                    await showFullScreenEditor<void>(
                      context: context,
                      child: AlertDialog(
                        title: '崩溃报告',
                        child: Text(reports.isEmpty
                            ? '暂无崩溃报告'
                            : reports
                                .map((r) => '${r['name']}\n${r['text']}')
                                .join('\n\n')),
                        actions: [
                          FilledButton(
                            onPressed: () => Navigator.of(context).pop(),
                            child: const Text('关闭'),
                          ),
                        ],
                      ),
                    );
                  }
                },
                child: Padding(
                  padding: const EdgeInsets.symmetric(vertical: 10),
                  child: Text(action,
                      style: TextStyle(color: colors.primary, fontSize: 15)),
                ),
              ),
          ]),
          if (_logs == null) const Column(children: [SkeletonText(width: 160), SizedBox(height: 12), SkeletonPill(width: 320, height: 44)]),
          if (_logs != null && filtered.isEmpty) const SizedBox(height: 320, child: NullStatus(label: '暂无日志', description: '调整级别或搜索词', illustration: Illustration.search)),
          for (final item in filtered)
            ListRow(
              title: Text(
                '${item.level} · ${DateTime.fromMillisecondsSinceEpoch(item.receivedAt).toLocal().toIso8601String().substring(11, 19)}',
              ),
              subtitle: Text(item.message),
            ),
        ],
      );
    }
    // rust-core ToolsPage: 工具组 + 通用组. 可视化编辑器 is the one
    // extra row: in rust-core it hangs off the profile page, and
    // without it 策略组/规则集/DNS规则/入站 would lose their entry.
    _syncToolsValues();
    _SbrDashboardPage(this)._syncModes(
      _snapshot?.profiles.profiles
          .where((p) => p.id == _snapshot?.profiles.selectedProfileId)
          .firstOrNull,
    );
    return ListView(
      key: const PageStorageKey('more'),
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 28),
      children: [
        Text(
          '工具',
          style: TextStyle(
            color: colors.onSurface,
            fontSize: 34,
            fontWeight: FontWeight.w700,
          ),
        ),
        _groupTitle(colors, '工具'),
        _groupCard(
          hairlineInset: 58,
          rows: [
            _iconRow(
              colors,
              material.Icons.list_rounded,
              const Color(0xFF8E2FB8),
              'Tailscale',
              onTap: () => unawaited(_openMoreRoute('tailscale')),
            ),
            _iconRow(
              colors,
              material.Icons.location_on_rounded,
              const Color(0xFF007A75),
              'WARP',
              onTap: () => unawaited(_openMoreRoute('warp')),
            ),
            _iconRow(
              colors,
              material.Icons.info_rounded,
              const Color(0xFFB25E00),
              '诊断',
              onTap: () => unawaited(_openMoreRoute('diagnostics')),
            ),
            _iconRow(
              colors,
              material.Icons.monitor_rounded,
              const Color(0xFF0066CC),
              '远程控制',
              onTap: () => unawaited(_openMoreRoute('remote')),
            ),
            _iconRow(
              colors,
              material.Icons.backup_rounded,
              const Color(0xFF1E7A34),
              '备份与恢复',
              onTap: () => unawaited(_openMoreRoute('backup')),
            ),
          ],
        ),
        _groupTitle(colors, '通用'),
        _groupCard(
          hairlineInset: 58,
          rows: [
            _iconRow(
              colors,
              material.Icons.palette_rounded,
              const Color(0xFF8E2FB8),
              '主题',
              value: sbrAccentNames[sbrAccentIndex.value.clamp(0, 6)],
              onTap: () => unawaited(_openMoreRoute('theme')),
            ),
            _iconRow(
              colors,
              material.Icons.settings_rounded,
              const Color(0xFF636366),
              '设置',
              onTap: () => unawaited(_openMoreRoute('settings')),
            ),
            _iconRow(
              colors,
              material.Icons.info_rounded,
              const Color(0xFF0066CC),
              '关于',
              value: _toolsAppVersion ?? '',
              onTap: () => unawaited(_openMoreRoute('about')),
            ),
          ],
        ),
      ],
    );
  }

  // rust-core EditorPage hub: every visual-editor entry with its
  // real count from the selected profile document.
  Widget _buildEditorHub(dynamic colors) {
    _SbrDashboardPage(this)._syncModes(
      _snapshot?.profiles.profiles
          .where((p) => p.id == _snapshot?.profiles.selectedProfileId)
          .firstOrNull,
    );
    final stats = _homeStats;
    String count(String key) => '${stats[key] ?? '—'}';
    final profile = _snapshot?.profiles.profiles
        .where((p) => p.id == _snapshot?.profiles.selectedProfileId)
        .firstOrNull;
    const advancedEntries = [
      ('endpoints', '端点', material.Icons.hub_rounded),
      ('http_clients', 'HTTP 客户端', material.Icons.http_rounded),
      ('ntp', 'NTP', material.Icons.schedule_rounded),
      ('certificate', '证书', material.Icons.verified_user_rounded),
      ('certificate_providers', '证书提供商', material.Icons.workspace_premium_rounded),
      ('services', '服务', material.Icons.dns_rounded),
      ('network_namespaces', '网络命名空间', material.Icons.account_tree_rounded),
    ];
    return CustomScrollView(
      key: const PageStorageKey('editor-hub'),
      slivers: [
        SliverPadding(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 0),
          sliver: SliverList.list(children: [
        _backRow(colors),
        _groupTitle(colors, '通用'),
        _groupCard(
          hairlineInset: 58,
          rows: [
            _iconRow(
              colors,
              material.Icons.tune_rounded,
              const Color(0xFF636366),
              '通用',
              onTap: profile == null
                  ? null
                  : () => unawaited(
                      _SbrProfileDomain(this)._openGeneralEditor(profile),
                    ),
            ),
            _iconRow(
              colors,
              material.Icons.location_on_rounded,
              const Color(0xFF0066CC),
              'DNS',
              value: '${count('dnsServers')} 服务器 · ${count('dnsRules')} 规则',
              onTap: () => unawaited(_SbrProfileDomain(this)._openDnsEditor()),
            ),
          ],
        ),
        Padding(
          padding: const EdgeInsets.only(left: 4, top: 6),
          child: Text(
            '日志级别和 DNS 设置。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13),
          ),
        ),
        _groupTitle(colors, '代理'),
        _groupCard(
          hairlineInset: 58,
          rows: [
            _iconRow(
              colors,
              material.Icons.list_rounded,
              const Color(0xFF0066CC),
              '本地代理',
              value: count('localNodes'),
              onTap: () => unawaited(_openMoreRoute('nodes')),
            ),
            _iconRow(
              colors,
              material.Icons.layers_rounded,
              const Color(0xFF007A75),
              '策略组',
              value: count('groups'),
              onTap: () => unawaited(_openMoreRoute('groups')),
            ),
            _iconRow(
              colors,
              material.Icons.download_rounded,
              const Color(0xFF007A75),
              '代理集',
              value: count('providers'),
              onTap: () => unawaited(_openMoreRoute('providers')),
            ),
          ],
        ),
        Padding(
          padding: const EdgeInsets.only(left: 4, top: 6),
          child: Text(
            '策略组与代理集。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13),
          ),
        ),
        _groupTitle(colors, '规则'),
        _groupCard(
          hairlineInset: 58,
          rows: [
            _iconRow(
              colors,
              material.Icons.task_alt_rounded,
              const Color(0xFF8E2FB8),
              '规则',
              value: count('rules'),
              onTap: () =>
                  unawaited(_SbrProfileDomain(this)._openRouteRulesEditor()),
            ),
            _iconRow(
              colors,
              material.Icons.description_rounded,
              const Color(0xFF8E2FB8),
              '规则集',
              value: count('ruleSets'),
              onTap: () => unawaited(_openMoreRoute('rulesets')),
            ),
          ],
        ),
        Padding(
          padding: const EdgeInsets.only(left: 4, top: 6),
          child: Text(
            '路由规则与规则集。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13),
          ),
        ),
        _groupTitle(colors, '入站'),
        _groupCard(
          hairlineInset: 58,
          rows: [
            _iconRow(
              colors,
              material.Icons.download_rounded,
              const Color(0xFF0066CC),
              '入站',
              value: count('inbounds'),
              onTap: () =>
                  unawaited(_SbrProfileDomain(this)._openInboundsEditor()),
            ),
          ],
        ),
        Padding(
          padding: const EdgeInsets.only(left: 4, top: 6),
          child: Text(
            '入站接收本机或局域网连接，如 TUN、混合端口、SOCKS、HTTP。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13),
          ),
        ),
          ]),
        ),
        SliverPadding(
          padding: const EdgeInsets.fromLTRB(16, 0, 16, 28),
          sliver: SliverCollapsibleGroups(
            initiallyExpanded: true,
            groups: const [
              CollapsibleGroup(key: 'advanced', label: '高级', itemCount: 7),
            ],
            itemBuilder: (context, group, index) {
              final entry = advancedEntries[index];
              return _iconRow(
                colors,
                entry.$3,
                const Color(0xFF636366),
                entry.$2,
                value: count(entry.$1),
                onTap: () => unawaited(
                  _SbrProfileDomain(this)._openSectionEditor(entry.$1),
                ),
              );
            },
          ),
        ),
      ],
    );
  }

  Widget _emptyPanel(String message, dynamic colors) => Card(
    inert: true,
    radius: 16,
    padding: const EdgeInsets.all(18),
    child: Text(message, style: TextStyle(color: colors.onSurfaceVariant)),
  );

}

/// Marks a grouped row's press action; _groupCard turns it into a
/// prism Card press surface with the right outer corners.
class _PressRow extends StatelessWidget {
  const _PressRow({required this.onTap, required this.child});
  final VoidCallback? onTap;
  final Widget child;
  @override
  Widget build(BuildContext context) => child;
}
