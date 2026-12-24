// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

// Dual exit-IP state lives outside _SbrHomePageState (main.dart is not
// part of this change). Rows are shown only while the service runs;
// stopping clears them so a stale exit never lingers.
SbrExitInfo? _exitDomestic;
SbrExitInfo? _exitForeign;
bool _exitLoading = false;
bool _exitFailed = false;
String? _exitRequestedKey;
int _exitGeneration = 0;
int? _modeProfileId;
List<String> _modes = const ['Rule'];
String _currentMode = 'Rule';
// Real counts parsed from the selected profile document (same fetch
// that reads clash_mode): rules/ruleSets/dnsServers/localNodes plus
// the config-defined groups shown on the proxy page while stopped.
Map<String, int> _homeStats = const {};
List<Map<String, Object?>> _configGroups = const [];
String? _configDocumentRevision;
String? _configDocumentContent;
// 1s ticker so the uptime row counts while the service runs.
Timer? _uptimeTimer;
int? _uptimeStartedAt;
// Pressed state for the liquid-glass glow on the top corners.
bool _capsulePressed = false;
bool _modeSwitchBusy = false;

extension _SbrDashboardPage on _SbrHomePageState {
  /// Signature of everything that can change the routed exit: the
  /// selected profile plus the 国内/国外 selector choices (compose
  /// re-queried on exactly those). Null while not running.
  String? _exitKey(SbrHomeSnapshot? snapshot, SbrProfileSummary? profile) {
    if (snapshot?.runtimeStatus != 'Started') return null;
    String? selected(String marker) => snapshot!.groups.groups
        .where((group) => group.tag.contains(marker))
        .map((group) => group.selected)
        .firstOrNull;
    return '${profile?.id}|${selected('国内')}|${selected('国外')}';
  }

  /// Called from build: schedules (never runs) a query when the exit
  /// signature changed, and clears the rows when stopped.
  void _syncExitInfo(SbrHomeSnapshot? snapshot, SbrProfileSummary? profile) {
    final key = _exitKey(snapshot, profile);
    if (key == null) {
      if (_exitRequestedKey != null) {
        _exitRequestedKey = null;
        _exitGeneration++;
        _exitDomestic = null;
        _exitForeign = null;
        _exitLoading = false;
        _exitFailed = false;
      }
      return;
    }
    if (key == _exitRequestedKey) return;
    _exitRequestedKey = key;
    scheduleMicrotask(() => unawaited(_refreshExitInfo()));
  }

  Future<void> _refreshExitInfo() async {
    if (_snapshot?.runtimeStatus != 'Started') return;
    final generation = ++_exitGeneration;
    if (mounted) {
      setState(() {
        _exitLoading = true;
        _exitFailed = false;
      });
    }
    SbrExitSnapshot? result;
    try {
      result = await _bridge.getExitInfo();
    } catch (_) {
      result = null;
    }
    // Drop stale answers: stopped or superseded while querying.
    if (!mounted ||
        generation != _exitGeneration ||
        _snapshot?.runtimeStatus != 'Started') {
      return;
    }
    setState(() {
      _exitDomestic = result?.domestic;
      _exitForeign = result?.foreign;
      _exitLoading = false;
      _exitFailed = result?.domestic == null || result?.foreign == null;
    });
  }

  // ---- Clash modes + config counts ----
  // Modes come from the selected profile's actual clash_mode rules;
  // Rule is always first/default and no Global/Direct is injected.
  // Capsule tap switches for real: running goes through the
  // mode.set bridge to the kernel; stopped persists default_mode
  // so the next start uses it.
  void _syncModes(SbrProfileSummary? profile) {
    final id = profile?.id;
    if (id == _modeProfileId) return;
    _modeProfileId = id;
    _modes = const ['Rule'];
    _currentMode = 'Rule';
    _homeStats = const {};
    _configGroups = const [];
    _configDocumentRevision = null;
    _configDocumentContent = null;
    if (id == null) return;
    scheduleMicrotask(() => unawaited(_loadModes(id)));
  }

  Future<void> _loadModes(int id) async {
    try {
      final document = await _bridge.getProfileDocument(id);
      if (!mounted || _modeProfileId != id) return;
      final decoded = jsonDecode(document.content);
      final found = <String>[];
      void collect(Object? value) {
        if (value is Map) {
          final mode = value['clash_mode'];
          if (mode is String &&
              mode.isNotEmpty &&
              mode != 'Rule' &&
              !found.contains(mode)) {
            found.add(mode);
          }
          for (final child in value.values) {
            collect(child);
          }
        } else if (value is List) {
          for (final child in value) {
            collect(child);
          }
        }
      }

      String? defaultMode;
      var localNodes = 0;
      final configGroups = <Map<String, Object?>>[];
      if (decoded is Map) {
        collect(decoded['route']);
        collect(decoded['dns']);
        final clashApi = (decoded['experimental'] as Map?)?['clash_api'];
        if (clashApi is Map && clashApi['default_mode'] is String) {
          defaultMode = clashApi['default_mode'] as String;
        }
        final outbounds = decoded['outbounds'];
        if (outbounds is List) {
          for (final item in outbounds) {
            if (item is! Map) continue;
            final type = item['type'];
            if (type is! String) continue;
            if (const {'selector', 'urltest', 'loadbalance'}.contains(type)) {
              configGroups.add(Map<String, Object?>.from(item));
            } else if (!const {'direct', 'block', 'dns'}.contains(type)) {
              localNodes++;
            }
          }
        }
      }
      int stat(String key) =>
          document.stats[key] is int ? document.stats[key] as int : 0;
      final modes = ['Rule', ...found];
      setState(() {
        _modes = modes;
        _currentMode = defaultMode != null && modes.contains(defaultMode)
            ? defaultMode
            : 'Rule';
        _homeStats = {
          'rules': stat('rules'),
          'ruleSets': stat('ruleSets'),
          'dnsServers': stat('dnsServers'),
          'dnsRules': stat('dnsRules'),
          'providers': stat('providers'),
          'inbounds': stat('inbounds'),
          'groups': stat('groups'),
          'localNodes': localNodes,
          for (final section in const [
            'endpoints',
            'http_clients',
            'certificate_providers',
            'services',
            'network_namespaces',
          ])
            section: decoded is Map && decoded[section] is List
                ? (decoded[section] as List).length
                : 0,
          'ntp': decoded is Map && decoded['ntp'] is Map ? 1 : 0,
          'certificate':
              decoded is Map && decoded['certificate'] is Map ? 1 : 0,
        };
        _configGroups = configGroups;
        _configDocumentRevision = document.revision;
        _configDocumentContent = document.content;
      });
    } catch (_) {
      // Keep the Rule-only capsule; config read errors surface
      // on the profiles page, not as a home banner.
    }
  }

