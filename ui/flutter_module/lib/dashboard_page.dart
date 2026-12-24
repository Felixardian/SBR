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

    // ---- Clash modes (read-only preview capsule) ----
    // Modes come from the selected profile's actual clash_mode rules;
    // Rule is always first/default and no Global/Direct is injected.
    // Switching is not wired in .32, so the capsule only displays.
    void _syncModes(SbrProfileSummary? profile) {
      final id = profile?.id;
      if (id == _modeProfileId) return;
      _modeProfileId = id;
      _modes = const ['Rule'];
      _currentMode = 'Rule';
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
            if (mode is String && mode.isNotEmpty && mode != 'Rule' &&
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
        if (decoded is Map) {
          collect(decoded['route']);
          collect(decoded['dns']);
          final clashApi = (decoded['experimental'] as Map?)?['clash_api'];
          if (clashApi is Map && clashApi['default_mode'] is String) {
            defaultMode = clashApi['default_mode'] as String;
          }
        }
        final modes = ['Rule', ...found];
        setState(() {
          _modes = modes;
          _currentMode =
              defaultMode != null && modes.contains(defaultMode)
                  ? defaultMode
                  : 'Rule';
        });
      } catch (_) {
        // Keep the Rule-only capsule; config read errors surface
        // on the profiles page, not as a home banner.
      }
    }

    Widget _modeCapsule(dynamic colors) {
      return Container(
        padding: const EdgeInsets.all(3),
        decoration: BoxDecoration(
          color: colors.surfaceContainerHigh,
          borderRadius: BorderRadius.circular(999),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            for (final mode in _modes)
              Container(
                padding:
                    const EdgeInsets.symmetric(horizontal: 11, vertical: 5),
                decoration: BoxDecoration(
                  color: mode == _currentMode
                      ? colors.surfaceContainer
                      : material.Colors.transparent,
                  borderRadius: BorderRadius.circular(999),
                  boxShadow: mode == _currentMode
                      ? [
                          BoxShadow(
                            color: material.Colors.black
                                .withValues(alpha: .10),
                            blurRadius: 6,
                            offset: const Offset(0, 1),
                          ),
                        ]
                      : const [],
                ),
                child: Text(
                  mode,
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: mode == _currentMode
                        ? FontWeight.w700
                        : FontWeight.w500,
                    color: mode == _currentMode
                        ? colors.onSurface
                        : colors.onSurfaceVariant,
                  ),
                ),
              ),
          ],
        ),
      );
    }

    Widget _exitRow(dynamic colors, String label, SbrExitInfo? info) {
      final detail = <String>[
        label,
        if (info != null)
          [info.country, info.city].where((v) => v.isNotEmpty).join(' · '),
        if (info != null && info.org.isNotEmpty) info.org,
      ].where((v) => v.isNotEmpty).join(' · ');
      Widget badge(String text, Color color) => Container(
            padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
            decoration: BoxDecoration(
              color: color.withValues(alpha: .14),
              borderRadius: BorderRadius.circular(999),
            ),
            child: Text(text,
                style: TextStyle(
                    color: color, fontSize: 10, fontWeight: FontWeight.w600)),
          );
      return Row(
        children: [
          Container(
            width: 38,
            height: 38,
            decoration: BoxDecoration(
              color: colors.surfaceContainerHigh,
              shape: BoxShape.circle,
            ),
            alignment: Alignment.center,
            child: Icon(material.Icons.public_rounded,
                color: colors.onSurfaceVariant, size: 20),
          ),
          const SizedBox(width: 11),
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
                      fontSize: 16,
                      fontWeight: FontWeight.w700),
                ),
                const SizedBox(height: 2),
                Text(detail,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                        color: colors.onSurfaceVariant, fontSize: 11)),
              ],
            ),
          ),
          if (info != null)
            Column(
              crossAxisAlignment: CrossAxisAlignment.end,
              children: [
                badge(info.typeLabel, colors.onSurfaceVariant),
                const SizedBox(height: 4),
                badge(
                  info.qualityLabel,
                  switch (info.qualityLabel) {
                    '优' => const Color(0xFF34C759),
                    '良' => const Color(0xFF007AFF),
                    '差' => const Color(0xFFFF3B30),
                    _ => colors.onSurfaceVariant,
                  },
                ),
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

    Widget _card(dynamic colors, Widget child,
        {EdgeInsets padding = const EdgeInsets.all(16)}) {
      return Container(
        padding: padding,
        decoration: BoxDecoration(
          color: colors.surfaceContainer,
          borderRadius: BorderRadius.circular(20),
        ),
        child: child,
      );
    }

    Widget _buildHome(dynamic colors, SbrHomeSnapshot? snapshot,
        SbrProfileSummary? selectedProfile) {
      final running = snapshot?.runtimeStatus == 'Started';
      _syncExitInfo(snapshot, selectedProfile);
      _syncModes(selectedProfile);
      final busy = _serviceActionBusy ||
          snapshot?.runtimeStatus == 'Starting' ||
          snapshot?.runtimeStatus == 'Stopping';
      final total = (_traffic?.totalUp ?? 0) + (_traffic?.totalDown ?? 0);
      const blue = Color(0xFF007AFF);
      const green = Color(0xFF34C759);

      Widget gridItem(IconData icon, Color tint, String label,
          VoidCallback onTap) {
        return GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: onTap,
          child: _card(
            colors,
            Column(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Container(
                  width: 40,
                  height: 40,
                  decoration:
                      BoxDecoration(color: tint, shape: BoxShape.circle),
                  child: Icon(icon, color: material.Colors.white, size: 20),
                ),
                const SizedBox(height: 8),
                Text(label,
                    style: TextStyle(
                        color: colors.onSurface,
                        fontSize: 13,
                        fontWeight: FontWeight.w600)),
              ],
            ),
            padding: const EdgeInsets.symmetric(vertical: 14),
          ),
        );
      }

      return ListView(
        key: const PageStorageKey('home'),
        padding: const EdgeInsets.fromLTRB(16, 10, 16, 24),
        children: [
          // Top row: config name (tap -> config list) on the left,
          // Rule capsule + start switch on the right.
          Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              Expanded(
                child: GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: () => setState(() => _selectedTab = 1),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text('当前配置',
                          style: TextStyle(
                              color: colors.onSurfaceVariant, fontSize: 11)),
                      const SizedBox(height: 2),
                      Row(
                        children: [
                          Flexible(
                            child: Text(
                              selectedProfile?.name ?? '尚未选择配置',
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(
                                  color: colors.onSurface,
                                  fontSize: 19,
                                  fontWeight: FontWeight.w800),
                            ),
                          ),
                          Icon(material.Icons.chevron_right_rounded,
                              color: colors.onSurfaceVariant, size: 19),
                        ],
                      ),
                    ],
                  ),
                ),
              ),
              const SizedBox(width: 8),
              _modeCapsule(colors),
              const SizedBox(width: 6),
              Switch(
                value: running,
                semanticLabel: running ? '停止代理服务' : '启动代理服务',
                onChanged: busy || snapshot == null
                    ? null
                    : (_) => unawaited(_toggleService()),
              ),
            ],
          ),
          const SizedBox(height: 14),
          // Status card: dual exit IPs only while running.
          _card(
            colors,
            Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Container(
                      width: 9,
                      height: 9,
                      decoration: BoxDecoration(
                        color: running ? green : colors.onSurfaceVariant,
                        shape: BoxShape.circle,
                      ),
                    ),
                    const SizedBox(width: 8),
                    Text(
                      snapshot == null
                          ? (_loading ? '正在连接服务…' : '状态不可用')
                          : _statusLabel(snapshot.runtimeStatus),
                      style: TextStyle(
                          color: colors.onSurface,
                          fontSize: 17,
                          fontWeight: FontWeight.w700),
                    ),
                    const Spacer(),
                    Text(
                      busy
                          ? (_serviceActionBusy
                              ? '正在处理…'
                              : snapshot?.runtimeStatus == 'Starting'
                                  ? '正在启动…'
                                  : '正在停止…')
                          : running
                              ? '代理规则生效中'
                              : '点右上开关启动',
                      style: TextStyle(
                          color: colors.onSurfaceVariant, fontSize: 12),
                    ),
                  ],
                ),
                if (running) ...[
                  const SizedBox(height: 14),
                  GestureDetector(
                    behavior: HitTestBehavior.opaque,
                    onTap: _exitLoading
                        ? null
                        : () => unawaited(_refreshExitInfo()),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        _exitRow(colors, '国内', _exitDomestic),
                        Padding(
                          padding: const EdgeInsets.symmetric(vertical: 11),
                          child: Container(
                              height: 1, color: colors.outlineVariant),
                        ),
                        _exitRow(colors, '国外', _exitForeign),
                        if (_exitFailed && !_exitLoading) ...[
                          const SizedBox(height: 9),
                          Text('出口查询失败，点按重试',
                              style: TextStyle(
                                  color: colors.onSurfaceVariant,
                                  fontSize: 11)),
                        ],
                      ],
                    ),
                  ),
                ],
              ],
            ),
          ),
          const SizedBox(height: 12),
          // Four full-screen entries: 规则 / DNS / 连接 / 日志.
          Row(
            children: [
              Expanded(
                  child: gridItem(
                      material.Icons.alt_route_rounded,
                      const Color(0xFF007AFF),
                      '规则',
                      () => unawaited(
                          _SbrProfileDomain(this)._openRouteRulesEditor()))),
              const SizedBox(width: 10),
              Expanded(
                  child: gridItem(material.Icons.dns_rounded,
                      const Color(0xFF34C759), 'DNS',
                      () => unawaited(_SbrProfileDomain(this)._openDnsEditor()))),
              const SizedBox(width: 10),
              Expanded(
                  child: gridItem(
                      material.Icons.swap_horiz_rounded,
                      const Color(0xFFFF9500),
                      '连接', () {
                _moreFromSettings = false;
                setState(() => _selectedTab = 3);
                unawaited(_SbrMorePage(this)._openMoreRoute('connections'));
              })),
              const SizedBox(width: 10),
              Expanded(
                  child: gridItem(material.Icons.article_rounded,
                      const Color(0xFFAF52DE), '日志', () {
                _moreFromSettings = false;
                setState(() => _selectedTab = 3);
                unawaited(_SbrMorePage(this)._openMoreRoute('logs'));
              })),
            ],
          ),
          const SizedBox(height: 12),
          // Traffic big number (cumulative for the period; there is
          // no realtime speed channel in .32, so nothing is faked).
          _card(
            colors,
            Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Expanded(
                      child: Text('流量',
                          style: TextStyle(
                              color: colors.onSurface,
                              fontSize: 15,
                              fontWeight: FontWeight.w700)),
                    ),
                    Container(
                      padding: const EdgeInsets.all(3),
                      decoration: BoxDecoration(
                        color: colors.surfaceContainerHigh,
                        borderRadius: BorderRadius.circular(999),
                      ),
                      child: Row(children: [
                        for (final entry in const [
                          ('today', '日'),
                          ('week', '周'),
                          ('month', '月')
                        ])
                          GestureDetector(
                            behavior: HitTestBehavior.opaque,
                            onTap: () {
                              if (_trafficPeriod == entry.$1) return;
                              setState(() => _trafficPeriod = entry.$1);
                              unawaited(_loadTraffic(entry.$1));
                            },
                            child: Container(
                              padding: const EdgeInsets.symmetric(
                                  horizontal: 12, vertical: 5),
                              decoration: BoxDecoration(
                                color: _trafficPeriod == entry.$1
                                    ? colors.surfaceContainer
                                    : material.Colors.transparent,
                                borderRadius: BorderRadius.circular(999),
                              ),
                              child: Text(entry.$2,
                                  style: TextStyle(
                                      fontSize: 12,
                                      color: _trafficPeriod == entry.$1
                                          ? colors.onSurface
                                          : colors.onSurfaceVariant,
                                      fontWeight:
                                          _trafficPeriod == entry.$1
                                              ? FontWeight.w700
                                              : FontWeight.w500)),
                            ),
                          ),
                      ]),
                    ),
                  ],
                ),
                const SizedBox(height: 10),
                if (_trafficLoading)
                  const SizedBox(
                      height: 84,
                      child: Center(
                          child: material.CircularProgressIndicator(
                              strokeWidth: 2)))
                else if (_trafficError != null)
                  Padding(
                      padding: const EdgeInsets.symmetric(vertical: 18),
                      child: Text('流量数据暂时不可用：$_trafficError',
                          style: TextStyle(
                              color: colors.error, fontSize: 12)))
                else if (_traffic?.available != true)
                  Padding(
                      padding: const EdgeInsets.symmetric(vertical: 18),
                      child: Center(
                          child: Text('暂无流量记录，运行服务后开始统计',
                              style: TextStyle(
                                  color: colors.onSurfaceVariant,
                                  fontSize: 12))))
                else ...[
                  Text('累计流量',
                      style: TextStyle(
                          color: colors.onSurfaceVariant,
                          fontSize: 11,
                          fontWeight: FontWeight.w600)),
                  const SizedBox(height: 3),
                  Text(_formatBytes(total),
                      style: TextStyle(
                          color: colors.onSurface,
                          fontSize: 34,
                          fontWeight: FontWeight.w800,
                          letterSpacing: -1)),
                  const SizedBox(height: 7),
                  Row(children: [
                    const Icon(material.Icons.arrow_upward_rounded,
                        size: 14, color: blue),
                    const SizedBox(width: 4),
                    Text(_formatBytes(_traffic!.totalUp),
                        style: TextStyle(
                            color: colors.onSurfaceVariant, fontSize: 12)),
                    const SizedBox(width: 18),
                    const Icon(material.Icons.arrow_downward_rounded,
                        size: 14, color: green),
                    const SizedBox(width: 4),
                    Text(_formatBytes(_traffic!.totalDown),
                        style: TextStyle(
                            color: colors.onSurfaceVariant, fontSize: 12)),
                  ]),
                  const SizedBox(height: 12),
                  Row(children: [
                    Expanded(
                        child: _trafficMetric(
                            '代理流量',
                            _formatBytes(
                                _traffic!.proxyUp + _traffic!.proxyDown),
                            blue,
                            colors)),
                    Container(
                        width: 1, height: 32, color: colors.outlineVariant),
                    const SizedBox(width: 18),
                    Expanded(
                        child: _trafficMetric(
                            '直连流量',
                            _formatBytes(
                                _traffic!.directUp + _traffic!.directDown),
                            green,
                            colors)),
                  ]),
                  const SizedBox(height: 12),
                  _trafficDetails(colors),
                ],
              ],
            ),
          ),
          if (_error != null) ...[
            const SizedBox(height: 12),
            _card(
              colors,
              Row(children: [
                Icon(material.Icons.error_outline_rounded,
                    color: colors.error, size: 19),
                const SizedBox(width: 9),
                Expanded(
                    child: Text('宿主连接异常：$_error',
                        style: TextStyle(color: colors.error, fontSize: 11))),
                material.TextButton(
                    onPressed: _connect, child: const Text('重试')),
              ]),
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 6),
            ),
          ],
        ],
      );
    }

    Widget _trafficMetric(String label, String value, Color accent,
        dynamic colors) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label,
              style: TextStyle(color: accent, fontSize: 12)),
          const SizedBox(height: 4),
          Text(value,
              style: TextStyle(
                  color: colors.onSurface,
                  fontSize: 17, fontWeight: FontWeight.w600)),
        ],
      );
    }
  
    Widget _trafficDetails(dynamic colors) {
      final traffic = _traffic!;
      final buckets = traffic.buckets;
      final maxBucket = buckets.fold<int>(1, (maximum, item) {
        final value = item.proxy + item.direct;
        return value > maximum ? value : maximum;
      });
      const categories = ['APP', 'HOST', 'POLICY'];
      final allRows = traffic.ranking(categories[_trafficRankTab]);
      final rows = allRows.where((r) => r.name.trim().isNotEmpty && r.name.toLowerCase() != 'unknown').take(5).toList();
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (buckets.isNotEmpty) ...[
            Text(_trafficPeriod == 'today' ? '今日时段流量' : (_trafficPeriod == 'week' ? '近 7 天' : '本月每日'),
              style: TextStyle(fontSize: 13, color: colors.onSurfaceVariant, fontWeight: FontWeight.w600)),
            const SizedBox(height: 12),
            SizedBox(
              height: 72,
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
                                  heightFactor: ((bucket.proxy + bucket.direct) / maxBucket).clamp(0.0, 1.0),
                                  child: Column(
                                    mainAxisAlignment: MainAxisAlignment.end,
                                    children: [
                                      if (bucket.proxy > 0)
                                        Expanded(flex: bucket.proxy, child: Container(color: colors.primary, width: double.infinity)),
                                      if (bucket.direct > 0)
                                        Expanded(flex: bucket.direct, child: Container(color: colors.tertiary, width: double.infinity)),
                                    ],
                                  ),
                                ),
                              ),
                            ),
                            const SizedBox(height: 5),
                            Text(bucket.label, maxLines: 1, overflow: TextOverflow.clip,
                              style: TextStyle(fontSize: 9, color: colors.onSurfaceVariant)),
                          ],
                        ),
                      ),
                    ),
                ],
              ),
            ),
          ],
          if (rows.isNotEmpty) ...[
          const SizedBox(height: 12),
          Text('流量排行', style: TextStyle(fontSize: 13, color: colors.onSurfaceVariant, fontWeight: FontWeight.w600)),
          const SizedBox(height: 8),
          Row(
            children: [
              for (var i = 0; i < categories.length; i++)
                Expanded(
                  child: GestureDetector(
                    behavior: HitTestBehavior.opaque,
                    onTap: () => setState(() => _trafficRankTab = i),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(vertical: 8),
                      child: Center(child: Text(['应用', '域名', '节点'][i],
                        style: TextStyle(fontSize: 12,
                          color: _trafficRankTab == i ? colors.primary : colors.onSurfaceVariant,
                          fontWeight: _trafficRankTab == i ? FontWeight.w700 : FontWeight.normal))),
                    ),
                  ),
                ),
            ],
          ),
            for (var i = 0; i < rows.length; i++)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 6),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(children: [
                      Expanded(child: Text(rows[i].name, maxLines: 1, overflow: TextOverflow.ellipsis,
                        style: TextStyle(fontSize: 12, color: colors.onSurface))),
                      Text(_formatBytes(rows[i].up + rows[i].down),
                        style: TextStyle(fontSize: 11, color: colors.onSurfaceVariant)),
                    ]),
                    const SizedBox(height: 4),
                    ClipRRect(
                      borderRadius: BorderRadius.circular(4),
                      child: LinearProgressIndicator(
                        value: (rows[i].up + rows[i].down) /
                          (rows.first.up + rows.first.down).clamp(1, 0x7fffffffffffffff),
                        minHeight: 4,
                        backgroundColor: colors.surfaceContainerHighest,
                      ),
                    ),
                  ],
                ),
              ),
          ],
        ],
      );
    }
}
