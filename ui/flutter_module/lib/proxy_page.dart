// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

// URL-test busy state lives outside _SbrHomePageState (main.dart is not
// part of this change); entries are cleared when each probe finishes.
final Set<String> _urlTestingGroups = <String>{};
bool _urlTestingAll = false;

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

    Future<void> _urlTestAll(List<SbrProxyGroup> groups) async {
      final pending = groups
          .where((group) => !_urlTestingGroups.contains(group.tag))
          .toList(growable: false);
      if (pending.isEmpty || _urlTestingAll) return;
      setState(() {
        _urlTestingAll = true;
        _urlTestingGroups.addAll(pending.map((group) => group.tag));
        _error = null;
      });
      try {
        // Groups probe in parallel; one group's failure must not
        // cancel the rest, so collect errors instead of Future.wait's
        // fail-fast behaviour.
        final errors = await Future.wait(pending.map((group) async {
          try {
            await _bridge.urlTestGroup(group.tag);
            return null;
          } catch (error) {
            return error;
          } finally {
            _urlTestingGroups.remove(group.tag);
            if (mounted) setState(() {});
          }
        }));
        final firstError = errors.whereType<Object>().firstOrNull;
        if (firstError != null && mounted) {
          setState(() => _error = firstError);
        }
      } finally {
        _urlTestingAll = false;
        if (mounted) setState(() {});
      }
    }

    Future<void> _selectProxyNode(SbrProxyGroup group, SbrGroupItem item) async {
      if (!group.selectable || item.tag == group.selected || _selectingNode != null) return;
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
    Widget _buildProxyGroups(dynamic colors, SbrHomeSnapshot? snapshot) {
      final groups = snapshot?.groups.groups ?? const <SbrProxyGroup>[];
      final running = snapshot?.runtimeStatus == 'Started';
      const tints = [
        Color(0xFF007AFF),
        Color(0xFF34C759),
        Color(0xFFFF9500),
        Color(0xFFAF52DE),
        Color(0xFFFF2D55),
        Color(0xFF5AC8FA),
      ];
      Color delayColor(int delay) => delay <= 0
          ? colors.onSurfaceVariant
          : delay < 200
              ? const Color(0xFF34C759)
              : delay < 500
                  ? const Color(0xFFFF9500)
                  : const Color(0xFFFF3B30);

      Widget nodeRow(SbrProxyGroup group, SbrGroupItem item, bool last) {
        final selected = item.tag == group.selected;
        final switching = _selectingNode == '${group.tag}::${item.tag}';
        final testing =
            _urlTestingGroups.contains(group.tag) && item.urlTestDelay <= 0;
        return GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: group.selectable && _selectingNode == null
              ? () => unawaited(_selectProxyNode(group, item))
              : null,
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
            decoration: BoxDecoration(
              border: last
                  ? null
                  : Border(
                      bottom: BorderSide(color: colors.outlineVariant)),
            ),
            child: Row(
              children: [
                Container(
                  width: 22,
                  height: 22,
                  decoration: BoxDecoration(
                    color: selected
                        ? const Color(0xFF007AFF)
                        : colors.surfaceContainerHigh,
                    shape: BoxShape.circle,
                  ),
                  child: selected
                      ? const Icon(material.Icons.check_rounded,
                          color: material.Colors.white, size: 14)
                      : null,
                ),
                const SizedBox(width: 11),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(item.tag,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(
                              color: colors.onSurface,
                              fontSize: 14,
                              fontWeight: selected
                                  ? FontWeight.w700
                                  : FontWeight.w500)),
                      const SizedBox(height: 1),
                      Text(item.displayType,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(
                              color: colors.onSurfaceVariant, fontSize: 11)),
                    ],
                  ),
                ),
                const SizedBox(width: 8),
                // Delay / state pinned to the right edge.
                if (switching)
                  Text('切换中…',
                      style: TextStyle(
                          color: colors.onSurfaceVariant, fontSize: 12))
                else if (testing)
                  Text('测速中',
                      style: TextStyle(
                          color: colors.onSurfaceVariant, fontSize: 12))
                else if (item.urlTestDelay > 0)
                  Text('${item.urlTestDelay} ms',
                      style: TextStyle(
                          color: delayColor(item.urlTestDelay),
                          fontSize: 13,
                          fontWeight: FontWeight.w600))
                else
                  Text(selected ? '当前' : '—',
                      style: TextStyle(
                          color: selected
                              ? const Color(0xFF007AFF)
                              : colors.onSurfaceVariant,
                          fontSize: 12,
                          fontWeight:
                              selected ? FontWeight.w700 : FontWeight.w400)),
              ],
            ),
          ),
        );
      }

      return ListView(
        key: const PageStorageKey('proxy-groups'),
        padding: const EdgeInsets.fromLTRB(16, 10, 16, 24),
        children: [
          Row(
            children: [
              Expanded(
                child: Text('代理',
                    style: TextStyle(
                        color: colors.onSurface,
                        fontSize: 24,
                        fontWeight: FontWeight.w800)),
              ),
              material.TextButton.icon(
                onPressed: running && groups.isNotEmpty && !_urlTestingAll
                    ? () => unawaited(_urlTestAll(groups))
                    : null,
                icon: _urlTestingAll
                    ? const SizedBox(
                        width: 14,
                        height: 14,
                        child:
                            material.CircularProgressIndicator(strokeWidth: 2))
                    : const Icon(material.Icons.speed_rounded, size: 16),
                label: Text(_urlTestingAll ? '测速中…' : '全部测速'),
              ),
            ],
          ),
          const SizedBox(height: 4),
          Text(running ? '点节点切换，延迟靠右显示。' : '启动服务后可测速；点节点切换。',
              style:
                  TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
          const SizedBox(height: 14),
          if (snapshot == null || groups.isEmpty)
            _SbrMorePage(this)._emptyPanel(
                snapshot?.groups.isLoading == true ? '正在读取代理组…' : '暂无代理组',
                colors)
          else
            for (var gi = 0; gi < groups.length; gi++) ...[
              Builder(builder: (context) {
                final group = groups[gi];
                final expanded = _expandedGroups.contains(group.tag);
                final testing = _urlTestingGroups.contains(group.tag);
                return Container(
                  decoration: BoxDecoration(
                    color: colors.surfaceContainer,
                    borderRadius: BorderRadius.circular(20),
                  ),
                  child: Column(
                    children: [
                      GestureDetector(
                        behavior: HitTestBehavior.opaque,
                        onTap: () => setState(() {
                          if (!_expandedGroups.add(group.tag)) {
                            _expandedGroups.remove(group.tag);
                          }
                        }),
                        child: Padding(
                          padding: const EdgeInsets.fromLTRB(14, 12, 8, 12),
                          child: Row(
                            children: [
                              Container(
                                width: 36,
                                height: 36,
                                decoration: BoxDecoration(
                                  color: tints[gi % tints.length],
                                  shape: BoxShape.circle,
                                ),
                                child: const Icon(
                                    material.Icons.alt_route_rounded,
                                    color: material.Colors.white,
                                    size: 18),
                              ),
                              const SizedBox(width: 11),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(group.tag,
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        style: TextStyle(
                                            color: colors.onSurface,
                                            fontSize: 15,
                                            fontWeight: FontWeight.w700)),
                                    const SizedBox(height: 2),
                                    Text(
                                        _SbrMorePage(this)
                                            ._groupSummary(group),
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        style: TextStyle(
                                            color: colors.onSurfaceVariant,
                                            fontSize: 11)),
                                  ],
                                ),
                              ),
                              material.TextButton(
                                onPressed: running && !testing
                                    ? () => unawaited(_urlTestGroup(group))
                                    : null,
                                child: Text(testing ? '测速中…' : '测速'),
                              ),
                              Icon(
                                expanded
                                    ? material.Icons.expand_less_rounded
                                    : material.Icons.expand_more_rounded,
                                color: colors.onSurfaceVariant,
                                size: 20,
                              ),
                            ],
                          ),
                        ),
                      ),
                      if (expanded) ...[
                        Container(height: 1, color: colors.outlineVariant),
                        for (var i = 0; i < group.items.length; i++)
                          nodeRow(group, group.items[i],
                              i == group.items.length - 1),
                      ],
                    ],
                  ),
                );
              }),
              const SizedBox(height: 10),
            ],
        ],
      );
    }


    Future<void> _updateThemeSetting(String key, Object value) async {
      final current = _themeSettings;
      if (current == null) return;
      setState(() { _themeSettings = {...current, key: value}; _error = null; });
      try {
        await _bridge.updateThemeSettings({key: value});
        final fresh = await _bridge.getThemeSettings();
        if (mounted) setState(() => _themeSettings = fresh);
      } catch (error) {
        if (mounted) setState(() { _themeSettings = current; _error = error; });
      }
    }
}
