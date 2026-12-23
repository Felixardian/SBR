// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

extension _SbrDashboardPage on _SbrHomePageState {
    Widget _buildHome(dynamic colors, SbrHomeSnapshot? snapshot,
        SbrProfileSummary? selectedProfile) {
      final running = snapshot?.runtimeStatus == 'Started';
      final busy = snapshot?.runtimeStatus == 'Starting' || snapshot?.runtimeStatus == 'Stopping';
      final total = (_traffic?.totalUp ?? 0) + (_traffic?.totalDown ?? 0);
      return ListView(
        key: const PageStorageKey('home'),
        padding: const EdgeInsets.fromLTRB(20, 12, 20, 32),
        children: [
          Row(
            children: [
              Container(
                width: 42, height: 42,
                decoration: BoxDecoration(
                  color: colors.primaryContainer,
                  borderRadius: BorderRadius.circular(14),
                ),
                child: Icon(material.Icons.hub_rounded, color: colors.onPrimaryContainer, size: 23),
              ),
              const SizedBox(width: 12),
              Expanded(child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text('SINGBOX R', style: TextStyle(
                    color: colors.onSurfaceVariant, fontSize: 10,
                    fontWeight: FontWeight.w800, letterSpacing: 1.8)),
                  const SizedBox(height: 2),
                  const Text('网络状态总览', style: TextStyle(
                    fontSize: 20, fontWeight: FontWeight.w800, letterSpacing: -0.5)),
                ],
              )),
              material.IconButton.filledTonal(
                tooltip: '刷新状态',
                onPressed: _connect,
                icon: const Icon(material.Icons.refresh_rounded),
              ),
            ],
          ),
          const SizedBox(height: 22),
          Container(
            decoration: BoxDecoration(
              gradient: LinearGradient(
                begin: Alignment.topLeft, end: Alignment.bottomRight,
                colors: running
                  ? [const Color(0xFF1769D2), const Color(0xFF1645A6)]
                  : [const Color(0xFF343D50), const Color(0xFF202938)],
              ),
              borderRadius: BorderRadius.circular(24),
              boxShadow: [
                BoxShadow(color: (running ? const Color(0xFF1769D2) : const Color(0xFF202938)).withValues(alpha: .22),
                  blurRadius: 22, offset: const Offset(0, 10)),
              ],
            ),
            padding: const EdgeInsets.all(20),
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Row(children: [
                Container(width: 9, height: 9, decoration: BoxDecoration(
                  color: running ? const Color(0xFF55E6A5) : const Color(0xFFFFC66D),
                  shape: BoxShape.circle,
                  boxShadow: [BoxShadow(color: (running ? const Color(0xFF55E6A5) : const Color(0xFFFFC66D)).withValues(alpha: .5), blurRadius: 8)],
                )),
                const SizedBox(width: 8),
                Text(snapshot == null ? (_loading ? '正在连接服务' : '状态不可用') : _statusLabel(snapshot.runtimeStatus),
                  style: const TextStyle(color: Color(0xFFEAF2FF), fontSize: 13, fontWeight: FontWeight.w700)),
                const Spacer(),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                  decoration: BoxDecoration(color: material.Colors.white.withValues(alpha: .13), borderRadius: BorderRadius.circular(30)),
                  child: Text(running ? 'PROTECTED' : 'DISCONNECTED',
                    style: const TextStyle(color: material.Colors.white, fontSize: 9, fontWeight: FontWeight.w800, letterSpacing: 1)),
                ),
              ]),
              const SizedBox(height: 22),
              Text(selectedProfile?.name ?? '尚未选择配置',
                maxLines: 1, overflow: TextOverflow.ellipsis,
                style: const TextStyle(color: material.Colors.white, fontSize: 22, fontWeight: FontWeight.w800, letterSpacing: -.4)),
              const SizedBox(height: 5),
              Text(running ? '代理服务正在保护此设备的网络连接' : '启动服务以开始代理网络流量',
                style: const TextStyle(color: Color(0xFFD5E4FF), fontSize: 12)),
              const SizedBox(height: 22),
              SizedBox(width: double.infinity, height: 48,
                child: material.FilledButton.icon(
                  style: material.FilledButton.styleFrom(
                    backgroundColor: material.Colors.white, foregroundColor: const Color(0xFF174FAE),
                    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
                  ),
                  onPressed: _serviceActionBusy || snapshot == null || busy ? null : _toggleService,
                  icon: Icon(running ? material.Icons.stop_rounded : material.Icons.play_arrow_rounded),
                  label: Text(_serviceActionBusy ? '正在处理…' : busy ? '状态切换中…' : running ? '停止代理服务' : '启动代理服务',
                    style: const TextStyle(fontWeight: FontWeight.w800)),
                ),
              ),
            ]),
          ),
          const SizedBox(height: 26),
          Row(crossAxisAlignment: CrossAxisAlignment.center, children: [
            const Expanded(child: Text('流量分析', style: TextStyle(fontSize: 17, fontWeight: FontWeight.w800, letterSpacing: -.3))),
            cupertino.CupertinoSlidingSegmentedControl<String>(
              groupValue: _trafficPeriod,
              children: const {
                'today': Padding(padding: EdgeInsets.symmetric(horizontal: 8), child: Text('日')),
                'week': Padding(padding: EdgeInsets.symmetric(horizontal: 8), child: Text('周')),
                'month': Padding(padding: EdgeInsets.symmetric(horizontal: 8), child: Text('月')),
              },
              onValueChanged: (period) {
                if (period == null || _trafficPeriod == period) return;
                setState(() => _trafficPeriod = period);
                unawaited(_loadTraffic(period));
              },
            ),
              segments: const [
                material.ButtonSegment(value: 'today', label: Text('日')),
                material.ButtonSegment(value: 'week', label: Text('周')),
                material.ButtonSegment(value: 'month', label: Text('月')),
              ],
              selected: {_trafficPeriod},
              onSelectionChanged: (value) {
                final period = value.first;
                if (_trafficPeriod == period) return;
                setState(() => _trafficPeriod = period);
                unawaited(_loadTraffic(period));
              },
            ),
          ]),
          const SizedBox(height: 12),
          material.Card(
            elevation: 0,
            color: colors.surfaceContainerLow,
            shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(22), side: BorderSide(color: colors.outlineVariant.withValues(alpha: .45))),
            child: Padding(padding: const EdgeInsets.all(18), child:
              _trafficLoading
                ? const SizedBox(height: 100, child: Center(child: material.CircularProgressIndicator()))
                : _trafficError != null
                  ? Padding(padding: const EdgeInsets.symmetric(vertical: 22), child: Text('流量数据暂时不可用：$_trafficError', style: TextStyle(color: colors.error)))
                  : _traffic?.available != true
                    ? Padding(padding: const EdgeInsets.symmetric(vertical: 22), child: Center(child: Text('暂无流量记录', style: TextStyle(color: colors.onSurfaceVariant))))
                    : Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                        Text('总流量', style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12, fontWeight: FontWeight.w600)),
                        const SizedBox(height: 5),
                        Text(_formatBytes(total), style: const TextStyle(fontSize: 30, fontWeight: FontWeight.w800, letterSpacing: -1)),
                        const SizedBox(height: 5),
                        Row(children: [
                          Icon(material.Icons.arrow_upward_rounded, size: 14, color: colors.primary),
                          Text(_formatBytes(_traffic!.totalUp), style: TextStyle(fontSize: 12, color: colors.onSurfaceVariant)),
                          const SizedBox(width: 16),
                          Icon(material.Icons.arrow_downward_rounded, size: 14, color: colors.tertiary),
                          Text(_formatBytes(_traffic!.totalDown), style: TextStyle(fontSize: 12, color: colors.onSurfaceVariant)),
                        ]),
                        const SizedBox(height: 18),
                        Row(children: [
                          Expanded(child: _trafficMetric('代理流量', _formatBytes(_traffic!.proxyUp + _traffic!.proxyDown), colors.primary, colors)),
                          Container(width: 1, height: 34, color: colors.outlineVariant),
                          const SizedBox(width: 18),
                          Expanded(child: _trafficMetric('直连流量', _formatBytes(_traffic!.directUp + _traffic!.directDown), colors.tertiary, colors)),
                        ]),
                        const SizedBox(height: 20),
                        _trafficDetails(colors),
                      ]),
            ),
          ),
          const SizedBox(height: 26),
          Row(children: [
            const Expanded(child: Text('代理策略', style: TextStyle(fontSize: 17, fontWeight: FontWeight.w800, letterSpacing: -.3))),
            material.TextButton(onPressed: () => setState(() => _selectedTab = 2),
              child: const Text('全部代理组')),
          ]),
          const SizedBox(height: 10),
          material.Card(
            elevation: 0,
            color: colors.surfaceContainerLow,
            shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(20), side: BorderSide(color: colors.outlineVariant.withValues(alpha: .45))),
            child: ListTile(
              contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
              leading: Container(width: 42, height: 42, decoration: BoxDecoration(
                color: colors.secondaryContainer, borderRadius: BorderRadius.circular(14)),
                child: Icon(material.Icons.alt_route_rounded, color: colors.onSecondaryContainer)),
              title: const Text('代理组与节点', style: TextStyle(fontWeight: FontWeight.w700)),
              subtitle: Text(snapshot == null ? '等待宿主数据' : '${snapshot.groups.groups.length} 个策略组'),
              trailing: const Icon(material.Icons.chevron_right_rounded),
              onTap: () => setState(() => _selectedTab = 2),
            ),
          ),
          if (_error != null) ...[
            const SizedBox(height: 16),
            material.Card(color: colors.errorContainer, elevation: 0, child: Padding(
              padding: const EdgeInsets.all(14), child: Row(children: [
                Icon(material.Icons.error_outline_rounded, color: colors.error),
                const SizedBox(width: 10), Expanded(child: Text('服务连接异常：$_error', style: TextStyle(color: colors.onErrorContainer, fontSize: 12))),
                material.TextButton(onPressed: _connect, child: const Text('重试')),
              ]),
            )),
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
