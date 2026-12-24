// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

// URL-test busy state lives outside _SbrHomePageState (main.dart is not
// part of this change); entries are cleared when each probe finishes.
final Set<String> _urlTestingGroups = <String>{};
bool _providerTab = false;
SbrProvidersSnapshot? _providersSnapshot;
bool _providersLoading = false;
Object? _providersError;
int? _providersProfileId;
final Set<String> _providerBusy = <String>{};
final Set<String> _expandedProviders = <String>{};

extension _SbrProxyPage on _SbrHomePageState {
  Future<void> _urlTestGroup(SbrProxyGroup group) async {
    if (_urlTestingGroups.contains(group.tag)) return;
    setState(() {
      _urlTestingGroups.add(group.tag);
      _error = null;
    });
    try {
      await _bridge.urlTestGroup(group.tag);
    } catch (error) {
      if (mounted) setState(() => _error = error);
    } finally {
      _urlTestingGroups.remove(group.tag);
      if (mounted) setState(() {});
    }
  }

  Future<void> _selectProxyNode(SbrProxyGroup group, SbrGroupItem item) async {
    if (!group.selectable ||
        item.tag == group.selected ||
        _selectingNode != null)
      return;
    final selectionKey = '${group.tag}::${item.tag}';
    setState(() {
      _selectingNode = selectionKey;
      _error = null;
    });
    try {
      await _bridge.selectOutbound(group.tag, item.tag);
    } catch (error) {
      if (mounted) setState(() => _error = error);
    } finally {
      if (mounted && _selectingNode == selectionKey) {
        setState(() => _selectingNode = null);
      }
    }
  }

  // Stopped service: set a config group's default member by writing
  // the profile document back under its revision guard.
  Future<void> _setGroupDefault(String groupTag, String member) async {
    final profileId = _snapshot?.profiles.selectedProfileId ?? -1;
    final content = _configDocumentContent;
    final revision = _configDocumentRevision;
    if (profileId <= 0 || content == null || revision == null) return;
    try {
      final root = jsonDecode(content);
      if (root is! Map) return;
      final outbounds = root['outbounds'];
      if (outbounds is List) {
        for (final item in outbounds) {
          if (item is Map && item['tag'] == groupTag) {
            item['default'] = member;
          }
        }
      }
      await _bridge.saveProfileContent(
        id: profileId,
        content: const JsonEncoder.withIndent('  ').convert(root),
        revision: revision,
      );
      _modeProfileId = null;
      if (mounted) setState(() {});
    } catch (error) {
      if (mounted) setState(() => _error = error);
    }
  }

  void _syncProviders(int profileId) {
    if (_providersLoading || _providersProfileId == profileId) return;
    _providersProfileId = profileId;
    _providersLoading = true;
    scheduleMicrotask(() async {
      try {
        final snapshot = await _bridge.getProvidersSnapshot(profileId);
        if (mounted) {
          setState(() {
            _providersSnapshot = snapshot;
            _providersError = null;
          });
        }
      } catch (error) {
        if (mounted) setState(() => _providersError = error);
      } finally {
        _providersLoading = false;
        if (mounted) setState(() {});
      }
    });
  }

  Future<void> _refreshProvider(int profileId, String tag) async {
    if (_providerBusy.contains(tag)) return;
    setState(() => _providerBusy.add(tag));
    try {
      await _bridge.updateProvider(profileId: profileId, tag: tag);
      _providersProfileId = null;
      _syncProviders(profileId);
    } catch (error) {
      if (mounted) setState(() => _error = error);
    } finally {
      _providerBusy.remove(tag);
      if (mounted) setState(() {});
    }
  }