  Future<void> _switchMode(
    String mode,
    bool running,
    SbrProfileSummary? profile,
  ) async {
    if (_modeSwitchBusy || mode == _currentMode) return;
    _modeSwitchBusy = true;
    try {
      if (running) {
        await _bridge.setMode(mode);
      } else {
        final id = profile?.id;
        final revision = _configDocumentRevision;
        if (id == null || revision == null) {
          throw StateError('配置未加载完成');
        }
        await _bridge.saveGeneralOptions(
          id: id,
          revision: revision,
          fields: {
            'experimental.clash_api.default_mode': mode == 'Rule' ? '' : mode,
          },
        );
        _modeProfileId = null;
        _syncModes(profile);
      }
      if (!mounted) return;
      setState(() {
        _currentMode = mode;
        // Routed exit may change with the mode; re-query.
        _exitRequestedKey = null;
      });
    } catch (error) {
      if (!mounted) return;
      material.ScaffoldMessenger.of(context).showSnackBar(
        material.SnackBar(content: Text('切换模式失败：$error')),
      );
    } finally {
      _modeSwitchBusy = false;
    }
  }

  Widget _badge(
    dynamic colors,
    String text,
    Color color, {
    bool filled = false,
  }) {
    return TonalChip(
      label: text,
      color: filled ? color : color.withValues(alpha: .14),
      foregroundColor: filled ? material.Colors.white : color,
    );
  }

