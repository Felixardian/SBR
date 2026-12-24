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
      return ListView(
        key: const PageStorageKey('proxy-groups'),
        padding: const EdgeInsets.fromLTRB(20, 8, 20, 28),
        children: [
          Row(
            children: [
              Expanded(child: _SbrMorePage(this)._sectionLabel('代理策略', colors)),
              material.TextButton.icon(
                onPressed: running && groups.isNotEmpty && !_urlTestingAll
                    ? () => unawaited(_urlTestAll(groups))
                    : null,
                icon: _urlTestingAll
                    ? const SizedBox(
                        width: 14, height: 14,
                        child: material.CircularProgressIndicator(strokeWidth: 2))
                    : const Icon(material.Icons.speed_rounded, size: 16),
                label: Text(_urlTestingAll ? '测速中…' : '全部测速'),
              ),
            ],
          ),
          const SizedBox(height: 6),
          Text(running ? '查看策略组、当前节点与测速结果。' : '启动服务后可测速；查看策略组与当前节点。',
              style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13)),
          const SizedBox(height: 18),
          if (snapshot == null || groups.isEmpty)
            _SbrMorePage(this)._emptyPanel(snapshot?.groups.isLoading == true
                ? '正在读取代理组…'
                : '暂无代理组', colors)
          else
            Surface(
              color: colors.surfaceContainer,
              child: Column(
                children: [
                  for (final group in groups) ...[
                    GestureDetector(
                      behavior: HitTestBehavior.opaque,
                      onTap: () => setState(() {
                        if (!_expandedGroups.add(group.tag)) {
                          _expandedGroups.remove(group.tag);
                        }
                      }),
                      child: ListRow(
                        title: Text(group.tag),
                        subtitle: Text(_SbrMorePage(this)._groupSummary(group)),
                        trailing: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            material.TextButton(
                              onPressed: running &&
                                      !_urlTestingGroups.contains(group.tag)
                                  ? () => unawaited(_urlTestGroup(group))
                                  : null,
                              child: Text(
                                  _urlTestingGroups.contains(group.tag)
                                      ? '测速中…'
                                      : '测速'),
                            ),
                            Text(
                              _expandedGroups.contains(group.tag) ? '⌃' : '⌄',
                              style: TextStyle(color: colors.onSurfaceVariant),
                            ),
                          ],
                        ),
                      ),
                    ),
                    if (_expandedGroups.contains(group.tag))
                      for (final item in group.items)
                        Padding(
                          padding: const EdgeInsets.only(left: 18),
                          child: GestureDetector(
                            behavior: HitTestBehavior.opaque,
                            onTap: group.selectable && _selectingNode == null
                                ? () => unawaited(_selectProxyNode(group, item))
                                : null,
                            child: ListRow(
                              title: Text(item.tag),
                              subtitle: Text(item.displayType),
                              trailing: Text(
                                _selectingNode == '${group.tag}::${item.tag}'
                                    ? '切换中…'
                                    : _urlTestingGroups.contains(group.tag) &&
                                            item.urlTestDelay <= 0
                                        ? '测速中'
                                        : item.tag == group.selected
                                            ? '当前'
                                            : item.urlTestDelay > 0
                                                ? '${item.urlTestDelay} ms'
                                                : group.selectable ? '选择' : '—',
                                style: TextStyle(
                                  color: item.tag == group.selected
                                      ? colors.primary
                                      : colors.onSurfaceVariant,
                                  fontSize: 12,
                                ),
                              ),
                            ),
                          ),
                        ),
                  ],
                ],
              ),
            ),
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
