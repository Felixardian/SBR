// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

extension _SbrProxyPage on _SbrHomePageState {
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
      return ListView(
        key: const PageStorageKey('proxy-groups'),
        padding: const EdgeInsets.fromLTRB(20, 8, 20, 28),
        children: [
          _SbrMorePage(this)._sectionLabel('代理策略', colors),
          const SizedBox(height: 6),
          Text('查看策略组、当前节点与测速结果。',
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
                        trailing: Text(
                          _expandedGroups.contains(group.tag) ? '⌃' : '⌄',
                          style: TextStyle(color: colors.onSurfaceVariant),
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
