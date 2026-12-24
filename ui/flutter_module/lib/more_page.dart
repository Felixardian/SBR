// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

extension _SbrMorePage on _SbrHomePageState {
    Widget _buildThemeSettings() {
      final settings = _themeSettings;
      if (settings == null) return const Center(child: material.CircularProgressIndicator());
      Widget selectRow(String title, String key, Map<String, String> options) {
        final selected = settings[key] as String? ?? options.keys.first;
        return material.ListTile(
          title: Text(title),
          trailing: material.DropdownButton<String>(
            value: options.containsKey(selected) ? selected : options.keys.first,
            items: options.entries.map((e) => material.DropdownMenuItem(value: e.key, child: Text(e.value))).toList(),
            onChanged: (value) { if (value != null) unawaited(_SbrProxyPage(this)._updateThemeSetting(key, value)); },
          ),
        );
      }
      Widget toggleRow(String title, String key, {String? subtitle}) =>
        material.SwitchListTile(
          title: Text(title), subtitle: subtitle == null ? null : Text(subtitle),
          value: settings[key] == true,
          onChanged: (value) => unawaited(_SbrProxyPage(this)._updateThemeSetting(key, value)),
        );
      return material.ListView(padding: const EdgeInsets.all(16), children: [
        material.ListTile(leading: const material.Icon(material.Icons.chevron_left), title: Text(_moreFromSettings ? '设置' : '工具'),
          onTap: () => setState(() => _moreRoute = null)),
        const Text('外观', style: TextStyle(fontWeight: FontWeight.w600)),
        material.Card(child: Column(children: [
          selectRow('主题模式', 'mode', {'system':'跟随系统','light':'浅色','dark':'深色'}),
          toggleRow('使用 Monet 取色', 'monet', subtitle: '按系统壁纸生成配色'),
          toggleRow('深色使用纯黑背景', 'pureBlack'),
        ])),
        const SizedBox(height: 16),
        const Text('主题色', style: TextStyle(fontWeight: FontWeight.w600)),
        material.Card(child: Padding(padding: const EdgeInsets.all(12), child: Wrap(spacing: 8, runSpacing: 8,
          children: [for (var i=0; i<7; i++) material.ChoiceChip(
            label: Text(['Miuix 蓝','iOS 蓝','紫','绿','橙','红','青'][i]),
            selected: settings['accentIndex'] == i,
            onSelected: (_) => unawaited(_SbrProxyPage(this)._updateThemeSetting('accentIndex', i)),
          )]))),
        const SizedBox(height: 16),
        const Text('玻璃栏', style: TextStyle(fontWeight: FontWeight.w600)),
        material.Card(child: Column(children: [
          toggleRow('模糊', 'blurEnabled', subtitle: '顶底栏背景模糊效果'),
          selectRow('顶栏样式', 'topBarStyle', {'liquid':'液态玻璃','opaque':'不透明'}),
          selectRow('底栏样式', 'bottomBarStyle', {'liquid':'液态玻璃','floating':'悬浮胶囊','edge':'贴边栏'}),
        ])),
        const SizedBox(height: 16),
        const Text('开关与触觉反馈', style: TextStyle(fontWeight: FontWeight.w600)),
        material.Card(child: Column(children: [
          selectRow('开关样式', 'switchStyle', {'normal':'普通','liquid':'液态玻璃'}),
          material.ListTile(title: const Text('触觉反馈'), trailing: material.DropdownButton<int>(
            value: (settings['haptic'] as int? ?? 1).clamp(0,2).toInt(),
            items: const [material.DropdownMenuItem(value:0,child:Text('关闭')),
              material.DropdownMenuItem(value:1,child:Text('标准')),
              material.DropdownMenuItem(value:2,child:Text('强'))],
            onChanged: (value) { if (value != null) unawaited(_SbrProxyPage(this)._updateThemeSetting('haptic', value)); },
          )),
        ])),
      ]);
    }
  