  String _providerSubtitle(SbrProviderSummary provider) {
    final parts = <String>[];
    if (provider.nodeCount >= 0) parts.add('${provider.nodeCount} 节点');
    if (provider.total > 0) {
      parts.add(
        '↑${_formatBytes(provider.upload)} ↓${_formatBytes(provider.download)} / ${_formatBytes(provider.total)}',
      );
    }
    if (provider.expire > 0) {
      final date = DateTime.fromMillisecondsSinceEpoch(provider.expire * 1000);
      parts.add(
        '到期 ${date.year}-${date.month.toString().padLeft(2, '0')}-${date.day.toString().padLeft(2, '0')}',
      );
    }
    return parts.isEmpty ? provider.type : parts.join(' · ');
  }

  Widget _delayChip(dynamic colors, int delay) {
    final color = delay < 200
        ? const Color(0xFF1E7A34)
        : delay < 500
        ? const Color(0xFFB25E00)
        : const Color(0xFFD70015);
    return TonalChip(
      label: '${delay}ms',
      color: color.withValues(alpha: .15),
      foregroundColor: color,
    );
  }

  Widget _buildProxyGroups(dynamic colors, SbrHomeSnapshot? snapshot) {
    final groups = snapshot?.groups.groups ?? const <SbrProxyGroup>[];
    final running = snapshot?.runtimeStatus == 'Started';
    final starting = snapshot?.runtimeStatus == 'Starting';
    final profileId = snapshot?.profiles.selectedProfileId ?? -1;
    _SbrDashboardPage(this)._syncModes(
      snapshot?.profiles.profiles.where((p) => p.id == profileId).firstOrNull,
    );
    if (_providerTab && profileId > 0) _syncProviders(profileId);

    // One grouped card from prism row Cards (press ink per row).
    Widget groupedCard(List<Widget> rows) =>
        _SbrMorePage(this)._groupCard(hairlineInset: 32, rows: rows);

    Widget nodeRow({
      required String title,
      required String subtitle,
      required bool selected,
      required Widget trailing,
      VoidCallback? onTap,
    }) {
      // FlClash hierarchy adapted to blue-mint: node rows are
      // inset light blocks inside the near-white group card;
      // the selected block takes the theme colour tint + ring.
      return _PressRow(
        onTap: onTap,
        child: Container(
          margin: const EdgeInsets.fromLTRB(12, 4, 12, 4),
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
          decoration: BoxDecoration(
            color: selected
                ? colors.primaryContainer
                : colors.surfaceContainer,
            borderRadius: BorderRadius.circular(12),
            border: selected
                ? Border.all(
                    color: colors.primary.withValues(alpha: 0.55),
                  )
                : null,
          ),
          child: Row(
            children: [
              SizedBox(
                width: 20,
                child: selected
                    ? Text(
                        '✓',
                        style: TextStyle(
                          color: colors.primary,
                          fontSize: 15,
                          fontWeight: FontWeight.w700,
                        ),
                      )
                    : null,
              ),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      title,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        color: selected
                            ? colors.onPrimaryContainer
                            : colors.onSurface,
                        fontSize: 15,
                        fontWeight:
                            selected ? FontWeight.w600 : FontWeight.normal,
                      ),
                    ),
                    if (subtitle.isNotEmpty)
                      Text(
                        subtitle,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          color: colors.onSurfaceVariant,
                          fontSize: 12,
                        ),
                      ),
                  ],
                ),
              ),
              const SizedBox(width: 8),
              trailing,
            ],
          ),
        ),
      );
    }

    Widget groupHeader({
      required String title,
      required String subtitle,
      required VoidCallback onToggle,
      required VoidCallback onEdit,
      String? actionLabel,
      VoidCallback? onAction,
      bool actionBusy = false,
    }) {
      return _PressRow(
        onTap: onToggle,
        child: Padding(
          padding: const EdgeInsets.fromLTRB(16, 6, 8, 6),
          child: Row(
            children: [
              Expanded(
                child: Padding(
                  padding: const EdgeInsets.symmetric(vertical: 7),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        title,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(color: colors.onSurface, fontSize: 16),
                      ),
                      Text(
                        subtitle,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          color: colors.onSurfaceVariant,
                          fontSize: 13,
                        ),
                      ),
                    ],
                  ),
                ),
              ),
              if (actionLabel != null)
                TextButton(
                  onPressed: actionBusy ? null : onAction,
                  child: Text(actionBusy ? '测速中…' : actionLabel),
                ),
              TextButton(
                onPressed: onEdit,
                child: const Text('⋯', style: TextStyle(fontSize: 18)),
              ),
            ],
          ),
        ),
      );
    }

    void openGroupsEditor() {
      _moreReturnTab = 2;
      setState(() => _selectedTab = 3);
      unawaited(_SbrMorePage(this)._openMoreRoute('groups'));
    }

    void openProvidersEditor() {
      _moreReturnTab = 2;
      setState(() => _selectedTab = 3);
      unawaited(_SbrMorePage(this)._openMoreRoute('providers'));
    }

    final children = <Widget>[
      Text(
        '代理',
        style: TextStyle(
          color: colors.onSurface,
          fontSize: 34,
          fontWeight: FontWeight.w700,
        ),
      ),
      const SizedBox(height: 10),
      SegmentedControl<bool>(
        segments: const [(false, '代理'), (true, '提供商')],
        value: _providerTab,
        onChanged: (value) => setState(() => _providerTab = value),
      ),
      const SizedBox(height: 12),
    ];

    if (!_providerTab) {
      if ((running || starting) && groups.isEmpty) {
        children.add(
          _SbrDashboardPage(this)._card(
            colors,
            Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  snapshot?.groups.isLoading == true || starting
                      ? '正在加载代理组…'
                      : '服务运行中，但未收到代理组',
                  style: TextStyle(color: colors.onSurface, fontSize: 16),
                ),
                Padding(
                  padding: const EdgeInsets.only(top: 6),
                  child: Text(
                    snapshot?.groups.isLoading == true || starting
                        ? '内核启动后自动显示'
                        : '内核连接可能已断开，可重试；仍无结果请重启服务或查看日志',
                    style: TextStyle(
                      color: colors.onSurfaceVariant,
                      fontSize: 13,
                    ),
                  ),
                ),
                const SizedBox(height: 10),
                ElasticPress(
                  child: Card(
                    onPressed: _connect,
                    radius: 999,
                    padding: const EdgeInsets.symmetric(
                      horizontal: 14,
                      vertical: 8,
                    ),
                    child: Text(
                      '重试',
                      style: TextStyle(color: colors.onSurface),
                    ),
                  ),
                ),
              ],
            ),
            padding: const EdgeInsets.all(16),
          ),
        );
      } else if (groups.isNotEmpty) {
        for (final group in groups) {
          final expanded = _expandedGroups.contains(group.tag);
          final testing = _urlTestingGroups.contains(group.tag);
          children.add(
            groupedCard([
              groupHeader(
                title: group.tag,
                subtitle: group.selected,
                onToggle: () => setState(() {
                  if (!_expandedGroups.add(group.tag)) {
                    _expandedGroups.remove(group.tag);
                  }
                }),
                onEdit: openGroupsEditor,
                actionLabel: '测速',
                actionBusy: testing,
                onAction: running
                    ? () => unawaited(_urlTestGroup(group))
                    : null,
              ),
              if (expanded)
                for (final item in group.items)
                  nodeRow(
                    title: item.tag,
                    subtitle: item.displayType,
                    selected: item.tag == group.selected,
                    trailing: _selectingNode == '${group.tag}::${item.tag}'
                        ? Text(
                            '切换中…',
                            style: TextStyle(
                              color: colors.onSurfaceVariant,
                              fontSize: 12,
                            ),
                          )
                        : testing && item.urlTestDelay <= 0
                        ? Text(
                            '测速中',
                            style: TextStyle(
                              color: colors.onSurfaceVariant,
                              fontSize: 12,
                            ),
                          )
                        : item.urlTestDelay > 0
                        ? _delayChip(colors, item.urlTestDelay)
                        : const SizedBox.shrink(),
                    onTap: group.selectable && _selectingNode == null
                        ? () => unawaited(_selectProxyNode(group, item))
                        : null,
                  ),
            ]),
          );
          children.add(const SizedBox(height: 12));
        }
      } else if (_configGroups.isEmpty) {
        children.add(
          groupedCard([
            _SbrMorePage(
              this,
            )._formRow(colors, '暂无策略组，在可视化编辑器添加', '', chevron: false),
          ]),
        );
      } else {
        // Stopped: config-defined groups, tap member sets default.
        for (final group in _configGroups) {
          final tag = group['tag']?.toString() ?? '';
          final type = group['type']?.toString() ?? '';
          final defaultMember = group['default']?.toString() ?? '';
          final members = (group['outbounds'] as List? ?? const [])
              .whereType<String>()
              .toList();
          final providerRefs = (group['providers'] as List? ?? const [])
              .whereType<String>()
              .toList();
          final expanded = _expandedGroups.contains(tag);
          children.add(
            groupedCard([
              groupHeader(
                title: tag,
                subtitle: [
                  type,
                  defaultMember,
                ].where((v) => v.isNotEmpty).join(' · '),
                onToggle: () => setState(() {
                  if (!_expandedGroups.add(tag)) {
                    _expandedGroups.remove(tag);
                  }
                }),
                onEdit: openGroupsEditor,
              ),
              if (expanded) ...[
                if (members.isEmpty &&
                    providerRefs.isEmpty &&
                    group['use_all_providers'] != true)
                  _SbrMorePage(
                    this,
                  )._formRow(colors, '暂无成员，点 ⋯ 编辑添加', '', chevron: false),
                for (final member in members)
                  nodeRow(
                    title: member,
                    subtitle: '',
                    selected: member == defaultMember,
                    trailing: Text(
                      '设为默认',
                      style: TextStyle(
                        color: colors.onSurfaceVariant,
                        fontSize: 12,
                      ),
                    ),
                    onTap: () => unawaited(_setGroupDefault(tag, member)),
                  ),
                for (final ref in providerRefs)
                  _SbrMorePage(this)._formRow(colors, ref, '代理集 · 启动后显示节点'),
                if (group['use_all_providers'] == true)
                  _SbrMorePage(this)._formRow(colors, '全部代理集', '启动后显示节点'),
              ],
            ]),
          );
          children.add(const SizedBox(height: 12));
        }
      }
    } else {
      children.add(
        groupedCard([
          _SbrMorePage(this)._formRow(
            colors,
            '＋ 添加代理集',
            '',
            labelColor: colors.primary,
            chevron: false,
            onTap: profileId > 0 ? openProvidersEditor : null,
          ),
        ]),
      );
      children.add(const SizedBox(height: 12));
      if (profileId <= 0) {
        children.add(_SbrMorePage(this)._emptyPanel('请先创建并选择一个配置。', colors));
      } else if (_providersLoading && _providersSnapshot == null) {
        children.add(_SbrMorePage(this)._emptyPanel('正在读取代理集…', colors));
      } else if (_providersError != null && _providersSnapshot == null) {
        children.add(
          _SbrMorePage(this)._emptyPanel('代理集读取失败：$_providersError', colors),
        );
      } else {
        final providers =
            _providersSnapshot?.providers ?? const <SbrProviderSummary>[];
        for (final provider in providers) {
          final expanded = _expandedProviders.contains(provider.tag);
          final nodes = <(SbrProxyGroup, SbrGroupItem)>[];
          final seen = <String>{};
          for (final group in groups) {
            for (final item in group.items) {
              if (item.tag.startsWith('${provider.tag}/') &&
                  seen.add(item.tag)) {
                nodes.add((group, item));
              }
            }
          }
          children.add(
            groupedCard([
              _PressRow(
                onTap: () => setState(() {
                  if (!_expandedProviders.add(provider.tag)) {
                    _expandedProviders.remove(provider.tag);
                  }
                }),
                child: Padding(
                  padding: const EdgeInsets.fromLTRB(16, 8, 8, 8),
                  child: Row(
                    children: [
                      Expanded(
                        child: Padding(
                          padding: const EdgeInsets.symmetric(vertical: 4),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                provider.tag,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  color: colors.onSurface,
                                  fontSize: 16,
                                ),
                              ),
                              Text(
                                _providerSubtitle(provider),
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  color: colors.onSurfaceVariant,
                                  fontSize: 12,
                                ),
                              ),
                              if (provider.total > 0) ...[
                                const SizedBox(height: 6),
                                ClipRRect(
                                  borderRadius: BorderRadius.circular(999),
                                  child: LinearProgressIndicator(
                                    value:
                                        ((provider.upload + provider.download) /
                                                provider.total)
                                            .clamp(0.0, 1.0),
                                    minHeight: 5,
                                    backgroundColor: colors.outlineVariant,
                                  ),
                                ),
                              ],
                            ],
                          ),
                        ),
                      ),
                      TextButton(
                        onPressed: _providerBusy.contains(provider.tag)
                            ? null
                            : () => unawaited(
                                _refreshProvider(profileId, provider.tag),
                              ),
                        child: Text(
                          _providerBusy.contains(provider.tag) ? '刷新中…' : '刷新',
                        ),
                      ),
                      TextButton(
                        onPressed: openProvidersEditor,
                        child: const Text('⋯', style: TextStyle(fontSize: 18)),
                      ),
                    ],
                  ),
                ),
              ),
              if (expanded) ...[
                if (nodes.isNotEmpty)
                  for (final (group, item) in nodes)
                    nodeRow(
                      title: item.tag.substring(provider.tag.length + 1),
                      subtitle: '${group.tag} · ${item.displayType}',
                      selected: item.tag == group.selected,
                      trailing: item.urlTestDelay > 0
                          ? _delayChip(colors, item.urlTestDelay)
                          : const SizedBox.shrink(),
                      onTap: group.selectable && _selectingNode == null
                          ? () => unawaited(_selectProxyNode(group, item))
                          : null,
                    )
                else ...[
                  if (provider.url.isNotEmpty)
                    _SbrMorePage(this)._formRow(colors, '链接', provider.url),
                  if (provider.updatedAt > 0)
                    _SbrMorePage(this)._formRow(colors, '更新于', () {
                      final d = DateTime.fromMillisecondsSinceEpoch(
                        provider.updatedAt,
                      );
                      return '${d.month.toString().padLeft(2, '0')}-${d.day.toString().padLeft(2, '0')} ${d.hour.toString().padLeft(2, '0')}:${d.minute.toString().padLeft(2, '0')}';
                    }()),
                  _SbrMorePage(this)._formRow(
                    colors,
                    running ? '节点在代理组内显示' : '启动后显示节点',
                    '',
                    chevron: false,
                  ),
                ],
              ],
            ]),
          );
          children.add(const SizedBox(height: 12));
        }
      }
    }

    return ListView(
      key: const PageStorageKey('proxy-groups'),
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 28),
      children: children,
    );
  }

  Future<void> _updateThemeSetting(String key, Object value) async {
    final current = _themeSettings;
    if (current == null) return;
    setState(() {
      _themeSettings = {...current, key: value};
      if (key == 'colorStyle') sbrColorStyle.value = value as String;
      if (key == 'accentIndex') sbrAccentIndex.value = value as int;
      _error = null;
    });
    try {
      await _bridge.updateThemeSettings({key: value});
      final fresh = await _bridge.getThemeSettings();
      if (mounted) {
        setState(() {
          _themeSettings = fresh;
          _toolsThemeMode = fresh['mode'] as String?;
        });
      }
    } catch (error) {
      if (mounted) {
        setState(() {
          _themeSettings = current;
          _error = error;
        });
      }
    }
  }
}
