// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

const _defaultCards = [
  'connection',
  'proxy',
  'mode',
  'network',
  'insights',
  'traffic',
  'logs',
  'memory',
];
const _cardLabels = {
  'connection': '连接',
  'proxy': '代理',
  'mode': '出站',
  'network': '网络',
  'insights': '规则 / DNS',
  'traffic': '流量统计',
  'logs': '日志',
  'memory': '内存信息',
};

List<String> parseDashboardLayout(Object? value) {
  if (value is! String) return _defaultCards;
  final ids = value.split(',').where(_cardLabels.containsKey).toSet().toList();
  return ids.isEmpty && value.isNotEmpty ? _defaultCards : ids;
}

class _HomeMeter {
  const _HomeMeter({
    this.up,
    this.down,
    this.uploadRate,
    this.downloadRate,
    this.at = 0,
    this.cache,
    this.ms,
    this.failed,
    this.upHistory = const [],
    this.downHistory = const [],
  });
  final int? up, down, uploadRate, downloadRate, cache, ms;
  // Real sampled rates only (1 s cadence, capped); empty until the
  // second sample of a session. Never synthesised.
  final List<int> upHistory, downHistory;
  final int at;
  final bool? failed;

  _HomeMeter next(WireMap data, int now) {
    final sent = data['up'] as int;
    final received = data['down'] as int;
    final dns = data['dns'] as Map?;
    int? rate(int? previous, int total) =>
        previous == null || total < previous || now <= at
        ? null
        : ((total - previous) * 1000 / (now - at)).round();
    final upRate = rate(up, sent);
    final downRate = rate(down, received);
    List<int> extend(List<int> history, int? value) => value == null
        ? history
        : [...history.skip(history.length >= 60 ? history.length - 59 : 0), value];
    return _HomeMeter(
      up: sent,
      down: received,
      at: now,
      uploadRate: upRate,
      downloadRate: downRate,
      upHistory: extend(upHistory, upRate),
      downHistory: extend(downHistory, downRate),
      cache: dns?['total'] as int?,
      ms: dns?['latencyMs'] as int?,
      failed: dns?['failed'] as bool?,
    );
  }
}

