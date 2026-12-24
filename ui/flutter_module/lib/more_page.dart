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

  Widget _buildThemeSettings(dynamic colors) {
    final settings = _themeSettings;
    if (settings == null) {
      return const Padding(padding: EdgeInsets.all(20), child: Column(children: [SkeletonText(width: 180), SizedBox(height: 12), SkeletonPill(width: 320, height: 52), SizedBox(height: 12), SkeletonPill(width: 320, height: 52)]));
    }
    Widget selectRow(String title, String key, Map<String, String> options) {
      final selected = settings[key] as String? ?? options.keys.first;
      final current = options.containsKey(selected) ? selected : options.keys.first;
      return EditorSelectRow(
        title: title,
        value: options[current]!,
        options: options.values.toList(),
        onChanged: (label) {
          final value = options.entries
              .firstWhere((e) => e.value == label)
              .key;
          unawaited(_SbrProxyPage(this)._updateThemeSetting(key, value));
        },
      );
    }

    Widget toggleRow(String title, String key, {String? subtitle}) {
      final value = settings[key] == true;
      void update(bool v) =>
          unawaited(_SbrProxyPage(this)._updateThemeSetting(key, v));
      return _PressRow(
        onTap: () => update(!value),
        child: ListRow(
          title: Text(title),
          subtitle: subtitle == null ? null : Text(subtitle),
          trailing: Switch(
            value: value,
            semanticLabel: title,
            onChanged: update,
          ),
        ),
      );
    }

    return ListView(
      padding: const EdgeInsets.all(16),
      children: [
        _backRow(colors),
        _groupTitle(colors, '外观'),
        _groupCard(
          rows: [
            selectRow('色彩风格', 'colorStyle', {
              'vivid': 'Vivid 鲜明',
              'tinted': 'Tinted 染色',
              'soft': 'Soft 柔和',
              'monochrome': 'Monochrome 单色',
            }),
            toggleRow('使用 Monet 取色', 'monet', subtitle: '按系统壁纸生成配色'),
            toggleRow('深色使用纯黑背景', 'pureBlack'),
          ],
        ),
        _groupTitle(colors, '主题色'),
        Card(
          inert: true,
          radius: 16,
          padding: EdgeInsets.zero,
          child: Padding(
            padding: const EdgeInsets.all(12),
            child: Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                for (var i = 0; i < 7; i++)
                  Chip(
                    label: ['Miuix 蓝', 'iOS 蓝', '紫', '绿', '橙', '红', '青'][i],
                    selected: settings['accentIndex'] == i,
                    onPressed: () => unawaited(
                      _SbrProxyPage(this)._updateThemeSetting('accentIndex', i),
                    ),
                  ),
              ],
            ),
          ),
        ),
        _groupTitle(colors, '渐变背景'),
        _groupCard(
          rows: [
            toggleRow('渐变底', 'gradientEnabled', subtitle: '页面背景使用渐变色'),
          ],
        ),
        Card(
          inert: true,
          radius: 16,
          padding: EdgeInsets.zero,
          child: Padding(
            padding: const EdgeInsets.all(12),
            child: Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                for (var i = 0; i < 7; i++)
                  Chip(
                    label: ['蓝', 'iOS 蓝', '紫', '绿', '橙', '红', '青'][i],
                    selected: settings['gradientIndex'] == i,
                    onPressed: () => unawaited(
                      _SbrProxyPage(this)._updateThemeSetting('gradientIndex', i),
                    ),
                  ),
              ],
            ),
          ),
        ),
        _groupTitle(colors, '玻璃栏'),
        _groupCard(
          rows: [
            toggleRow('模糊', 'blurEnabled', subtitle: '顶底栏背景模糊效果'),
            selectRow('顶栏样式', 'topBarStyle', {
              'liquid': '液态玻璃',
              'opaque': '不透明',
            }),
            selectRow('底栏样式', 'bottomBarStyle', {
              'liquid': '液态玻璃',
              'floating': '悬浮胶囊',
              'edge': '贴边栏',
            }),
          ],
        ),
        _groupTitle(colors, '开关与触觉反馈'),
        _groupCard(
          rows: [
            selectRow('开关样式', 'switchStyle', {
              'normal': '普通',
              'liquid': '液态玻璃',
            }),
            EditorSelectRow(
              title: '触觉反馈',
              value: const ['关闭', '标准', '强'][
                  (settings['haptic'] as int? ?? 1).clamp(0, 2).toInt()],
              options: const ['关闭', '标准', '强'],
              onChanged: (label) {
                final value = const ['关闭', '标准', '强'].indexOf(label);
                unawaited(
                  _SbrProxyPage(this)._updateThemeSetting('haptic', value),
                );
              },
            ),
          ],
        ),
      ],
    );
  }

  Future<void> _openMoreRoute(String route) async {
    if (_moreRoute == 'editor') _moreReturnRoute = 'editor';
    setState(() => _moreRoute = route);
    if (route == 'theme') {
      try {
        final settings = await _bridge.getThemeSettings();
        if (mounted && _moreRoute == route) {
          setState(() {
            _themeSettings = settings;
            _toolsThemeMode = settings['mode'] as String?;
          });
        }
      } catch (error) {
        if (mounted) setState(() => _error = error);
      }
    }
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

  Widget _buildMore(dynamic colors) {
    if (_moreRoute == 'theme') return _buildThemeSettings(colors);
    if (_moreRoute == 'traffic') {
      return _SbrDashboardPage(this)._buildTrafficPage(colors);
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
      }).toList()..sort((a, b) => b.createdAt.compareTo(a.createdAt));
      final networks =
          items.map((item) => item.network.toLowerCase()).toSet().toList()
            ..sort();
      return ListView(
        padding: const EdgeInsets.all(20),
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
          TextField(
            onChanged: (value) => setState(() => _connectionQuery = value),
            decoration: const InputDecoration(hintText: '搜索主机、出站、规则或应用'),
          ),
          const SizedBox(height: 8),
          EditorGroup(rows: [
            EditorSelectRow(
              title: '网络',
              value: _connectionNetwork == 'all' ||
                      !networks.contains(_connectionNetwork)
                  ? '全部网络'
                  : _connectionNetwork.toUpperCase(),
              options: [
                '全部网络',
                for (final network in networks) network.toUpperCase(),
              ],
              onChanged: (label) => setState(
                () => _connectionNetwork =
                    label == '全部网络' ? 'all' : label.toLowerCase(),
              ),
            ),
          ]),
          const SizedBox(height: 12),
          Text('活动连接（${filtered.length} / ${items.length}）'),
          if (_connections?.isLoading == true) const Text('正在更新连接…'),
          if (_connections != null && filtered.isEmpty) const SizedBox(height: 320, child: NullStatus(label: '暂无连接', description: '运行服务后连接会显示在这里', illustration: Illustration.search)),
          for (final item in filtered)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 5),
              child: ListRow(
                title: Text(
                  item.displayDestination.isEmpty
                      ? item.destination
                      : item.displayDestination,
                ),
                subtitle: Text(
                  [
                    item.network.toUpperCase(),
                    item.chain.isEmpty ? item.outbound : item.chain.join(' / '),
                    item.rule,
                    if (item.packageName.isNotEmpty) item.packageName,
                    '上行 ${_formatBytes(item.uploadTotal)} · 下行 ${_formatBytes(item.downloadTotal)}',
                  ].join(' · '),
                ),
                trailing: Text(
                  _formatBytes(item.uploadTotal + item.downloadTotal),
                ),
              ),
            ),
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
          TextField(
            onChanged: (value) => setState(() => _logQuery = value),
            decoration: const InputDecoration(hintText: '搜索日志内容或级别'),
          ),
          Row(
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
                child: Padding(
                  padding: const EdgeInsets.all(12),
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
                child: const Padding(
                  padding: EdgeInsets.all(12),
                  child: Text('清空'),
                ),
              ),
            ],
          ),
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
    final themeValue = switch (_toolsThemeMode) {
      'dark' => '深色',
      'light' => '浅色',
      _ => '跟随系统',
    };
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
              value: themeValue,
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
