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

    Widget _exitRow(String label, SbrExitInfo? info) {
      const ink = Color(0xFFF2F6FF);
      const muted = Color(0xFF9BAAC2);
      const mint = Color(0xFF54D6C5);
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
            width: 40, height: 40,
            decoration: BoxDecoration(
              color: material.Colors.white.withValues(alpha: .08),
              shape: BoxShape.circle,
            ),
            alignment: Alignment.center,
            child: Text(info?.flagEmoji ?? '🌐',
                style: const TextStyle(fontSize: 20)),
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
                  style: const TextStyle(
                      color: ink, fontSize: 17, fontWeight: FontWeight.w700),
                ),
                const SizedBox(height: 2),
                Text(detail,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(color: muted, fontSize: 11)),
              ],
            ),
          ),
          if (info != null)
            Column(
              crossAxisAlignment: CrossAxisAlignment.end,
              children: [
                badge(info.typeLabel, muted),
                const SizedBox(height: 4),
                badge(
                  info.qualityLabel,
                  switch (info.qualityLabel) {
                    '优' => mint,
                    '良' => const Color(0xFF6CA9FF),
                    '差' => const Color(0xFFFF929A),
                    _ => muted,
                  },
                ),
              ],
            )
          else if (_exitLoading)
            const SizedBox(
              width: 16, height: 16,
              child: material.CircularProgressIndicator(strokeWidth: 2),
            ),
        ],
      );
    }

    Widget _exitPanel() {
      return GestureDetector(
        behavior: HitTestBehavior.opaque,
        // Tap to re-query, matching the compose status card.
        onTap: _exitLoading ? null : () => unawaited(_refreshExitInfo()),
        child: Container(
          padding: const EdgeInsets.all(12),
          decoration: BoxDecoration(
            color: material.Colors.white.withValues(alpha: .05),
            borderRadius: BorderRadius.circular(AppCorner.md),
            border: Border.all(
                color: material.Colors.white.withValues(alpha: .09)),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              _exitRow('国内', _exitDomestic),
              const SizedBox(height: 12),
              _exitRow('国外', _exitForeign),
              if (_exitFailed && !_exitLoading) ...[
                const SizedBox(height: 9),
                const Text('出口查询失败，点按重试',
                    style: TextStyle(color: Color(0xFF9BAAC2), fontSize: 11)),
              ],
            ],
          ),
        ),
      );
    }

    Widget _buildHome(dynamic colors, SbrHomeSnapshot? snapshot,
        SbrProfileSummary? selectedProfile) {
      final running = snapshot?.runtimeStatus == 'Started';
      _syncExitInfo(snapshot, selectedProfile);
      final busy = _serviceActionBusy || snapshot?.runtimeStatus == 'Starting' ||
          snapshot?.runtimeStatus == 'Stopping';
      final total = (_traffic?.totalUp ?? 0) + (_traffic?.totalDown ?? 0);
      const ink = Color(0xFFF2F6FF);
      const muted = Color(0xFF9BAAC2);
      const blue = Color(0xFF6CA9FF);
      const mint = Color(0xFF54D6C5);
      const panel = Color(0xFF141E2E);

      return ListView(
        key: const PageStorageKey('home'),
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 30),
        children: [
          // Connection control: Stash-inspired hierarchy with a restrained
          // liquid-glass treatment rather than a stack of opaque cards.
          Container(
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(AppCorner.xl),
              gradient: const LinearGradient(
                begin: Alignment.topLeft,
                end: Alignment.bottomRight,
                colors: [Color(0xFF233B5D), Color(0xFF14243A), Color(0xFF111B2B)],
              ),
              border: Border.all(color: const Color(0xFF8DBBFF).withValues(alpha: .24)),
              boxShadow: [
                BoxShadow(color: const Color(0xFF397FE8).withValues(alpha: .16),
                    blurRadius: 28, offset: const Offset(0, 12)),
              ],
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Container(
                      width: 38, height: 38,
                      decoration: BoxDecoration(
                        color: material.Colors.white.withValues(alpha: .10),
                        borderRadius: BorderRadius.circular(13),
                        border: Border.all(color: material.Colors.white.withValues(alpha: .12)),
                      ),
                      child: const Icon(material.Icons.hub_rounded, color: Color(0xFFB9D8FF), size: 21),
                    ),
                    const SizedBox(width: 11),
                    Expanded(
                      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                        const Text('SINGBOX R', style: TextStyle(
                          color: Color(0xFFB6C9E4), fontSize: 10,
                          fontWeight: FontWeight.w800, letterSpacing: 1.8)),
                        const SizedBox(height: 2),
                        Text(selectedProfile?.name ?? '尚未选择配置',
                          maxLines: 1, overflow: TextOverflow.ellipsis,
                          style: const TextStyle(color: ink, fontSize: 14, fontWeight: FontWeight.w600)),
                      ]),
                    ),
                    GestureDetector(
                      onTap: _connect,
                      child: Container(
                        padding: const EdgeInsets.all(9),
                        decoration: BoxDecoration(
                          color: material.Colors.white.withValues(alpha: .09),
                          shape: BoxShape.circle,
                          border: Border.all(color: material.Colors.white.withValues(alpha: .12)),
                        ),
                        child: const Icon(material.Icons.refresh_rounded, color: Color(0xFFD9E8FF), size: 18),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 25),
                Row(
                  crossAxisAlignment: CrossAxisAlignment.center,
                  children: [
                    Container(
                      width: 9, height: 9,
                      decoration: BoxDecoration(
                        color: running ? mint : const Color(0xFF8291A8),
                        shape: BoxShape.circle,
                        boxShadow: running ? [BoxShadow(color: mint.withValues(alpha: .55), blurRadius: 12)] : const [],
                      ),
                    ),
                    const SizedBox(width: 9),
                    Text(
                      snapshot == null ? (_loading ? '正在连接服务…' : '状态不可用') : _statusLabel(snapshot.runtimeStatus),
                      style: const TextStyle(color: ink, fontSize: 19, fontWeight: FontWeight.w700),
                    ),
                    const Spacer(),
                    Container(
                      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                      decoration: BoxDecoration(
                        color: (running ? mint : material.Colors.white).withValues(alpha: .10),
                        borderRadius: BorderRadius.circular(20),
                        border: Border.all(color: (running ? mint : material.Colors.white).withValues(alpha: .22)),
                      ),
                      child: Text(running ? 'PROTECTED' : 'OFFLINE',
                        style: TextStyle(color: running ? mint : const Color(0xFFB6C2D4),
                          fontSize: 9, fontWeight: FontWeight.w800, letterSpacing: 1.1)),
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                Text(
                  snapshot == null ? '正在获取运行状态' : (running ? '网络流量正在受到代理规则保护' : '启动服务以接管设备网络流量'),
                  style: const TextStyle(color: muted, fontSize: 12),
                ),
                // Dual exit IPs only while running; stopped hides both.
                if (running) ...[
                  const SizedBox(height: 14),
                  _exitPanel(),
                ],
                const SizedBox(height: 18),
                SizedBox(
                  width: double.infinity,
                  child: material.FilledButton.icon(
                    onPressed: busy || snapshot == null ? null : _toggleService,
                    style: material.FilledButton.styleFrom(
                      backgroundColor: running ? const Color(0xFF26364C) : mint,
                      foregroundColor: running ? ink : const Color(0xFF09211F),
                      disabledBackgroundColor: const Color(0xFF35445A),
                      disabledForegroundColor: const Color(0xFF9BAAC2),
                      padding: const EdgeInsets.symmetric(vertical: 14),
                      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(AppCorner.md)),
                    ),
                    icon: Icon(running ? material.Icons.stop_rounded : material.Icons.play_arrow_rounded, size: 19),
                    label: Text(
                      _serviceActionBusy ? '正在处理…' :
                      snapshot?.runtimeStatus == 'Starting' ? '正在启动…' :
                      snapshot?.runtimeStatus == 'Stopping' ? '正在停止…' :
                      running ? '停止代理服务' : '启动代理服务',
                      style: const TextStyle(fontSize: 14, fontWeight: FontWeight.w700),
                    ),
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 24),
          Row(
            children: [
              const Expanded(child: Text('流量概览', style: TextStyle(
                color: ink, fontSize: 17, fontWeight: FontWeight.w800, letterSpacing: -.3))),
              Container(
                padding: const EdgeInsets.all(3),
                decoration: BoxDecoration(color: panel, borderRadius: BorderRadius.circular(13),
                  border: Border.all(color: const Color(0xFF34445B))),
                child: Row(children: [
                  for (final entry in const [('today', '日'), ('week', '周'), ('month', '月')])
                    GestureDetector(
                      behavior: HitTestBehavior.opaque,
                      onTap: () {
                        if (_trafficPeriod == entry.$1) return;
                        setState(() => _trafficPeriod = entry.$1);
                        unawaited(_loadTraffic(entry.$1));
                      },
                      child: AnimatedContainer(
                        duration: const Duration(milliseconds: 200),
                        curve: Curves.easeOutCubic,
                        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 7),
                        decoration: BoxDecoration(
                          color: _trafficPeriod == entry.$1 ? const Color(0xFF2B4A70) : material.Colors.transparent,
                          borderRadius: BorderRadius.circular(10)),
                        child: Text(entry.$2, style: TextStyle(fontSize: 12,
                          color: _trafficPeriod == entry.$1 ? const Color(0xFFDCEBFF) : muted,
                          fontWeight: _trafficPeriod == entry.$1 ? FontWeight.w700 : FontWeight.w500)),
                      ),
                    ),
                ]),
              ),
            ],
          ),
          const SizedBox(height: 11),
          Container(
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(
              color: panel,
              borderRadius: BorderRadius.circular(AppCorner.xl),
              border: Border.all(color: const Color(0xFF34445B).withValues(alpha: .8)),
              gradient: const LinearGradient(begin: Alignment.topLeft, end: Alignment.bottomRight,
                colors: [Color(0xFF1B2A40), Color(0xFF121C2B)]),
            ),
            child: _trafficLoading
              ? const SizedBox(height: 110, child: Center(child: material.CircularProgressIndicator(strokeWidth: 2)))
              : _trafficError != null
                ? Padding(padding: const EdgeInsets.symmetric(vertical: 22),
                    child: Text('流量数据暂时不可用：$_trafficError', style: const TextStyle(color: Color(0xFFFF929A), fontSize: 12)))
                : _traffic?.available != true
                  ? const Padding(padding: EdgeInsets.symmetric(vertical: 22),
                      child: Center(child: Text('暂无流量记录，运行服务后开始统计', style: TextStyle(color: muted, fontSize: 12))))
                  : Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                      const Text('累计流量', style: TextStyle(color: muted, fontSize: 11, fontWeight: FontWeight.w600)),
                      const SizedBox(height: 5),
                      Text(_formatBytes(total), style: const TextStyle(
                        color: ink, fontSize: 40, fontWeight: FontWeight.w800, letterSpacing: -1.1)),
                      const SizedBox(height: 8),
                      Row(children: [
                        const Icon(material.Icons.arrow_upward_rounded, size: 14, color: blue),
                        const SizedBox(width: 4),
                        Text(_formatBytes(_traffic!.totalUp), style: const TextStyle(color: muted, fontSize: 12)),
                        const SizedBox(width: 18),
                        const Icon(material.Icons.arrow_downward_rounded, size: 14, color: mint),
                        const SizedBox(width: 4),
                        Text(_formatBytes(_traffic!.totalDown), style: const TextStyle(color: muted, fontSize: 12)),
                      ]),
                      const SizedBox(height: 18),
                      Row(children: [
                        Expanded(child: _trafficMetric('代理流量',
                          _formatBytes(_traffic!.proxyUp + _traffic!.proxyDown), blue, colors)),
                        Container(width: 1, height: 34, color: const Color(0xFF35465D)),
                        const SizedBox(width: 18),
                        Expanded(child: _trafficMetric('直连流量',
                          _formatBytes(_traffic!.directUp + _traffic!.directDown), mint, colors)),
                      ]),
                      const SizedBox(height: 20),
                      _trafficDetails(colors),
                    ]),
          ),
          const SizedBox(height: 24),
          Row(children: [
            const Expanded(child: Text('代理策略', style: TextStyle(
              color: ink, fontSize: 17, fontWeight: FontWeight.w800, letterSpacing: -.3))),
            material.TextButton(
              onPressed: () => setState(() => _selectedTab = 2),
              child: const Text('全部代理组'),
            ),
          ]),
          const SizedBox(height: 9),
          GestureDetector(
            behavior: HitTestBehavior.opaque,
            onTap: () => setState(() => _selectedTab = 2),
            child: Container(
              padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
              decoration: BoxDecoration(
                color: panel,
                borderRadius: BorderRadius.circular(AppCorner.lg),
                border: Border.all(color: const Color(0xFF34445B)),
              ),
              child: Row(children: [
                Container(width: 40, height: 40,
                  decoration: BoxDecoration(color: const Color(0xFF263D5B), borderRadius: BorderRadius.circular(13)),
                  child: const Icon(material.Icons.alt_route_rounded, color: blue, size: 20)),
                const SizedBox(width: 12),
                Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                  const Text('代理组与节点', style: TextStyle(color: ink, fontSize: 14, fontWeight: FontWeight.w700)),
                  const SizedBox(height: 3),
                  Text(snapshot == null ? '等待宿主数据' : '${snapshot.groups.groups.length} 个代理组',
                    style: const TextStyle(color: muted, fontSize: 11)),
                ])),
                const Icon(material.Icons.chevron_right_rounded, color: muted),
              ]),
            ),
          ),
          if (_error != null) ...[
            const SizedBox(height: 14),
            Container(
              padding: const EdgeInsets.all(12),
              decoration: BoxDecoration(color: const Color(0xFF3A202A),
                borderRadius: BorderRadius.circular(AppCorner.md), border: Border.all(color: const Color(0xFF75414C))),
              child: Row(children: [
                const Icon(material.Icons.error_outline_rounded, color: Color(0xFFFF929A), size: 19),
                const SizedBox(width: 9),
                Expanded(child: Text('宿主连接异常：$_error',
                  style: const TextStyle(color: Color(0xFFFFB3B8), fontSize: 11))),
                material.TextButton(onPressed: _connect, child: const Text('重试')),
              ]),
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
              style: const TextStyle(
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
      final rows = traffic.ranking(categories[_trafficRankTab]).take(8).toList();
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (buckets.isNotEmpty) ...[
            Text(_trafficPeriod == 'today' ? '今日时段流量' : (_trafficPeriod == 'week' ? '近 7 天' : '本月每日'),
              style: TextStyle(fontSize: 13, color: colors.onSurfaceVariant, fontWeight: FontWeight.w600)),
            const SizedBox(height: 12),
            SizedBox(
              height: 112,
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
          const SizedBox(height: 14),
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
          if (rows.isEmpty)
            Text('暂无排行数据', style: TextStyle(fontSize: 12, color: colors.onSurfaceVariant))
          else
            for (var i = 0; i < rows.length; i++)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 6),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(children: [
                      Expanded(child: Text(rows[i].name, maxLines: 1, overflow: TextOverflow.ellipsis,
                        style: const TextStyle(fontSize: 12))),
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
      );
    }
}