  Widget _exitRow(dynamic colors, String label, SbrExitInfo? info) {
    final detail = <String>[
      label,
      if (info != null)
        [info.country, info.city].where((v) => v.isNotEmpty).join(' · '),
      if (info != null && info.org.isNotEmpty) info.org,
    ].where((v) => v.isNotEmpty).join(' · ');
    return Row(
      children: [
        Container(
          width: 44,
          height: 44,
          decoration: BoxDecoration(
            color: colors.surfaceContainerHigh,
            shape: BoxShape.circle,
          ),
          alignment: Alignment.center,
          child: Text(
            info != null && info.flagEmoji.isNotEmpty ? info.flagEmoji : '🌐',
            style: const TextStyle(fontSize: 26),
          ),
        ),
        const SizedBox(width: 12),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                info?.ip ?? (_exitLoading ? '查询中…' : '查询失败'),
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(
                  color: colors.onSurface,
                  fontSize: 20,
                  fontWeight: FontWeight.w700,
                ),
              ),
              const SizedBox(height: 3),
              Text(
                detail,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13),
              ),
            ],
          ),
        ),
        if (info != null)
          Column(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              _badge(colors, info.typeLabel, colors.onSurfaceVariant),
              const SizedBox(height: 4),
              _badge(colors, info.qualityLabel, switch (info.qualityLabel) {
                '优' => const Color(0xFF1E7A34),
                '良' => const Color(0xFF0066CC),
                '差' => const Color(0xFFD70015),
                _ => colors.onSurfaceVariant,
              }, filled: info.qualityLabel == '优'),
            ],
          )
        else if (_exitLoading)
          const SizedBox(
            width: 16,
            height: 16,
            child: material.CircularProgressIndicator(strokeWidth: 2),
          ),
      ],
    );
  }

  // rust-core StashCard: prism Card, 28 squircle radius. Non-pressable
  // cards are inert so prism does not grey their content as disabled.
  Widget _card(
    dynamic colors,
    Widget child, {
    EdgeInsets padding = const EdgeInsets.all(20),
    VoidCallback? onPressed,
  }) {
    return Card(
      inert: onPressed == null,
      onPressed: onPressed,
      radius: 16,
      padding: padding,
      child: child,
    );
  }

  Widget _infoTile(
    dynamic colors,
    String title,
    String subtitle,
    VoidCallback onTap,
  ) {
    return ElasticPress(
      child: Card(
        onPressed: onTap,
        radius: 16,
        padding: const EdgeInsets.all(20),
        child: SizedBox(
          height: 56,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Text(
                title,
                style: TextStyle(
                  color: colors.onSurface,
                  fontSize: 17,
                  fontWeight: FontWeight.w600,
                ),
              ),
              Text(
                subtitle,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13),
              ),
            ],
          ),
        ),
      ),
    );
  }

  /// Keeps a 1s rebuild ticking while running so 运行时间 counts up
  /// from the host-provided startedAt (rust-core did the same loop).
  void _syncUptime(SbrHomeSnapshot? snapshot) {
    final startedAt = snapshot?.runtimeStatus == 'Started'
        ? snapshot!.startedAtSeconds
        : 0;
    if (startedAt <= 0) {
      _uptimeTimer?.cancel();
      _uptimeTimer = null;
      _uptimeStartedAt = null;
      return;
    }
    if (_uptimeStartedAt == startedAt && _uptimeTimer != null) return;
    _uptimeStartedAt = startedAt;
    _uptimeTimer?.cancel();
    _uptimeTimer = Timer.periodic(const Duration(seconds: 1), (_) {
      if (mounted) setState(() {});
    });
  }

  String _uptimeLabel(SbrHomeSnapshot? snapshot) {
    final startedAt = snapshot?.startedAtSeconds ?? 0;
    if (startedAt <= 0) return '—';
    final total =
        (DateTime.now().millisecondsSinceEpoch ~/ 1000 - startedAt).clamp(
          0,
          1 << 62,
        );
    final h = total ~/ 3600;
    final m = (total % 3600) ~/ 60;
    final s = total % 60;
    String two(int v) => v.toString().padLeft(2, '0');
    return h > 0 ? '$h:${two(m)}:${two(s)}' : '${two(m)}:${two(s)}';
  }

  String _networkLabel(SbrHomeSnapshot? snapshot) =>
      switch (snapshot?.networkType) {
        'wifi' => 'Wi-Fi',
        'cellular' => '蜂窝数据',
        'ethernet' => '以太网',
        'other' => '已连接',
        'none' => '无网络',
        _ => '检测中',
      };

  Widget _buildHome(
    dynamic colors,
    SbrHomeSnapshot? snapshot,
    SbrProfileSummary? selectedProfile,
  ) {
    final running = snapshot?.runtimeStatus == 'Started';
    _syncExitInfo(snapshot, selectedProfile);
    _syncModes(selectedProfile);
    _syncUptime(snapshot);
    final busy =
        _serviceActionBusy ||
        snapshot?.runtimeStatus == 'Starting' ||
        snapshot?.runtimeStatus == 'Stopping';
    const blue = Color(0xFF0066CC);
    const green = Color(0xFF1E7A34);
    final groups = snapshot?.groups.groups ?? const <SbrProxyGroup>[];
    final firstGroup = groups.firstOrNull;
    final statusText = snapshot == null
        ? (_loading ? '连接中' : '不可用')
        : switch (snapshot.runtimeStatus) {
            'Started' => '运行中',
            'Starting' => '启动中',
            'Stopping' => '停止中',
            _ => '未运行',
          };
    final statusColor = running
        ? green
        : busy
        ? const Color(0xFFB25E00)
        : colors.onSurfaceVariant;
    final todayTraffic =
        _trafficPeriod == 'today' && _traffic?.available == true
        ? _formatBytes(_traffic!.totalUp + _traffic!.totalDown)
        : null;

    Widget modeCapsule(String mode) {
      final selected = mode == _currentMode;
      final label = switch (mode) {
        'Rule' => '规则',
        'Global' => '全局',
        'Direct' => '直连',
        _ => mode,
      };
      final icon = switch (mode) {
        'Rule' => material.Icons.list_rounded,
        'Global' => material.Icons.public_rounded,
        'Direct' => material.Icons.reply_rounded,
        _ => material.Icons.tune_rounded,
      };
      return SizedBox(
        height: 44,
        child: Card(
          onPressed: () =>
              unawaited(_switchMode(mode, running, selectedProfile)),
          isSelected: selected,
          fillsSelection: true,
          radius: 14,
          padding: EdgeInsets.zero,
          child: Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Icon(
                icon,
                size: 18,
                color: selected
                    ? material.Colors.white
                    : colors.onSurfaceVariant,
              ),
              const SizedBox(width: 5),
              Flexible(
                child: Text(
                  label,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    fontSize: 15,
                    fontWeight: FontWeight.w600,
                    color: selected
                        ? material.Colors.white
                        : colors.onSurfaceVariant,
                  ),
                ),
              ),
            ],
          ),
        ),
      );
    }

    return ListView(
      key: const PageStorageKey('home'),
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 28),
      children: [
        // Top row: profile capsule left, big power switch right,
        // both on prism liquid glass (pill style, press glow).
        Row(
          children: [
            Flexible(
              child: Align(
                alignment: Alignment.centerLeft,
                child: ElasticPress(
                  child: Listener(
                    onPointerDown: (_) =>
                        setState(() => _capsulePressed = true),
                    onPointerUp: (_) =>
                        setState(() => _capsulePressed = false),
                    onPointerCancel: (_) =>
                        setState(() => _capsulePressed = false),
                    child: LiquidGlass(
                      style: LiquidGlassStyle.pill(colors),
                      pressed: _capsulePressed,
                      child: GestureDetector(
                        behavior: HitTestBehavior.opaque,
                        onTap: () => setState(() => _selectedTab = 1),
                        child: IntrinsicWidth(
                          child: Container(
                          height: 40,
                          alignment: Alignment.centerLeft,
                          padding: const EdgeInsets.symmetric(horizontal: 16),
                          child: Text(
                            selectedProfile?.name ?? '尚未选择配置',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                              color: colors.onSurface,
                              fontSize: 15,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            ),
            const SizedBox(width: 12),
            // No glass seat: the prism Switch itself is the liquid-glass
            // control (lens thumb on press); a wrapper pill only reads
            // as an oversized seat around it.
            SizedBox(
              height: 40,
              child: Center(
                child: Switch(
                  value: running,
                  semanticLabel: running ? '停止代理服务' : '启动代理服务',
                  onChanged: busy || snapshot == null
                      ? null
                      : (_) => unawaited(_toggleService()),
                ),
              ),
            ),
          ],
        ),
        const SizedBox(height: 14),
        // Status card: badge, dual exit IPs, uptime, outbound row.
        _card(
          colors,
          onPressed: running && !_exitLoading
              ? () => unawaited(_refreshExitInfo())
              : null,
          Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    width: 30,
                    height: 30,
                    decoration: BoxDecoration(
                      color: blue.withValues(alpha: .12),
                      borderRadius: BorderRadius.circular(9),
                    ),
                    child: const Icon(
                      material.Icons.location_on_rounded,
                      color: blue,
                      size: 17,
                    ),
                  ),
                  const SizedBox(width: 9),
                  Text(
                    '状态',
                    style: TextStyle(
                      color: colors.onSurface,
                      fontSize: 18,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                  const SizedBox(width: 8),
                  _badge(colors, statusText, statusColor),
                ],
              ),
              if (running) ...[
                const SizedBox(height: 14),
                _exitRow(colors, '国内', _exitDomestic),
                const SizedBox(height: 12),
                _exitRow(colors, '国外', _exitForeign),
                if (_exitFailed && !_exitLoading) ...[
                  const SizedBox(height: 8),
                  Text(
                    '出口查询失败，点卡片重试',
                    style: TextStyle(
                      color: colors.onSurfaceVariant,
                      fontSize: 13,
                    ),
                  ),
                ],
                const SizedBox(height: 16),
                Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '运行时间',
                      style: TextStyle(
                        color: colors.onSurfaceVariant,
                        fontSize: 13,
                      ),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      _uptimeLabel(snapshot),
                      style: TextStyle(
                        color: colors.onSurface,
                        fontSize: 16,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ],
                ),
              ],
              const SizedBox(height: 12),
              _SbrMorePage(this)._hairline(0),
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 10),
                child: Row(
                  children: [
                    Text(
                      '出站',
                      style: TextStyle(
                        color: colors.onSurfaceVariant,
                        fontSize: 14,
                      ),
                    ),
                    const SizedBox(width: 16),
                    Expanded(
                      child: Text(
                        firstGroup != null
                            ? '${firstGroup.tag} → ${firstGroup.selected}'
                            : running
                            ? '正在加载代理组…'
                            : snapshot?.runtimeStatus == 'Starting'
                            ? '启动中…'
                            : '轻点右上角开关连接',
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        textAlign: TextAlign.end,
                        style: TextStyle(color: colors.onSurface, fontSize: 14),
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 14),
        // Outbound mode card: exactly the clash_mode values the
        // config defines (Rule first); nothing is injected.
        _card(
          colors,
          Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                '出站',
                style: TextStyle(
                  color: colors.onSurface,
                  fontSize: 17,
                  fontWeight: FontWeight.w600,
                ),
              ),
              const SizedBox(height: 12),
              Row(
                children: [
                  for (var i = 0; i < _modes.length; i++) ...[
                    if (i > 0) const SizedBox(width: 8),
                    Expanded(child: modeCapsule(_modes[i])),
                  ],
                ],
              ),
            ],
          ),
        ),
        const SizedBox(height: 14),
        // 代理 / 本地节点 / 网络 list card, values right-aligned.
        _SbrMorePage(this)._groupCard(
          rows: [
            _SbrMorePage(this)._formRow(
              colors,
              '代理',
              firstGroup?.selected ??
                  '${_homeStats['groups'] ?? groups.length} 个策略组',
              onTap: () => setState(() => _selectedTab = 2),
            ),
            _SbrMorePage(this)._formRow(
              colors,
              '本地节点',
              '${_homeStats['localNodes'] ?? '—'}',
              onTap: () {
                _moreReturnTab = 0;
                setState(() => _selectedTab = 3);
                unawaited(_SbrMorePage(this)._openMoreRoute('nodes'));
              },
            ),
            _SbrMorePage(this)._formRow(
              colors,
              '网络',
              '${_networkLabel(snapshot)}${running ? ' · 运行中' : ''}',
              onTap: () {
                _moreReturnTab = 0;
                setState(() => _selectedTab = 3);
                unawaited(_SbrMorePage(this)._openMoreRoute('connections'));
              },
            ),
          ],
        ),
        const SizedBox(height: 14),
        Row(
          children: [
            Expanded(
              child: _infoTile(
                colors,
                '规则',
                '${_homeStats['rules'] ?? '—'} 条 · ${_homeStats['ruleSets'] ?? '—'} 规则集',
                () =>
                    unawaited(_SbrProfileDomain(this)._openRouteRulesEditor()),
              ),
            ),
            const SizedBox(width: 14),
            Expanded(
              child: _infoTile(
                colors,
                'DNS',
                '${_homeStats['dnsServers'] ?? '—'} 个服务器',
                () => unawaited(_SbrProfileDomain(this)._openDnsEditor()),
              ),
            ),
          ],
        ),
        const SizedBox(height: 14),
        Row(
          children: [
            Expanded(
              child: _infoTile(
                colors,
                '流量统计',
                todayTraffic != null ? '今天 $todayTraffic' : '查看',
                () {
                  _moreReturnTab = 0;
                  setState(() => _selectedTab = 3);
                  unawaited(_SbrMorePage(this)._openMoreRoute('traffic'));
                },
              ),
            ),
            const SizedBox(width: 14),
            Expanded(
              child: _infoTile(colors, '日志', '查看', () {
                _moreReturnTab = 0;
                setState(() => _selectedTab = 3);
                unawaited(_SbrMorePage(this)._openMoreRoute('logs'));
              }),
            ),
          ],
        ),
        const SizedBox(height: 14),
        _card(
          colors,
          Row(
            children: [
              Container(
                width: 44,
                height: 44,
                decoration: BoxDecoration(
                  color: colors.surfaceContainerHighest,
                  borderRadius: BorderRadius.circular(12),
                ),
                child: Icon(
                  material.Icons.memory_rounded,
                  size: 22,
                  color: colors.primary,
                ),
              ),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '内存信息',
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
                          'PSS ${_formatBytes(_memoryBytes('pss'))}',
                          accent: true,
                        ),
                        _metaChip(
                          colors,
                          '原生堆 ${_formatBytes(_memoryBytes('nativeHeap'))}',
                        ),
                      ],
                    ),
                  ],
                ),
              ),
              Column(
                crossAxisAlignment: CrossAxisAlignment.end,
                children: [
                  Text(
                    _formatBytes(_memoryBytes('rss')),
                    style: TextStyle(
                      color: colors.onSurface,
                      fontSize: 15,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                  Text(
                    'RSS',
                    style: TextStyle(
                      color: colors.onSurfaceVariant,
                      fontSize: 11,
                    ),
                  ),
                ],
              ),
              const SizedBox(width: 4),
              Icon(
                material.Icons.chevron_right_rounded,
                size: 20,
                color: colors.onSurfaceVariant,
              ),
            ],
          ),
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
          onPressed: () {
            _moreReturnTab = 0;
            setState(() => _selectedTab = 3);
            unawaited(_loadMemory());
            unawaited(_SbrMorePage(this)._openMoreRoute('memory'));
          },
        ),
        if (_error != null) ...[
          const SizedBox(height: 14),
          _card(
            colors,
            Row(
              children: [
                Icon(
                  material.Icons.error_outline_rounded,
                  color: colors.error,
                  size: 19,
                ),
                const SizedBox(width: 9),
                Expanded(
                  child: Text(
                    '连接异常：$_error',
                    style: TextStyle(color: colors.error, fontSize: 12),
                  ),
                ),
                TextButton(onPressed: _connect, child: const Text('重试')),
              ],
            ),
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 6),
          ),
        ],
      ],
    );
  }

  // Traffic detail as its own full-screen page (rust-core
  // Dest.Traffic), reached from the home tile. Fig2 layout: segmented
  // pill, grouped rounded cards with app-icon ranking rows
  // (应用 / 域名 / 节点).
  Widget _buildTrafficPage(dynamic colors) {
    final total = (_traffic?.totalUp ?? 0) + (_traffic?.totalDown ?? 0);
    return ListView(
      key: const PageStorageKey('traffic'),
      padding: EdgeInsets.fromLTRB(
        16,
        MediaQuery.viewPaddingOf(context).top + 8,
        16,
        28,
      ),
      children: [
        Row(
          children: [
            GestureDetector(
              behavior: HitTestBehavior.opaque,
              onTap: () => setState(() {
                _moreRoute = null;
                _selectedTab = _moreReturnTab;
                _moreReturnTab = 3;
              }),
              child: Container(
                width: 40,
                height: 40,
                decoration: BoxDecoration(
                  color: colors.surfaceBright,
                  shape: BoxShape.circle,
                ),
                child: Icon(
                  material.Icons.chevron_left_rounded,
                  size: 22,
                  color: colors.onSurface,
                ),
              ),
            ),
            const SizedBox(width: 12),
            Text(
              '流量统计',
              style: TextStyle(
                color: colors.onSurface,
                fontSize: 20,
                fontWeight: FontWeight.w700,
              ),
            ),
          ],
        ),
        const SizedBox(height: 16),
        SegmentedControl<String>(
          segments: const [('today', '日'), ('week', '周'), ('month', '月')],
          value: _trafficPeriod,
          onChanged: (value) {
            if (_trafficPeriod == value) return;
            setState(() => _trafficPeriod = value);
            unawaited(_loadTraffic(value));
          },
        ),
        const SizedBox(height: 14),
        if (_trafficLoading)
          const SizedBox(
            height: 160,
            child: Center(
              child: material.CircularProgressIndicator(strokeWidth: 2),
            ),
          )
        else if (_trafficError != null)
          _card(
            colors,
            Text(
              '流量数据暂时不可用：$_trafficError',
              style: TextStyle(color: colors.error, fontSize: 12),
            ),
          )
        else if (_traffic?.available != true)
          _card(
            colors,
            const Center(
              child: Padding(
                padding: EdgeInsets.symmetric(vertical: 18),
                child: Text('暂无流量记录，运行服务后开始统计'),
              ),
            ),
          )
        else ...[
          _card(
            colors,
            Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '累计流量',
                  style: TextStyle(
                    color: colors.onSurfaceVariant,
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                  ),
                ),
                const SizedBox(height: 3),
                Text(
                  _formatBytes(total),
                  style: TextStyle(
                    color: colors.onSurface,
                    fontSize: 34,
                    fontWeight: FontWeight.w800,
                    letterSpacing: -1,
                  ),
                ),
                const SizedBox(height: 10),
                Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  children: [
                    _metaChip(
                      colors,
                      '↑ ${_formatBytes(_traffic!.totalUp)}',
                      accent: true,
                    ),
                    _metaChip(
                      colors,
                      '↓ ${_formatBytes(_traffic!.totalDown)}',
                    ),
                    _metaChip(
                      colors,
                      '代理 ${_formatBytes(_traffic!.proxyUp + _traffic!.proxyDown)}',
                      accent: true,
                    ),
                    _metaChip(
                      colors,
                      '直连 ${_formatBytes(_traffic!.directUp + _traffic!.directDown)}',
                    ),
                  ],
                ),
              ],
            ),
          ),
          const SizedBox(height: 14),
          _trafficDetails(colors),
        ],
      ],
    );
  }

  String _trafficAxisLabel(String label, int index, int count) {
    final step = count > 14 ? 4 : (count > 7 ? 2 : 1);
    if (index % step != 0 && index != count - 1) return '';
    return _trafficPeriod == 'today' ? '$label时' : label;
  }

  Widget _trafficDetails(dynamic colors) {
    final traffic = _traffic!;
    final buckets = traffic.buckets;
    final maxBucket = buckets.fold<int>(1, (maximum, item) {
      final value = item.proxy + item.direct;
      return value > maximum ? value : maximum;
    });
    const categories = ['APP', 'HOST', 'POLICY'];
    final rows = traffic
        .ranking(categories[_trafficRankTab])
        .where((r) => r.name.trim().isNotEmpty)
        .take(10)
        .toList();
    final rankTotal = rows.fold<int>(0, (sum, r) => sum + r.up + r.down);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (buckets.isNotEmpty) ...[
          _card(
            colors,
            Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  _trafficPeriod == 'today'
                      ? '今日时段流量'
                      : (_trafficPeriod == 'week' ? '近 7 天' : '本月每日'),
                  style: TextStyle(
                    fontSize: 13,
                    color: colors.onSurfaceVariant,
                    fontWeight: FontWeight.w600,
                  ),
                ),
                const SizedBox(height: 12),
                SizedBox(
                  height: 120,
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      for (final bucket in buckets)
                        Expanded(
                          child: Padding(
                            padding: const EdgeInsets.symmetric(horizontal: 2),
                            child: Column(
                              children: [
                                Expanded(
                                  child: Align(
                                    alignment: Alignment.bottomCenter,
                                    child: FractionallySizedBox(
                                      heightFactor:
                                          ((bucket.proxy + bucket.direct) /
                                                  maxBucket)
                                              .clamp(0.0, 1.0),
                                      child: Column(
                                        mainAxisAlignment:
                                            MainAxisAlignment.end,
                                        children: [
                                          if (bucket.proxy > 0)
                                            Expanded(
                                              flex: bucket.proxy,
                                              child: Container(
                                                color: colors.primary,
                                                width: double.infinity,
                                              ),
                                            ),
                                          if (bucket.direct > 0)
                                            Expanded(
                                              flex: bucket.direct,
                                              child: Container(
                                                color: colors.tertiary,
                                                width: double.infinity,
                                              ),
                                            ),
                                        ],
                                      ),
                                    ),
                                  ),
                                ),
                                const SizedBox(height: 5),
                                // Sparse axis labels: 24 hourly
                                // labels squeezed into unreadable
                                // digits; show every 4th (today)
                                // or every 5th day (month).
                                Text(
                                  _trafficAxisLabel(
                                    bucket.label,
                                    buckets.indexOf(bucket),
                                    buckets.length,
                                  ),
                                  maxLines: 1,
                                  overflow: TextOverflow.visible,
                                  softWrap: false,
                                  style: TextStyle(
                                    fontSize: 11,
                                    color: colors.onSurfaceVariant,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                    ],
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 14),
        ],
        Text(
          '流量排行',
          style: TextStyle(
            fontSize: 16,
            color: colors.onSurface,
            fontWeight: FontWeight.w700,
          ),
        ),
        const SizedBox(height: 10),
        SegmentedControl<int>(
          segments: const [(0, '应用'), (1, '域名'), (2, '节点')],
          value: _trafficRankTab,
          onChanged: (value) => setState(() => _trafficRankTab = value),
        ),
        const SizedBox(height: 12),
        if (rows.isEmpty)
          _card(
            colors,
            Center(
              child: Padding(
                padding: const EdgeInsets.symmetric(vertical: 14),
                child: Text(
                  '暂无排行数据',
                  style: TextStyle(
                    color: colors.onSurfaceVariant,
                    fontSize: 13,
                  ),
                ),
              ),
            ),
          )
        else
          Card(
            inert: true,
            radius: 20,
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4),
            child: Column(
              children: [
                for (var i = 0; i < rows.length; i++) ...[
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
                          _trafficRankTab == 0 && rows[i].name != 'unknown'
                              ? rows[i].name
                              : '',
                          fallbackLetter: rows[i].name.characters.first
                              .toUpperCase(),
                          activeDot: false,
                        ),
                        const SizedBox(width: 14),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              if (_trafficRankTab == 0)
                                FutureBuilder<(Uint8List?, String)>(
                                  future: _appIcon(rows[i].name),
                                  builder: (context, snapshot) {
                                    final label = snapshot.data?.$2 ?? '';
                                    return Text(
                                      rows[i].name == 'unknown'
                                          ? '未知应用'
                                          : (label.isEmpty
                                                ? rows[i].name
                                                : label),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                      style: TextStyle(
                                        color: colors.onSurface,
                                        fontSize: 16,
                                        fontWeight: FontWeight.w600,
                                      ),
                                    );
                                  },
                                )
                              else
                                Text(
                                  rows[i].name,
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
                                    ['应用', '域名', '节点'][_trafficRankTab],
                                    accent: true,
                                  ),
                                  if (rows[i].requests > 0)
                                    _metaChip(
                                      colors,
                                      '${rows[i].requests} 次请求',
                                    ),
                                  if (rankTotal > 0)
                                    _metaChip(
                                      colors,
                                      '${((rows[i].up + rows[i].down) * 100 / rankTotal).toStringAsFixed(1)}%',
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
                              _formatBytes(rows[i].up + rows[i].down),
                              style: TextStyle(
                                color: colors.onSurface,
                                fontSize: 14,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                            const SizedBox(height: 4),
                            Text(
                              '↑${_formatBytes(rows[i].up)} ↓${_formatBytes(rows[i].down)}',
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
    );
  }

  // Memory page (FlClash structure, full-screen): total RSS +
  // red curve, cleanup broom, rule/shared-buffer card,
  // expandable diagnostics, script & network group (kernel
  // stats, estimates labelled), process memory group.
  int? _kernelStat(String key) {
    final value = _memoryInfo?['kernel_$key'];
    return value is int ? value : null;
  }

  Widget _memoryRow(dynamic colors, String label, String value) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 14),
      child: Row(
        children: [
          Expanded(
            child: Text(
              label,
              style: TextStyle(color: colors.onSurface, fontSize: 16),
            ),
          ),
          Text(
            value,
            style: TextStyle(
              color: colors.onSurface,
              fontSize: 16,
              fontWeight: FontWeight.w600,
            ),
          ),
        ],
      ),
    );
  }

  Widget _memoryGroup(
    dynamic colors,
    String title,
    List<(String, String)> rows,
  ) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(4, 20, 4, 10),
          child: Text(
            title,
            style: TextStyle(
              color: colors.onSurfaceVariant,
              fontSize: 15,
              fontWeight: FontWeight.w700,
            ),
          ),
        ),
        Card(
          inert: true,
          radius: 24,
          padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 2),
          child: Column(
            children: [
              for (var i = 0; i < rows.length; i++) ...[
                if (i > 0) const Divider(height: 1),
                _memoryRow(colors, rows[i].$1, rows[i].$2),
              ],
            ],
          ),
        ),
      ],
    );
  }

  String _statCount(String key) {
    final value = _kernelStat(key);
    return value == null ? '未提供' : '$value';
  }

  String _statPair(String usedKey, String capKey) {
    final used = _kernelStat(usedKey);
    final cap = _kernelStat(capKey);
    if (used == null) return '未提供';
    return cap == null ? '$used' : '$used / $cap';
  }

  String _statBytes(String key) {
    final value = _kernelStat(key);
    return value == null ? '未提供' : _formatBytes(value);
  }

  Widget _buildMemoryPage(dynamic colors) {
    _syncMemoryTimer();
    final rss = _memoryBytes('rss');
    final rssMb = rss / (1024 * 1024);
    final kernelRunning = _memoryInfo?['kernelRunning'] == true;
    return ListView(
      key: const PageStorageKey('memory'),
      padding: EdgeInsets.fromLTRB(
        16,
        MediaQuery.viewPaddingOf(context).top + 8,
        16,
        28,
      ),
      children: [
        Row(
          children: [
            GestureDetector(
              behavior: HitTestBehavior.opaque,
              onTap: () => setState(() {
                _moreRoute = null;
                _selectedTab = _moreReturnTab;
                _moreReturnTab = 3;
                _syncMemoryTimer();
                unawaited(_loadMemory());
              }),
              child: Container(
                width: 44,
                height: 44,
                decoration: BoxDecoration(
                  color: colors.surfaceBright,
                  shape: BoxShape.circle,
                ),
                child: Icon(
                  material.Icons.close_rounded,
                  size: 22,
                  color: colors.onSurface,
                ),
              ),
            ),
            const Expanded(
              child: Text(
                '内存信息',
                textAlign: TextAlign.center,
                style: TextStyle(fontSize: 17, fontWeight: FontWeight.w700),
              ),
            ),
            GestureDetector(
              behavior: HitTestBehavior.opaque,
              onTap: _memoryCleaning ? null : () => unawaited(_cleanMemory()),
              child: Container(
                width: 44,
                height: 44,
                decoration: BoxDecoration(
                  color: colors.surfaceBright,
                  shape: BoxShape.circle,
                ),
                child: _memoryCleaning
                    ? const Padding(
                        padding: EdgeInsets.all(12),
                        child: material.CircularProgressIndicator(strokeWidth: 2),
                      )
                    : Icon(
                        material.Icons.cleaning_services_rounded,
                        size: 22,
                        color: colors.onSurface,
                      ),
              ),
            ),
          ],
        ),
        const SizedBox(height: 24),
        Text(
          '总计',
          style: TextStyle(
            color: colors.onSurfaceVariant,
            fontSize: 16,
            fontWeight: FontWeight.w600,
          ),
        ),
        const SizedBox(height: 4),
        RichText(
          text: TextSpan(
            children: [
              TextSpan(
                text: rssMb.toStringAsFixed(1),
                style: TextStyle(
                  color: colors.onSurface,
                  fontSize: 42,
                  fontWeight: FontWeight.w800,
                ),
              ),
              TextSpan(
                text: ' MB',
                style: TextStyle(
                  color: colors.onSurfaceVariant,
                  fontSize: 18,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ],
          ),
        ),
        if (_memoryCleanResult != null) ...[
          const SizedBox(height: 6),
          Text(
            '清理后 $_memoryCleanResult',
            style: TextStyle(color: colors.primary, fontSize: 13),
          ),
        ],
        const SizedBox(height: 12),
        SizedBox(
          height: 110,
          child: CustomPaint(
            painter: _MemoryCurvePainter(List.of(_memoryHistory)),
            size: Size.infinite,
          ),
        ),
        const SizedBox(height: 20),
        Card(
          inert: true,
          radius: 24,
          padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 6),
          child: Column(
            children: [
              _memoryIconRow(
                colors,
                material.Icons.list_alt_rounded,
                const Color(0xFFAF52DE),
                '规则程序（含主表）',
                _statBytes('ruleProgramBytesEstimate'),
              ),
              const Padding(
                padding: EdgeInsets.only(left: 58),
                child: Divider(height: 1),
              ),
              _memoryIconRow(
                colors,
                material.Icons.memory_rounded,
                const Color(0xFFFF3B30),
                '共享空闲缓冲',
                _statBytes('sharedIdleBufferBytes'),
              ),
            ],
          ),
        ),
        const SizedBox(height: 16),
        Card(
          inert: true,
          radius: 24,
          padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 6),
          child: Column(
            children: [
              GestureDetector(
                behavior: HitTestBehavior.opaque,
                onTap: () => setState(
                  () => _memoryDiagnosticsOpen = !_memoryDiagnosticsOpen,
                ),
                child: _memoryIconRow(
                  colors,
                  material.Icons.developer_board_rounded,
                  const Color(0xFFAF52DE),
                  '诊断',
                  '',
                  trailing: Icon(
                    _memoryDiagnosticsOpen
                        ? material.Icons.keyboard_arrow_up_rounded
                        : material.Icons.keyboard_arrow_down_rounded,
                    color: colors.onSurfaceVariant,
                  ),
                ),
              ),
              if (_memoryDiagnosticsOpen) ...[
                const Divider(height: 1),
                _memoryRow(colors, 'PSS 比例占用', _formatBytes(_memoryBytes('pss'))),
                const Divider(height: 1),
                _memoryRow(
                  colors,
                  'PSS 原生部分',
                  _formatBytes(_memoryBytes('pssNative')),
                ),
                const Divider(height: 1),
                _memoryRow(
                  colors,
                  'PSS Java 部分',
                  _formatBytes(_memoryBytes('pssDalvik')),
                ),
                const Divider(height: 1),
                _memoryRow(
                  colors,
                  'PSS 其他部分',
                  _formatBytes(_memoryBytes('pssOther')),
                ),
                const Divider(height: 1),
                _memoryRow(
                  colors,
                  'Graphics 图形缓冲',
                  _formatBytes(_memoryBytes('graphics')),
                ),
                const Divider(height: 1),
                _memoryRow(colors, 'Swap 换出页', _formatBytes(_memoryBytes('swap'))),
                const Divider(height: 1),
                _memoryRow(
                  colors,
                  'Java 堆已用',
                  _formatBytes(_memoryBytes('javaHeap')),
                ),
              ],
            ],
          ),
        ),
        _memoryGroup(colors, '脚本与网络', [
          if (!kernelRunning)
            ('内核统计', '未运行')
          else ...[
            ('连接', _statCount('connections')),
            ('UDP 流', _statCount('udpFlows')),
            ('NAT 槽', _statCount('natSlots')),
            (
              '主 DNS 缓存',
              _statPair('dnsCacheEntries', 'dnsCacheCapacity'),
            ),
            ('主规则数', _statCount('routeRules')),
            ('规则集数量', _statCount('ruleSets')),
            ('规则集估算', _statBytes('ruleSetBytesEstimate')),
            ('连接记录估算', _statBytes('connectionRecordsEstimate')),
            ('UDP 状态估算', _statBytes('udpStateEstimate')),
            ('DNS 缓存条目数', _statCount('dnsCacheEntries')),
            ('DNS 缓存估算', _statBytes('dnsCacheBytesEstimate')),
            (
              'Fake-IP（IPv4）',
              _statPair('fakeIpV4Used', 'fakeIpV4Capacity'),
            ),
            ('Fake-IP 存储估算', _statBytes('fakeIpBytesEstimate')),
            // GeoSite: official sing-box removed geoip/geosite
            // (rule-set replaces it); we have no such store.
            ('GeoSite 估算', '无（规则集替代）'),
            ('GeoSite 集合数', '0'),
          ],
        ]),
        _memoryGroup(colors, '进程内存', [
          ('匿名页 RSS', _formatBytes(_memoryBytes('rssAnon'))),
          ('文件映射 RSS', _formatBytes(_memoryBytes('rssFile'))),
          ('共享内存 RSS', _formatBytes(_memoryBytes('rssShmem'))),
          ('原生堆已用', _formatBytes(_memoryBytes('nativeHeap'))),
        ]),
        const SizedBox(height: 12),
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 4),
          child: Text(
            '总计为整个 App 进程 RSS（含同进程内核）；估算项为内核估算值，未提供表示内核未上报。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
          ),
        ),
      ],
    );
  }

  Widget _memoryIconRow(
    dynamic colors,
    IconData icon,
    Color tileColor,
    String label,
    String value, {
    Widget? trailing,
  }) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 12),
      child: Row(
        children: [
          Container(
            width: 44,
            height: 44,
            decoration: BoxDecoration(
              color: tileColor,
              borderRadius: BorderRadius.circular(12),
            ),
            child: Icon(icon, size: 22, color: const Color(0xFFFFFFFF)),
          ),
          const SizedBox(width: 14),
          Expanded(
            child: Text(
              label,
              style: TextStyle(color: colors.onSurface, fontSize: 16),
            ),
          ),
          if (value.isNotEmpty)
            Text(
              value,
              style: TextStyle(
                color: colors.onSurface,
                fontSize: 16,
                fontWeight: FontWeight.w600,
              ),
            ),
          ?trailing,
        ],
      ),
    );
  }
}

