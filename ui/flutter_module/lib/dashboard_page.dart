// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

extension _SbrDashboardPage on _SbrHomePageState {
    Widget _buildHome(dynamic colors, SbrHomeSnapshot? snapshot,
        SbrProfileSummary? selectedProfile) {
      return ListView(
        key: const PageStorageKey('home'),
        padding: const EdgeInsets.fromLTRB(20, 8, 20, 28),
        children: [
          _SbrMorePage(this)._sectionLabel('服务状态', colors),
          const SizedBox(height: 10),
          Surface(
            color: colors.surfaceContainer,
            child: Padding(
              padding: const EdgeInsets.all(18),
              child: Row(
                children: [
                  Container(
                    width: 10,
                    height: 10,
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      color: snapshot?.runtimeStatus == 'Started'
                          ? const Color(0xFF30C878)
                          : colors.onSurfaceVariant,
                    ),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          snapshot == null
                              ? (_loading ? '正在连接宿主…' : '状态不可用')
                              : _statusLabel(snapshot.runtimeStatus),
                          style: const TextStyle(
                              fontSize: 18, fontWeight: FontWeight.w700),
                        ),
                        const SizedBox(height: 3),
                        Text(
                          selectedProfile?.name ?? '尚未选择配置',
                          style: TextStyle(
                              color: colors.onSurfaceVariant, fontSize: 13),
                        ),
                      ],
                    ),
                  ),
                  material.TextButton(
                    onPressed: _serviceActionBusy ||
                            snapshot == null ||
                            snapshot.runtimeStatus == 'Starting' ||
                            snapshot.runtimeStatus == 'Stopping'
                        ? null
                        : _toggleService,
                    child: Text(
                      _serviceActionBusy
                          ? '处理中…'
                          : snapshot?.runtimeStatus == 'Started'
                              ? '停止'
                              : snapshot?.runtimeStatus == 'Starting'
                                  ? '启动中…'
                                  : snapshot?.runtimeStatus == 'Stopping'
                                      ? '停止中…'
                                      : '启动',
                    ),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 24),
          _SbrMorePage(this)._sectionLabel('流量统计', colors),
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
              padding: const EdgeInsets.all(18),
              child: _trafficLoading
                  ? const Text('正在读取流量统计…')
                  : _trafficError != null
                      ? Text('流量统计暂时不可用：$_trafficError',
                          style: TextStyle(color: colors.error))
                      : _traffic?.available != true
                          ? Text('暂无记账数据，运行服务后开始统计',
                              style: TextStyle(
                                  color: colors.onSurfaceVariant))
                          : Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  _formatBytes(
                                      _traffic!.totalUp + _traffic!.totalDown),
                                  style: const TextStyle(
                                      fontSize: 30,
                                      fontWeight: FontWeight.w700,
                                      letterSpacing: -0.8),
                                ),
                                const SizedBox(height: 5),
                                Text(
                                  '↑ ${_formatBytes(_traffic!.totalUp)}   ↓ ${_formatBytes(_traffic!.totalDown)}',
                                  style: TextStyle(
                                      color: colors.onSurfaceVariant,
                                      fontSize: 13),
                                ),
                                const SizedBox(height: 18),
                                Row(
                                  children: [
                                    Expanded(
                                      child: _trafficMetric(
                                        '代理流量',
                                        _formatBytes(_traffic!.proxyUp + _traffic!.proxyDown),
                                        colors.primary, colors,
                                      ),
                                    ),
                                    Expanded(
                                      child: _trafficMetric(
                                        '直连流量',
                                        _formatBytes(_traffic!.directUp + _traffic!.directDown),
                                        colors.onSurfaceVariant, colors,
                                      ),
                                    ),
                                  ],
                                ),
                                const SizedBox(height: 22),
                                _trafficDetails(colors),
                              ],
                            ),
            ),
          ),
          const SizedBox(height: 24),
          _SbrMorePage(this)._sectionLabel('代理组', colors),
          const SizedBox(height: 10),
          Surface(
            color: colors.surfaceContainer,
            child: ListRow(
              title: const Text('代理组与节点'),
              subtitle: Text(snapshot == null
                  ? '等待宿主数据'
                  : '${snapshot.groups.groups.length} 个代理组'),
              trailing: Text('查看',
                  style: TextStyle(color: colors.primary)),
            ),
          ),
          const SizedBox(height: 8),
          GestureDetector(
            behavior: HitTestBehavior.opaque,
            onTap: () => setState(() => _selectedTab = 2),
            child: Padding(
              padding: const EdgeInsets.symmetric(vertical: 12),
              child: Text('查看代理组 →',
                  style: TextStyle(color: colors.primary, fontSize: 13)),
            ),
          ),
          if (_error != null) ...[
            const SizedBox(height: 14),
            Text('宿主连接或数据读取失败：$_error',
                style: TextStyle(color: colors.error, fontSize: 12)),
            GestureDetector(
              onTap: _connect,
              child: Padding(
                padding: const EdgeInsets.symmetric(vertical: 10),
                child: Text('重新连接',
                    style: TextStyle(color: colors.primary)),
              ),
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