    Future<void> _openMoreRoute(String route) async {
      setState(() => _moreRoute = route);
      if (route == 'theme') {
        try {
          final settings = await _bridge.getThemeSettings();
          if (mounted && _moreRoute == route) setState(() => _themeSettings = settings);
        } catch (error) {
          if (mounted) setState(() => _error = error);
        }
      }
      try {
        if (route == 'connections') {
          await _bridge.startConnections();
          final value = await _bridge.getConnectionsSnapshot();
          if (mounted && _moreRoute == route) setState(() => _connections = value);
        } else if (route == 'logs') {
          await _bridge.startLogs();
          final value = await _bridge.getLogsSnapshot();
          if (mounted && _moreRoute == route) {
            setState(() { _logs = value; _visibleLogs = value.logs; _logsPaused = false; });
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
  
    Widget _buildMore(dynamic colors) {
      if (_moreRoute == 'theme') return _buildThemeSettings();
      if (_moreRoute == 'settings') return SystemSettingsPage(
        key: const ValueKey('system-settings'), bridge: _bridge,
        onBack: () => setState(() => _moreRoute = null),
      );
      if (const {'backup', 'remote', 'diagnostics', 'tailscale', 'warp', 'about'}.contains(_moreRoute)) {
        final profileId = _snapshot?.profiles.selectedProfileId ?? -1;
        if (const {'backup', 'tailscale', 'warp'}.contains(_moreRoute) && profileId <= 0) {
          return ListView(padding: const EdgeInsets.all(20), children: [
            GestureDetector(onTap: () => setState(() => _moreRoute = null), child: Row(mainAxisSize: MainAxisSize.min, children: [Icon(material.Icons.chevron_left_rounded, size: 20), Text(_moreFromSettings ? '设置' : '工具')])),
            _emptyPanel('请先创建并选择一个配置。', colors),
          ]);
        }
        final profileName = _snapshot?.profiles.profiles
            .where((profile) => profile.id == profileId)
            .map((profile) => profile.name)
            .firstOrNull ?? '配置';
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
      if (_moreRoute == 'providers' || _moreRoute == 'rulesets' || _moreRoute == 'nodes' || _moreRoute == 'groups') {
        final profileId = _snapshot?.profiles.selectedProfileId ?? -1;
        if (profileId <= 0) {
          return ListView(padding: const EdgeInsets.all(20), children: [
            GestureDetector(onTap: () => setState(() => _moreRoute = null), child: Row(mainAxisSize: MainAxisSize.min, children: [Icon(material.Icons.chevron_left_rounded, size: 20), Text(_moreFromSettings ? '设置' : '工具')])),
            _emptyPanel('请先创建并选择一个配置。', colors),
          ]);
        }
        if (_moreRoute == 'groups') {
          return GroupManagementPage(
            key: ValueKey('groups-$profileId'),
            bridge: _bridge,
            profileId: profileId,
            onBack: () => setState(() => _moreRoute = null),
          );
        }
        if (_moreRoute == 'nodes') {
          return NodeManagementPage(
            key: ValueKey('nodes-$profileId'),
            bridge: _bridge,
            profileId: profileId,
            onBack: () => setState(() => _moreRoute = null),
          );
        }
        if (_moreRoute == 'providers') {
          return ProviderManagementPage(
            key: ValueKey('providers-$profileId'),
            bridge: _bridge,
            profileId: profileId,
            onBack: () => setState(() => _moreRoute = null),
          );
        }
        return RuleSetsManagementPage(
          key: ValueKey('rulesets-$profileId'),
          bridge: _bridge,
          profileId: profileId,
          onBack: () => setState(() => _moreRoute = null),
        );
      }
      if (_moreRoute == 'connections') {
        final items = _connections?.connections ?? const <SbrConnectionSummary>[];
        final filtered = items.where((item) {
          final query = _connectionQuery.trim().toLowerCase();
          final matches = query.isEmpty ||
            item.displayDestination.toLowerCase().contains(query) ||
            item.destination.toLowerCase().contains(query) ||
            item.outbound.toLowerCase().contains(query) ||
            item.rule.toLowerCase().contains(query) ||
            item.packageName.toLowerCase().contains(query) ||
            item.chain.any((part) => part.toLowerCase().contains(query));
          return matches && (_connectionNetwork == 'all' || item.network.toLowerCase() == _connectionNetwork);
        }).toList()..sort((a, b) => b.createdAt.compareTo(a.createdAt));
        final networks = items.map((item) => item.network.toLowerCase()).toSet().toList()..sort();
        return ListView(
          padding: const EdgeInsets.all(20),
          children: [
            GestureDetector(onTap: () { unawaited(_stopMoreRoute('connections')); setState(() => _moreRoute = null); }, child: Row(mainAxisSize: MainAxisSize.min, children: [Icon(material.Icons.chevron_left_rounded, size: 20), Text(_moreFromSettings ? '设置' : '工具')])),
            TextField(onChanged: (value) => setState(() => _connectionQuery = value), decoration: const InputDecoration(hintText: '搜索主机、出站、规则或应用')),
            const SizedBox(height: 8),
            material.Material(
              color: colors.surface,
              child: material.DropdownButton<String>(
                value: _connectionNetwork == 'all' || networks.contains(_connectionNetwork) ? _connectionNetwork : 'all',
                isExpanded: true,
                items: [
                  const material.DropdownMenuItem(value: 'all', child: Text('全部网络')),
                  for (final network in networks) material.DropdownMenuItem(value: network, child: Text(network.toUpperCase())),
                ],
                onChanged: (value) => setState(() => _connectionNetwork = value ?? 'all'),
              ),
            ),
            Text('活动连接（${filtered.length} / ${items.length}）'),
            if (_connections?.isLoading == true) const Text('正在更新连接…'),
            if (_connections != null && filtered.isEmpty) const Text('暂无匹配连接'),
            for (final item in filtered)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 5),
                child: ListRow(
                  title: Text(item.displayDestination.isEmpty ? item.destination : item.displayDestination),
                  subtitle: Text([
                    item.network.toUpperCase(),
                    item.chain.isEmpty ? item.outbound : item.chain.join(' / '),
                    item.rule,
                    if (item.packageName.isNotEmpty) item.packageName,
                    '上行 ${_formatBytes(item.uploadTotal)} · 下行 ${_formatBytes(item.downloadTotal)}',
                  ].join(' · ')),
                  trailing: Text(_formatBytes(item.uploadTotal + item.downloadTotal)),
                ),
              ),
          ],
        );
      }
      if (_moreRoute == 'logs') {
        final query = _logQuery.trim().toLowerCase();
        final filtered = _visibleLogs.where((item) {
          final matches = query.isEmpty || item.message.toLowerCase().contains(query) || item.level.toLowerCase().contains(query);
          return matches && (_logLevel == 'all' || item.level.toLowerCase() == _logLevel);
        }).toList().reversed.toList();
        return ListView(
          padding: const EdgeInsets.all(20),
          children: [
            GestureDetector(onTap: () { unawaited(_stopMoreRoute('logs')); setState(() => _moreRoute = null); }, child: Row(mainAxisSize: MainAxisSize.min, children: [Icon(material.Icons.chevron_left_rounded, size: 20), Text(_moreFromSettings ? '设置' : '工具')])),
            TextField(onChanged: (value) => setState(() => _logQuery = value), decoration: const InputDecoration(hintText: '搜索日志内容或级别')),
            Row(children: [
              Expanded(child: material.Material(
                color: colors.surface,
                child: material.DropdownButton<String>(
                  value: _logLevel, isExpanded: true,
                  items: const [
                    material.DropdownMenuItem(value: 'all', child: Text('全部级别')),
                    material.DropdownMenuItem(value: 'trace', child: Text('Trace')),
                    material.DropdownMenuItem(value: 'debug', child: Text('Debug')),
                    material.DropdownMenuItem(value: 'info', child: Text('Info')),
                    material.DropdownMenuItem(value: 'warning', child: Text('Warning')),
                    material.DropdownMenuItem(value: 'error', child: Text('Error')),
                  ],
                  onChanged: (value) => setState(() => _logLevel = value ?? 'all'),
                ),
              )),
              GestureDetector(
                onTap: () => setState(() { _logsPaused = !_logsPaused; if (!_logsPaused) _visibleLogs = _logs?.logs ?? const []; }),
                child: Padding(padding: const EdgeInsets.all(12), child: Text(_logsPaused ? '继续' : '暂停')),
              ),
              GestureDetector(
                onTap: () async {
                  try {
                    await _bridge.clearLogs();
                    if (mounted) setState(() { _visibleLogs = const []; _logs = null; });
                    final fresh = await _bridge.getLogsSnapshot();
                    if (mounted) setState(() { _logs = fresh; _visibleLogs = fresh.logs; });
                  } catch (error) {
                    if (mounted) setState(() => _error = error);
                  }
                },
                child: const Padding(padding: EdgeInsets.all(12), child: Text('清空')),
              ),
            ]),
            Text('日志（${filtered.length}）${_logs?.defaultLevel == null ? '' : ' · 配置级别 ${_logs!.defaultLevel}'}'),
            if (_logs == null) const Text('正在读取日志…'),
            if (_logs != null && filtered.isEmpty) const Text('暂无匹配日志'),
            for (final item in filtered)
              ListRow(
                title: Text('${item.level} · ${DateTime.fromMillisecondsSinceEpoch(item.receivedAt).toLocal().toIso8601String().substring(11, 19)}'),
                subtitle: Text(item.message),
              ),
          ],
        );
      }
      if (_moreFromSettings) {
        Widget row(IconData icon, Color tint, String title, String subtitle, VoidCallback onTap) =>
          GestureDetector(behavior: HitTestBehavior.opaque, onTap: onTap,
            child: Padding(padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
              child: Row(children: [
                Container(width: 32, height: 32,
                  decoration: BoxDecoration(color: tint, shape: BoxShape.circle),
                  child: Icon(icon, color: material.Colors.white, size: 17)),
                const SizedBox(width: 11),
                Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                  Text(title, style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w600)),
                  const SizedBox(height: 2),
                  Text(subtitle, style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
                ])),
                Icon(material.Icons.chevron_right_rounded, color: colors.onSurfaceVariant, size: 19),
              ])));
        return ListView(
          key: const PageStorageKey('settings-home'),
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
          children: [
            Container(decoration: BoxDecoration(color: colors.surfaceContainer, borderRadius: BorderRadius.circular(20)), clipBehavior: Clip.antiAlias, child: Column(children: [
              row(material.Icons.tune_rounded, const Color(0xFF8E8E93), '系统设置',
                '服务模式、通知、系统代理与 Root 重定向', () => unawaited(_openMoreRoute('settings'))),
              const material.Divider(height: 1, indent: 57),
              row(material.Icons.palette_rounded, const Color(0xFFAF52DE), '主题与外观',
                '主题模式、配色、玻璃栏与触觉反馈', () => unawaited(_openMoreRoute('theme'))),
              const material.Divider(height: 1, indent: 57),
              row(material.Icons.description_rounded, const Color(0xFF007AFF), '配置管理',
                '配置切换、导入与编辑', () => setState(() => _selectedTab = 1)),
              const material.Divider(height: 1, indent: 57),
              row(material.Icons.info_rounded, const Color(0xFF34C759), '关于',
                '应用版本、内核版本与项目仓库', () => unawaited(_openMoreRoute('about'))),
            ])),
          ],
        );
      }
      return ListView(
        key: const PageStorageKey('more'),
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
        children: [
          _sectionLabel('工具', colors),
          const SizedBox(height: 10),
          Container(
            decoration: BoxDecoration(color: colors.surfaceContainer, borderRadius: BorderRadius.circular(20)),
            clipBehavior: Clip.antiAlias,
            child: Column(children: [
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('connections')),
                child: const ListRow(title: Text('连接管理'), subtitle: Text('实时活动连接、流量与出站信息'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('logs')),
                child: const ListRow(title: Text('运行日志'), subtitle: Text('实时日志、搜索与暂停查看'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
  
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('groups')),
                child: const ListRow(title: Text('策略组管理'), subtitle: Text('Selector、URLTest、Load Balance 增删改与排序'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('nodes')),
                child: const ListRow(title: Text('本地节点'), subtitle: Text('节点列表、JSON 编辑、排序与删除'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('providers')),
                child: const ListRow(title: Text('节点订阅 / Providers'), subtitle: Text('订阅导入、编辑、分组、更新与节点状态'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('rulesets')),
                child: const ListRow(title: Text('Rule Sets'), subtitle: Text('规则集列表、JSON 编辑、排序与原生更新任务'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: _SbrProfileDomain(this)._openDnsEditor,
                child: const ListRow(title: Text('DNS 设置'), subtitle: Text('服务器增删改与 DNS 选项'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: _SbrProfileDomain(this)._openDnsRulesEditor,
                child: const ListRow(title: Text('DNS 规则'), subtitle: Text('规则列表、新增、JSON 编辑与删除'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: _SbrProfileDomain(this)._openInboundsEditor,
                child: const ListRow(title: Text('入站管理'), subtitle: Text('入站列表、新增、编辑与删除'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: _SbrProfileDomain(this)._openRouteRulesEditor,
                child: const ListRow(title: Text('路由规则'), subtitle: Text('规则列表、JSON 编辑、排序与删除'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('backup')),
                child: const ListRow(title: Text('备份与恢复'), subtitle: Text('导出当前配置 JSON，或从文件恢复为新配置'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('remote')),
                child: const ListRow(title: Text('远程控制'), subtitle: Text('远程服务器管理、连接与断开'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('diagnostics')),
                child: const ListRow(title: Text('诊断'), subtitle: Text('STUN / NAT、路由匹配、端点探测与 DNS'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('tailscale')),
                child: const ListRow(title: Text('Tailscale'), subtitle: Text('Endpoint 配置、运行状态与设备列表'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('warp')),
                child: const ListRow(title: Text('WARP'), subtitle: Text('注册 WireGuard、HTTP/2 或 HTTP/3 节点'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
              GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('about')),
                child: const ListRow(title: Text('关于'), subtitle: Text('应用版本、内核版本与项目仓库'), trailing: const Icon(material.Icons.chevron_right_rounded, size: 19))),
            ]),
          ),
          const SizedBox(height: 18),
          Text('服务控制、配置写入和系统权限仍由原生宿主负责。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
        ],
      );
    }
  
    Widget _emptyPanel(String message, dynamic colors) => Container(
          decoration: BoxDecoration(color: colors.surfaceContainer, borderRadius: BorderRadius.circular(20)),
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: Text(message,
                style: TextStyle(color: colors.onSurfaceVariant)),
          ),
        );
  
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