/// Red RSS curve with dashed peak line and end dot (FlClash style).
class _MemoryCurvePainter extends CustomPainter {
  _MemoryCurvePainter(this.samples);

  final List<int> samples;

  @override
  void paint(Canvas canvas, Size size) {
    if (samples.isEmpty) return;
    final values = samples.length == 1
        ? [samples.first, samples.first]
        : samples;
    var minValue = values.first;
    var maxValue = values.first;
    for (final value in values) {
      if (value < minValue) minValue = value;
      if (value > maxValue) maxValue = value;
    }
    final span = (maxValue - minValue).clamp(1, 1 << 62);
    final pad = span * 0.15;
    final low = minValue - pad;
    final high = maxValue + pad;
    Offset point(int index) {
      final x = size.width * index / (values.length - 1);
      final t = (values[index] - low) / (high - low);
      return Offset(x, size.height * (1 - t));
    }

    const red = Color(0xFFFF3B30);
    final peakY = point(values.indexOf(maxValue)).dy;
    final dashPaint = Paint()
      ..color = red.withValues(alpha: 0.35)
      ..strokeWidth = 1;
    for (var x = 0.0; x < size.width; x += 10) {
      canvas.drawLine(Offset(x, peakY), Offset(x + 5, peakY), dashPaint);
    }
    final path = Path()..moveTo(point(0).dx, point(0).dy);
    for (var i = 1; i < values.length; i++) {
      final prev = point(i - 1);
      final current = point(i);
      final midX = (prev.dx + current.dx) / 2;
      path.cubicTo(midX, prev.dy, midX, current.dy, current.dx, current.dy);
    }
    canvas.drawPath(
      path,
      Paint()
        ..color = red
        ..style = PaintingStyle.stroke
        ..strokeWidth = 2.5
        ..strokeCap = StrokeCap.round,
    );
    canvas.drawCircle(point(values.length - 1), 4.5, Paint()..color = red);
  }

  @override
  bool shouldRepaint(_MemoryCurvePainter oldDelegate) =>
      oldDelegate.samples.length != samples.length ||
      (samples.isNotEmpty &&
          oldDelegate.samples.isNotEmpty &&
          oldDelegate.samples.last != samples.last);
}