extension _SbrDashboardPage on _SbrHomePageState {
  void _syncExitInfo(SbrHomeSnapshot? snapshot, SbrProfileSummary? profile) {
    if (snapshot?.runtimeStatus != 'Started' ||
        !_foreground ||
        !_cards.any((id) => id == 'connection' || id == 'proxy'))
      return;
    final key = jsonEncode([
      profile?.id,
      snapshot!.startedAtSeconds,
      _currentMode,
      for (final group in snapshot.groups.groups) [group.tag, group.selected],
    ]);
    if (key == _exitRequestedKey) return;
    _exitRequestedKey = key;
    _exit = null;
    _exitLoading = true;
    final generation = ++_exitGeneration;
    scheduleMicrotask(() async {
      if (!mounted || generation != _exitGeneration) return;
      SbrExitSnapshot? result;
      try {
        result = await _bridge.getExitInfo();
      } catch (_) {}
      if (!mounted ||
          generation != _exitGeneration ||
          _snapshot?.runtimeStatus != 'Started')
        return;
      setState(() {
        _exit = result?.foreign ?? result?.domestic;
        _exitLoading = false;
      });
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
    final generation = ++_overviewGeneration;
    if (id == null) return;
    scheduleMicrotask(() => unawaited(_loadModes(id, generation)));
  }

  Future<void> _loadModes(int id, int generation) async {
    if (!mounted || generation != _overviewGeneration) return;
    try {
      final summary = await _bridge.getProfileOverview(id);
      if (!mounted || generation != _overviewGeneration || _modeProfileId != id)
        return;
      final modes = <String>{
        'Rule',
        ...(summary['modes'] as List).whereType<String>().where(
          (e) => e.trim().isNotEmpty,
        ),
      }.toList();
      final preferred = summary['defaultMode'];
      final counts = Map<String, int>.from(summary['stats'] as Map);
      final groups = (summary['groups'] as List)
          .map((item) => Map<String, Object?>.from(item as Map))
          .toList();
      setState(() {
        _modes = modes;
        _currentMode = preferred is String && modes.contains(preferred)
            ? preferred
            : 'Rule';
        _homeStats = counts;
        _configGroups = groups;
        _configDocumentRevision = summary['revision'] as String;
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
      material.ScaffoldMessenger.of(
        context,
      ).showSnackBar(material.SnackBar(content: Text('切换模式失败：$error')));
    } finally {
      _modeSwitchBusy = false;
    }
  }

  Widget _card(dynamic colors, Widget child, {VoidCallback? onPressed}) =>
      SbrCard(
        onPressed: onPressed,
        // ListView already isolates each row. Keep a separate boundary for
        // the ticking status content so the shadow doesn't repaint each second.
        isolateContent: _selectedTab != 0,
        child: child,
      );

  String _uptimeLabel(SbrHomeSnapshot? snapshot) {
    final startedAt = snapshot?.startedAtSeconds ?? 0;
    if (startedAt <= 0) return '—';
    final total = (DateTime.now().millisecondsSinceEpoch ~/ 1000 - startedAt)
        .clamp(0, 1 << 62);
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

  void _openTile(String route) {
    _moreReturnTab = 0;
    setState(() => _selectedTab = 3);
    unawaited(_SbrMorePage(this)._openMoreRoute(route));
    if (route == 'traffic') unawaited(_loadTraffic(_trafficPeriod));
  }

  Widget _buildHome(
    dynamic colors,
    SbrHomeSnapshot? snapshot,
    SbrProfileSummary? selectedProfile,
  ) {
    final running = snapshot?.runtimeStatus == 'Started';
    _syncModes(selectedProfile);
    _syncExitInfo(snapshot, selectedProfile);
    final busy =
        _serviceActionBusy ||
        snapshot?.runtimeStatus == 'Starting' ||
        snapshot?.runtimeStatus == 'Stopping';
    final status = snapshot == null
        ? (_loading ? '正在加载' : '不可用')
        : switch (snapshot.runtimeStatus) {
            'Started' => '已连接',
            'Starting' => '连接中',
            'Stopping' => '断开中',
            _ => '未连接',
          };
    final Color ink = colors.onSurface,
        muted = colors.onSurfaceVariant,
        accent = colors.primary;
    final dark = ink.computeLuminance() > .5;
    Color tint(Color color, double amount) =>
        Color.lerp(colors.surface, color, amount)!;
    final blue = Color.lerp(const Color(0xff1964db), accent, .38)!;
    final mint = Color.lerp(const Color(0xff008e85), accent, .2)!;

    Widget fit(
      String text,
      double size,
      Color color, {
      FontWeight weight = FontWeight.w600,
    }) => FittedBox(
      fit: BoxFit.scaleDown,
      alignment: Alignment.centerRight,
      child: Text(
        text,
        maxLines: 1,
        style: TextStyle(fontSize: size, fontWeight: weight, color: color),
      ),
    );
    Widget heading(IconData icon, String label, {Color? color}) => Row(
      children: [
        Icon(icon, color: color ?? accent, size: 21),
        const SizedBox(width: 8),
        Flexible(
          child: Text(
            label,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(
              color: ink,
              fontSize: 16,
              fontWeight: FontWeight.w600,
            ),
          ),
        ),
      ],
    );

    Widget topBar() => Row(
      children: [
        Flexible(
          child: Align(
            alignment: Alignment.centerLeft,
            child: ElasticPress(
              child: SbrGlassButton(
                child: GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: () => setState(() => _selectedTab = 1),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 14,
                      vertical: 11,
                    ),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Icon(
                          material.Icons.layers_rounded,
                          size: 19,
                          color: accent,
                        ),
                        const SizedBox(width: 8),
                        Flexible(
                          child: Text(
                            selectedProfile?.name ?? '尚未选择配置',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                              color: ink,
                              fontSize: 16,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                        ),
                        const SizedBox(width: 6),
                        Icon(
                          material.Icons.expand_more_rounded,
                          color: muted,
                          size: 18,
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            ),
          ),
        ),
        const SizedBox(width: 12),
        SbrGlassButton(
          child: IconButton(
            key: const Key('edit-dashboard'),
            tooltip: '编辑卡片',
            onPressed: () => setState(() => _homeDetail = 'layout'),
            icon: Icon(material.Icons.edit_outlined, size: 21, color: ink),
          ),
        ),
      ],
    );

    Widget connection() {
      final text = running ? const Color(0xffffffff) : ink;
      return Semantics(
        button: true,
        label: running ? '停止代理服务' : '启动代理服务',
        child: SbrCard(
          key: const Key('connection-card'),
          padding: EdgeInsets.zero,
          onPressed: busy || snapshot == null
              ? null
              : () => unawaited(_toggleService()),
          child: DecoratedBox(
            decoration: ShapeDecoration(
              shape: SbrCardTokens.shape,
              gradient: LinearGradient(
                begin: Alignment.topLeft,
                end: Alignment.bottomRight,
                colors: running
                    ? [blue, mint]
                    : [
                        tint(accent, dark ? .09 : .04),
                        tint(accent, dark ? .22 : .17),
                      ],
              ),
            ),
            child: Container(
              constraints: const BoxConstraints(minHeight: 132),
              padding: const EdgeInsets.symmetric(horizontal: 22, vertical: 16),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Row(
                    children: [
                      Expanded(
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      crossAxisAlignment: running
                          ? CrossAxisAlignment.end
                          : CrossAxisAlignment.start,
                      children: [
                        fit(status, 30, text, weight: FontWeight.w700),
                        const SizedBox(height: 4),
                        if (running) ...[
                          RepaintBoundary(
                            child: ValueListenableBuilder<int>(
                              valueListenable: _homeSeconds,
                              builder: (_, tick, child) =>
                                  fit(_uptimeLabel(snapshot), 19, text),
                            ),
                          ),
                          const SizedBox(height: 3),
                          fit(
                            _exit?.ip ??
                                (_exitLoading ? '获取出口 IP…' : '出口 IP 暂不可用'),
                            14,
                            text,
                            weight: FontWeight.w500,
                          ),
                        ] else
                          Text(
                            busy ? '请稍候' : '轻点连接',
                            style: TextStyle(color: muted, fontSize: 14),
                          ),
                      ],
                    ),
                      ),
                      if (busy) ...[
                        const SizedBox(width: 12),
                        const ActivityIndicator(size: 20),
                      ],
                    ],
                  ),
                  if (running) ...[
                    const SizedBox(height: 10),
                    // Own boundary: the 1 s waveform must not repaint the
                    // whole gradient connection card each sample.
                    RepaintBoundary(
                      child: ValueListenableBuilder<_HomeMeter>(
                        valueListenable: _meter,
                        builder: (_, m, child) => SizedBox(
                          height: 36,
                          child: CustomPaint(
                            key: const Key('connection-waveform'),
                            willChange: true,
                            painter: _TrafficWaveformPainter(
                              up: m.upHistory,
                              down: m.downHistory,
                            ),
                          ),
                        ),
                      ),
                    ),
                  ],
                ],
              ),
            ),
          ),
        ),
      );
    }

    Widget proxy() {
      final exit = running ? _exit : null;
      final hasGeo = exit?.latitude != null && exit?.longitude != null;
      final label = exit?.country ?? '';
      final Color sea = dark
          ? tint(blue, .24)
          : tint(const Color(0xff81bffc), .48);
      final Color land = dark
          ? tint(mint, .53)
          : tint(const Color(0xffa7e1cf), .63);
      final Color urban = dark
          ? tint(const Color(0xff5fc398), .63)
          : tint(const Color(0xff5bb6a3), .75);
      final Color haze = colors.surface;
      final count = _homeStats['localNodes'];
      return SbrCard(
        key: const Key('proxy-card'),
        isolateContent: false,
        padding: EdgeInsets.zero,
        onPressed: () => _openTile('nodes'),
        child: ClipPath(
          clipper: const ShapeBorderClipper(shape: SbrCardTokens.shape),
          child: SizedBox(
            height: 166,
            child: Stack(
              fit: StackFit.expand,
              children: [
                ExitMap(
                  latitude: exit?.latitude,
                  longitude: exit?.longitude,
                  sea: sea,
                  land: land,
                  urban: urban,
                  marker: blue,
                ),
                DecoratedBox(
                  decoration: BoxDecoration(
                    gradient: LinearGradient(
                      begin: Alignment.bottomLeft,
                      end: Alignment.topRight,
                      colors: [
                        haze.withValues(alpha: .96),
                        haze.withValues(alpha: .04),
                        haze.withValues(alpha: .92),
                      ],
                      stops: const [0, .49, 1],
                    ),
                  ),
                ),
                Positioned(
                  left: 20,
                  bottom: 16,
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        '代理',
                        style: TextStyle(
                          color: ink,
                          fontSize: 19,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        '总计 ${count ?? '—'}',
                        style: TextStyle(color: ink, fontSize: 14),
                      ),
                    ],
                  ),
                ),
                if (running)
                  Positioned(
                    top: 14,
                    left: 40,
                    right: 20,
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.end,
                      children: [
                        fit(
                          label.isNotEmpty
                              ? label
                              : _exitLoading
                              ? '定位中…'
                              : '位置未知',
                          label.isEmpty ? 16 : 26,
                          ink,
                          weight: FontWeight.w700,
                        ),
                        const SizedBox(height: 3),
                        FractionallySizedBox(
                          widthFactor: .86,
                          child: Text(
                            exit?.org.isNotEmpty == true
                                ? exit!.org
                                : hasGeo
                                ? '未知服务商'
                                : '',
                            maxLines: 1,
                            textAlign: TextAlign.end,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                              color: ink,
                              fontSize: 13,
                              fontWeight: FontWeight.w500,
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

    Widget mode() => _card(
      colors,
      Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          heading(material.Icons.alt_route_rounded, '出站'),
          const SizedBox(height: 12),
          for (var start = 0; start < _modes.length; start += 3) ...[
            if (start > 0) const SizedBox(height: 8),
            Row(
              children: [
                for (
                  var i = start;
                  i < _modes.length && i < start + 3;
                  i++
                ) ...[
                  if (i != start) const SizedBox(width: 8),
                  Expanded(child: modeCapsule(_modes[i])),
                ],
              ],
            ),
          ],
        ],
      ),
    );

    Widget network() => _card(
      colors,
      Column(
        children: [
          Row(
            children: [
              Expanded(child: heading(material.Icons.swap_vert_rounded, '网络')),
              Text(
                _networkLabel(snapshot),
                style: TextStyle(color: muted, fontSize: 13),
              ),
            ],
          ),
          const SizedBox(height: 14),
          RepaintBoundary(
            child: ValueListenableBuilder<_HomeMeter>(
              valueListenable: _meter,
              builder: (_, m, child) {
                Widget value(String title, int? n, {bool speed = true}) =>
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.end,
                        children: [
                          Text(
                            title,
                            style: TextStyle(color: muted, fontSize: 13),
                          ),
                          const SizedBox(height: 4),
                          fit(
                            n == null
                                ? '—'
                                : '${_formatBytes(n)}${speed ? '/s' : ''}',
                            17,
                            ink,
                          ),
                        ],
                      ),
                    );
                return Row(
                  children: [
                    value('上行', m.uploadRate),
                    const SizedBox(width: 10),
                    value('下行', m.downloadRate),
                    const SizedBox(width: 10),
                    value(
                      '总流量',
                      m.up == null ? null : m.up! + m.down!,
                      speed: false,
                  ),
                ],
                );
              },
            ),
          ),
        ],
      ),
      onPressed: () => _openTile('connections'),
    );

    Widget insight(bool dns) {
      final title = dns ? 'DNS' : '规则';
      return Expanded(
        child: SbrCard(
          key: Key(dns ? 'dns-card' : 'rules-card'),
          isolateContent: false,
          onPressed: () => setState(() => _homeDetail = dns ? 'dns' : 'rules'),
          child: SizedBox(
            height: 76,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [
                if (!running) const SizedBox.shrink(),
                if (running)
                  if (dns)
                    // Own boundary: the 1 s DNS sample must not repaint
                    // the card shadow (same rule as waveform/network).
                    RepaintBoundary(
                      child: ValueListenableBuilder<_HomeMeter>(
                      valueListenable: _meter,
                      builder: (_, m, child) => Column(
                        crossAxisAlignment: CrossAxisAlignment.end,
                        children: [
                          fit(
                            m.ms == null
                                ? '—'
                                : m.ms == 0
                                ? '<1 ms'
                                : '${m.ms} ms',
                            25,
                            ink,
                            weight: FontWeight.w700,
                          ),
                          const SizedBox(height: 2),
                          fit(
                            m.cache == null
                                ? '接口不可用'
                                : '${m.failed == null
                                      ? '待查询'
                                      : m.failed!
                                      ? '异常'
                                      : '正常'} · 总计 ${m.cache}',
                            12,
                            m.failed == true ? colors.error : muted,
                            weight: FontWeight.w500,
                          ),
                        ],
                      ),
                      ),
                    )
                  else
                    Column(
                      crossAxisAlignment: CrossAxisAlignment.end,
                      children: [
                        fit(
                          _runningRuleCount?.toString() ?? '—',
                          25,
                          ink,
                          weight: FontWeight.w700,
                        ),
                        const SizedBox(height: 2),
                        fit('总计', 12, muted, weight: FontWeight.w500),
                      ],
                    ),
                Row(
                  children: [
                    Expanded(
                      child: heading(
                        dns
                            ? material.Icons.dns_outlined
                            : material.Icons.rule_rounded,
                        title,
                      ),
                    ),
                    if (!dns && running)
                      fit(
                        _homeStats['ruleSets'] == null
                            ? '集合 —'
                            : '集合 ${_homeStats['ruleSets']}',
                        12,
                        muted,
                        weight: FontWeight.w500,
                      ),
                  ],
                ),
              ],
            ),
          ),
        ),
      );
    }

    Widget shortcut(String id) {
      final traffic = id == 'traffic';
      return _card(
        colors,
        SizedBox(
          height: 76,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.end,
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              heading(
                traffic
                    ? material.Icons.bar_chart_rounded
                    : material.Icons.article_outlined,
                _cardLabels[id]!,
              ),
              if (traffic)
                RepaintBoundary(
                  child: ValueListenableBuilder<int?>(
                  valueListenable: _todayBytes,
                  builder: (_, n, child) => fit(
                    n == null ? '查看' : '今天 ${_formatBytes(n)}',
                    13,
                    muted,
                    weight: FontWeight.w500,
                    ),
                  ),
                )
              else
                fit('查看', 13, muted, weight: FontWeight.w500),
            ],
          ),
        ),
        onPressed: () => _openTile(id),
      );
    }

    Widget memory() => _card(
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
          const SizedBox(width: 16),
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
                _watchMemory(
                  () => Wrap(
                    spacing: 6,
                    runSpacing: 4,
                    children: [
                      _metaChip(
                        colors,
                        'RSS ${_memoryLabel('rss')}',
                        accent: true,
                      ),
                      _metaChip(colors, '原生堆 ${_memoryLabel('nativeHeap')}'),
                    ],
                  ),
                ),
              ],
            ),
          ),
          Column(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              _watchMemory(
                () => Text(
                  _uiPssLabel,
                  style: TextStyle(
                    color: colors.onSurface,
                    fontSize: 15,
                    fontWeight: FontWeight.w700,
                  ),
                ),
              ),
              Text(
                'PSS − 图形',
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 11),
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
      onPressed: () {
        _moreReturnTab = 0;
        setState(() => _selectedTab = 3);
        unawaited(_loadMemory());
        unawaited(_SbrMorePage(this)._openMoreRoute('memory'));
      },
    );

    final widgets = <String, Widget Function()>{
      'connection': connection,
      'proxy': proxy,
      'mode': mode,
      'network': network,
      'insights': () => Row(
        children: [insight(false), const SizedBox(width: 14), insight(true)],
      ),
      'memory': memory,
    };
    final rows = <Widget>[];
    for (var i = 0; i < _cards.length; i++) {
      final id = _cards[i];
      if (widgets.containsKey(id)) {
        rows.add(widgets[id]!());
      } else if (i + 1 < _cards.length && !widgets.containsKey(_cards[i + 1])) {
        rows.add(
          Row(
            children: [
              Expanded(child: shortcut(id)),
              const SizedBox(width: 14),
              Expanded(child: shortcut(_cards[++i])),
            ],
          ),
        );
      } else {
        rows.add(shortcut(id));
      }
    }
    final list = ListView(
      // Home is eight cards: pre-build/raster the next screenful so a
      // card never builds mid-scroll. Zero cache extent saved a little
      // retained raster and paid for it with scroll jank.
      scrollCacheExtent: const ScrollCacheExtent.pixels(600),
      addAutomaticKeepAlives: false,
      key: const PageStorageKey('home'),
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 28),
      children: [
        topBar(),
        for (final item in rows) ...[const SizedBox(height: 14), item],
        if (rows.isEmpty)
          Padding(
            padding: const EdgeInsets.only(top: 28),
            child: TextButton(
              onPressed: () => setState(() => _homeDetail = 'layout'),
              child: const Text('添加卡片'),
            ),
          ),
        if (_error != null) ...[
          const SizedBox(height: 16),
          _card(
            colors,
            Row(
              children: [
                Icon(
                  material.Icons.error_outline_rounded,
                  color: colors.error,
                  size: 18,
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
          ),
        ],
      ],
    );
    return SbrRasterBudget(child: list);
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
                fontSize: 17,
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
        const SizedBox(height: 16),
        if (_trafficLoading)
          const SizedBox(
            height: 160,
            child: Center(child: ActivityIndicator(size: 20)),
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
                padding: EdgeInsets.symmetric(vertical: 16),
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
                    fontWeight: FontWeight.w700,
                    letterSpacing: -1,
                  ),
                ),
                const SizedBox(height: 12),
                Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  children: [
                    _metaChip(
                      colors,
                      '↑ ${_formatBytes(_traffic!.totalUp)}',
                      accent: true,
                    ),
                    _metaChip(colors, '↓ ${_formatBytes(_traffic!.totalDown)}'),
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
          const SizedBox(height: 16),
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
          const SizedBox(height: 16),
        ],
        Text(
          '流量排行',
          style: TextStyle(
            fontSize: 16,
            color: colors.onSurface,
            fontWeight: FontWeight.w700,
          ),
        ),
        const SizedBox(height: 12),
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
                padding: const EdgeInsets.symmetric(vertical: 16),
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
          SbrCard(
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
                        const SizedBox(width: 16),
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
                        const SizedBox(width: 12),
                        Column(
                          crossAxisAlignment: CrossAxisAlignment.end,
                          children: [
                            Text(
                              _formatBytes(rows[i].up + rows[i].down),
                              style: TextStyle(
                                color: colors.onSurface,
                                fontSize: 15,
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

  Widget _watchMemory(Widget Function() build) =>
      ListenableBuilder(listenable: _memorySample, builder: (_, _) => build());

  // Memory page (FlClash structure, full-screen): UI PSS excluding Graphics +
  // red curve, cleanup broom, rule/shared-buffer card,
  // expandable diagnostics, script & network group (kernel
  // stats, estimates labelled), process memory group.
  int? _kernelStat(String key) {
    final value = _memoryInfo?['kernel_$key'];
    return value is int ? value : null;
  }

  Widget _memoryRow(dynamic colors, String label, String value) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 16),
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
          padding: const EdgeInsets.fromLTRB(4, 20, 4, 12),
          child: Text(
            title,
            style: TextStyle(
              color: colors.onSurfaceVariant,
              fontSize: 15,
              fontWeight: FontWeight.w700,
            ),
          ),
        ),
        SbrCard(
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

  String _statBytes(String key) {
    final value = _kernelStat(key);
    return value == null ? '未提供' : _formatBytes(value);
  }

  Widget _memoryHeadline(dynamic colors) {
    final headline = _uiPssMb;
    return RichText(
      text: TextSpan(
        children: [
          TextSpan(
            text: headline ?? '—',
            style: TextStyle(
              color: colors.onSurface,
              fontSize: 34,
              fontWeight: FontWeight.w700,
            ),
          ),
          TextSpan(
            text: headline == null ? '' : ' MB',
            style: TextStyle(
              color: colors.onSurfaceVariant,
              fontSize: 17,
              fontWeight: FontWeight.w600,
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildMemoryPage(dynamic colors) {
    final list = ListView(
      scrollCacheExtent: const ScrollCacheExtent.pixels(0),
      addAutomaticKeepAlives: false,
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
            ValueListenableBuilder<bool>(
              valueListenable: _memoryCleaning,
              builder: (_, busy, _) => GestureDetector(
                behavior: HitTestBehavior.opaque,
                onTap: busy ? null : () => unawaited(_cleanMemory()),
                child: Container(
                  width: 44,
                  height: 44,
                  decoration: BoxDecoration(
                    color: colors.surfaceBright,
                    shape: BoxShape.circle,
                  ),
                  child: busy
                      ? const Padding(
                          padding: EdgeInsets.all(12),
                          child: ActivityIndicator(size: 20),
                        )
                      : Icon(
                          material.Icons.cleaning_services_rounded,
                          size: 22,
                          color: colors.onSurface,
                        ),
                ),
              ),
            ),
          ],
        ),
        const SizedBox(height: 24),
        Text(
          '界面 PSS（已扣 Graphics）',
          style: TextStyle(
            color: colors.onSurfaceVariant,
            fontSize: 16,
            fontWeight: FontWeight.w600,
          ),
        ),
        const SizedBox(height: 4),
        _watchMemory(() => _memoryHeadline(colors)),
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
          child: _watchMemory(
            () => CustomPaint(
              willChange: true,
              painter: _MemoryCurvePainter(List.of(_memoryHistory)),
              size: Size.infinite,
            ),
          ),
        ),
        const SizedBox(height: 20),
        _watchMemory(
          () => SbrCard(
            child: Column(
              children: [
                _memoryIconRow(
                  colors,
                  material.Icons.list_alt_rounded,
                  SbrSemantic.purple,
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
                  SbrSemantic.red,
                  '共享空闲缓冲',
                  _statBytes('sharedIdleBufferBytes'),
                ),
              ],
            ),
          ),
        ),
        _watchMemory(
          () => _memoryGroup(colors, '界面进程', [
            ('RSS', _memoryLabel('rss')),
            ('PSS − 图形', _uiPssLabel),
            ('TOTAL PSS', _memoryLabel('pss')),
            ('Graphics', _memoryLabel('graphics')),
            ('Swap', _memoryLabel('swap')),
            ('PSS · Native', _memoryLabel('pssNative')),
            ('PSS · Dalvik', _memoryLabel('pssDalvik')),
            ('PSS · Other', _memoryLabel('pssOther')),
            if (_memoryInfo?['cpuMs'] is int)
              ('累计 CPU 时间', '${_memoryInfo?['cpuMs']} ms'),
            ('匿名页 RSS', _memoryLabel('rssAnon')),
            ('文件映射 RSS', _memoryLabel('rssFile')),
            ('共享内存 RSS', _memoryLabel('rssShmem')),
            ('原生堆已用', _memoryLabel('nativeHeap')),
          ]),
        ),
        _watchMemory(
          () => _memoryInfo?['core_pss'] is! int
              ? const SizedBox.shrink()
              : _memoryGroup(colors, '服务进程 · :core', [
                  if (_memoryInfo?['core_rss'] is int)
                    ('RSS', _memoryLabel('core_rss')),
                  ('PSS', _memoryLabel('core_pss')),
                  if (_memoryInfo?['core_cpuMs'] is int)
                    ('累计 CPU 时间', '${_memoryInfo?['core_cpuMs']} ms'),
                ]),
        ),
        const SizedBox(height: 12),
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 4),
          child: Text(
            '首页、主值与曲线均为界面进程 TOTAL PSS − Graphics。'
            '分项为系统原值，Graphics、Swap 不另加减。缺失或异常的样本不入曲线。'
            ':core 单独采样，两个进程的 RSS 含重复共享页。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
          ),
        ),
      ],
    );
    return SbrRasterBudget(child: list);
  }

  Widget _memoryIconRow(
    dynamic colors,
    IconData icon,
    Color tileColor,
    String label,
    String value,
  ) {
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
          const SizedBox(width: 16),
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
        ],
      ),
    );
  }
}

/// Red PSS curve with dashed peak line and end dot (FlClash style).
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

    const red = SbrSemantic.red;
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
      !listEquals(oldDelegate.samples, samples);
}

/// Bottom-of-connection-card traffic waveform: upload and download
/// sampled rates (bytes/s, 1 s cadence) as two lines, normalised to
/// the window peak. Empty history draws nothing (no fake data).
class _TrafficWaveformPainter extends CustomPainter {
  const _TrafficWaveformPainter({required this.up, required this.down});
  final List<int> up, down;

  @override
  void paint(Canvas canvas, Size size) {
    var peak = 1024;
    for (final v in [...up, ...down]) {
      if (v > peak) peak = v;
    }
    void line(List<int> values, Color color) {
      if (values.length < 2) return;
      final path = Path();
      for (var i = 0; i < values.length; i++) {
        final x = size.width * (i + 60 - values.length) / 59;
        final y = size.height - 2 - (size.height - 6) * values[i] / peak;
        if (i == 0) {
          path.moveTo(x, y);
        } else {
          path.lineTo(x, y);
        }
      }
      canvas.drawPath(
        path,
        Paint()
          ..color = color
          ..style = PaintingStyle.stroke
          ..strokeWidth = 1.8
          ..strokeJoin = StrokeJoin.round,
      );
    }

    line(down, const Color(0xffffffff).withValues(alpha: .92));
    line(up, const Color(0xffffffff).withValues(alpha: .5));
  }

  @override
  bool shouldRepaint(_TrafficWaveformPainter old) =>
      old.up != up || old.down != down;
}
