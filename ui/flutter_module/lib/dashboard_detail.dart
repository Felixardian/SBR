// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

extension _DashboardNavigation on _SbrHomePageState {
  Widget _detailPage() {
    if (_homeDetail == 'layout') {
      return _CardEditor(
        initial: _cards,
        edition: _edition,
        onBack: _handleSystemBack,
        save: (ids) async {
          await _bridge.saveDashboard(ids);
          if (mounted) setState(() => _cards = ids);
        },
        install: () async {
          final edition = await _bridge.installGeo();
          if (edition == null) throw StateError('未安装');
          if (mounted)
            setState(() {
              _edition = edition;
              _exitRequestedKey = null;
            });
        },
      );
    }
    final dns = _homeDetail == 'dns';

    return _RuntimeList(
      dns: dns,
      bridge: _bridge,
      session: _session,
      onBack: _handleSystemBack,
      onEdit:
          _snapshot?.profiles.profiles.any(
                (p) => p.id == _snapshot?.profiles.selectedProfileId,
              ) ==
              true
          ? () => unawaited(
              dns
                  ? _SbrProfileDomain(this)._openDnsEditor()
                  : _SbrProfileDomain(this)._openRouteRulesEditor(),
            )
          : null,
    );
  }
}

class _CardEditor extends StatefulWidget {
  const _CardEditor({
    required this.initial,
    required this.onBack,
    required this.save,
    required this.install,
    required this.edition,
  });
  final List<String> initial;
  final String? edition;
  final VoidCallback onBack;
  final Future<void> Function(List<String>) save;
  final Future<void> Function() install;
  @override
  State<_CardEditor> createState() => _CardEditorState();
}

class _CardEditorState extends State<_CardEditor> {
  late final ids = List.of(widget.initial);
  bool saving = false, installing = false;
  String? error;

  Future<void> _save() async {
    setState(() {
      saving = true;
      error = null;
    });
    try {
      await widget.save(List.unmodifiable(ids));
      if (mounted) widget.onBack();
    } catch (_) {
      if (mounted)
        setState(() {
          saving = false;
          error = '保存失败，请重试';
        });
    }
  }

  Future<void> _install() async {
    setState(() {
      installing = true;
      error = null;
    });
    try {
      await widget.install();
    } catch (_) {
      if (mounted) setState(() => error = '定位库下载失败，请检查网络和存储空间');
    } finally {
      if (mounted) setState(() => installing = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final colors = context.colorScheme;
    Widget row(String id, {int? index}) {
      final added = index != null;
      final name = _cardLabels[id]!;
      return Padding(
        key: ValueKey('editor-$id'),
        padding: const EdgeInsets.only(bottom: 8),
        child: SbrCard(
          isolateContent: false,
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 5),
          child: Row(
            children: [
              IconButton(
                tooltip: '${added ? '移除' : '添加'}$name',
                onPressed: saving
                    ? null
                    : () => setState(() {
                        if (added) {
                          ids.remove(id);
                        } else {
                          ids.add(id);
                        }
                      }),
                icon: Icon(
                  added
                      ? material.Icons.remove_circle_outline_rounded
                      : material.Icons.add_circle_outline_rounded,
                  color: added ? colors.error : colors.primary,
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  name,
                  style: TextStyle(
                    color: colors.onSurface,
                    fontSize: 16,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ),
              if (added)
                ReorderableDragStartListener(
                  key: ValueKey('drag-$id'),
                  index: index,
                  enabled: !saving,
                  child: Semantics(
                    label: '拖动$name',
                    child: SizedBox.square(
                      dimension: 46,
                      child: Icon(
                        material.Icons.drag_handle_rounded,
                        color: colors.onSurfaceVariant,
                      ),
                    ),
                  ),
                ),
            ],
          ),
        ),
      );
    }

    final missing = _defaultCards.where((id) => !ids.contains(id));
    return Column(
      children: [
        PrismPageHeader(
          title: '编辑卡片',
          onBack: widget.onBack,
          trailing: TextButton(
            key: const Key('save-cards'),
            onPressed: saving ? null : _save,
            child: Text(saving ? '保存中' : '完成'),
          ),
        ),
        if (error != null) Text(error!, style: TextStyle(color: colors.error)),
        Expanded(
          child: material.ReorderableListView.builder(
            buildDefaultDragHandles: false,
            padding: const EdgeInsets.fromLTRB(16, 0, 16, 24),
            header: Row(
              children: [
                Expanded(
                  child: Text(
                    '拖动右侧手柄排序',
                    style: TextStyle(color: colors.onSurfaceVariant),
                  ),
                ),
                TextButton(
                  onPressed: saving
                      ? null
                      : () => setState(() {
                          ids
                            ..clear()
                            ..addAll(_defaultCards);
                        }),
                  child: const Text('恢复默认'),
                ),
              ],
            ),
            itemCount: ids.length,
            itemBuilder: (_, i) => row(ids[i], index: i),
            onReorderItem: (from, to) =>
                setState(() => ids.insert(to, ids.removeAt(from))),
            footer: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (missing.isNotEmpty) ...[
                  const Padding(
                    padding: EdgeInsets.symmetric(vertical: 12),
                    child: Text('添加卡片'),
                  ),
                  for (final id in missing) row(id),
                ],
                const SizedBox(height: 12),
                SbrCard(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Text(
                        '离线定位库',
                        style: TextStyle(
                          fontSize: 17,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                      const SizedBox(height: 8),
                      Text(
                        widget.edition == null
                            ? '下载约 62 MB，解压后约 129 MB。安装后可在本机查询出口国家、服务商和位置。'
                            : '已安装 ${widget.edition} · 位置为 IP 估算值',
                        style: TextStyle(
                          fontSize: 14,
                          color: colors.onSurfaceVariant,
                        ),
                      ),
                      const SizedBox(height: 6),
                      Text(
                        '地图数据 Natural Earth\nIP 数据 DB-IP.com · CC BY 4.0',
                        style: TextStyle(
                          fontSize: 12,
                          color: colors.onSurfaceVariant,
                        ),
                      ),
                      Align(
                        alignment: Alignment.centerRight,
                        child: TextButton(
                          onPressed: installing ? null : _install,
                          child: Text(
                            installing
                                ? '正在下载…'
                                : widget.edition == null
                                ? '下载定位库'
                                : '检查更新',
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
      ],
    );
  }
}

class _RuntimeList extends StatefulWidget {
  const _RuntimeList({
    required this.dns,
    required this.bridge,
    required this.session,
    required this.onBack,
    required this.onEdit,
  });
  final bool dns;
  final String? session;
  final SbrBridgeClient bridge;
  final VoidCallback onBack;
  final VoidCallback? onEdit;
  @override
  State<_RuntimeList> createState() => _RuntimeListState();
}

class _RuntimeListState extends State<_RuntimeList> {
  final search = TextEditingController();
  List<(String, String)> rows = [];
  bool busy = false;
  int generation = 0, total = 0;
  String? error;
  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void didUpdateWidget(_RuntimeList old) {
    super.didUpdateWidget(old);
    if (old.session != widget.session || old.dns != widget.dns) {
      search.clear();
      _load();
    }
  }

  @override
  void dispose() {
    search.dispose();
    super.dispose();
  }

  Future<void> _load({bool clear = false}) async {
    final owner = ++generation;
    setState(() {
      busy = widget.session != null;
      error = null;
      rows = [];
      total = 0;
    });
    if (!busy) return;
    try {
      if (clear) await widget.bridge.executeDiagnostic('dnsClear');
      final result = <(String, String)>[];
      int count = 0;
      do {
        if (!mounted || owner != generation) return;
        final page = await widget.bridge.dashboardRead(
          widget.dns ? 'dns' : 'rules',
          offset: result.length,
        );
        if (!mounted || owner != generation) return;
        count = page['total'] as int;
        final entries = page['entries'] as List;
        for (final entry in entries) {
          if (widget.dns) {
            final row = entry as Map;
            final type = switch (row['type']) {
              1 => 'A',
              28 => 'AAAA',
              5 => 'CNAME',
              15 => 'MX',
              16 => 'TXT',
              65 => 'HTTPS',
              _ => 'TYPE${row['type']}',
            };
            final answers = (row['answers'] as List).join(', ');
            final info = [
              type,
              row['transport'],
              'TTL ${row['ttl']} s',
              if (answers.isNotEmpty) answers,
              if (row['rcode'] != 0) 'RCODE ${row['rcode']}',
            ].where((s) => s != null && s != '').join(' · ');
            result.add((row['name'] as String, info));
          } else {
            result.add(('规则 ${result.length + 1}', entry as String));
          }
        }
        if (entries.isEmpty) break;
      } while (result.length < count && result.length < 4096);
      if (mounted && owner == generation)
        setState(() {
          rows = result;
          total = count;
        });
    } catch (_) {
      if (mounted && owner == generation)
        setState(
          () => error = clear
              ? '清理或刷新失败，请重试'
              : widget.dns
              ? '内核未提供 DNS 缓存或服务不可用'
              : '暂时无法读取运行规则',
        );
    } finally {
      if (mounted && owner == generation) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final colors = context.colorScheme;
    final dns = widget.dns;
    final query = search.text.trim().toLowerCase();
    final items = query.isEmpty
        ? rows
        : rows
              .where((v) => '${v.$1} ${v.$2}'.toLowerCase().contains(query))
              .toList();
    return Column(
      children: [
        PrismPageHeader(
          title: dns ? 'DNS 缓存' : '运行规则',
          onBack: widget.onBack,
          trailing: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              IconButton(
                tooltip: '刷新',
                onPressed: busy || widget.session == null
                    ? null
                    : () => _load(),
                icon: const Icon(material.Icons.refresh_rounded),
              ),
              if (dns)
                IconButton(
                  tooltip: '清空缓存',
                  onPressed: busy || widget.session == null
                      ? null
                      : () => _load(clear: true),
                  icon: const Icon(material.Icons.delete_outline_rounded),
                ),
              IconButton(
                tooltip: dns ? '编辑 DNS' : '编辑规则',
                onPressed: widget.onEdit,
                icon: const Icon(material.Icons.edit_outlined),
              ),
            ],
          ),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 10, 16, 6),
          child: TextField(
            controller: search,
            onChanged: (_) => setState(() {}),
            decoration: InputDecoration(
              hintText: dns ? '搜索域名、地址或类型' : '搜索条件、动作或出站',
              isDense: true,
            ),
          ),
        ),
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 10),
          child: Row(
            children: [
              Expanded(
                child: Text(
                  dns ? '内存缓存' : '运行中配置 · 只读',
                  style: TextStyle(color: colors.onSurfaceVariant),
                ),
              ),
              Text(
                total > rows.length
                    ? '已载入 ${rows.length} / $total'
                    : '${items.length} / $total',
                style: TextStyle(color: colors.onSurfaceVariant),
              ),
            ],
          ),
        ),
        Expanded(
          child: busy
              ? const Center(child: ActivityIndicator(size: 24))
              : items.isEmpty
              ? Center(
                  child: Text(
                    error ??
                        (widget.session == null
                            ? '连接后可查看'
                            : query.isNotEmpty
                            ? '没有匹配项'
                            : dns
                            ? '暂无缓存'
                            : '暂无规则'),
                    style: TextStyle(color: colors.onSurfaceVariant),
                  ),
                )
              : ListView.builder(
                  itemCount: items.length,
                  padding: const EdgeInsets.fromLTRB(16, 4, 16, 24),
                  itemBuilder: (_, index) => Padding(
                    padding: const EdgeInsets.only(bottom: 10),
                    child: SbrCard(
                      isolateContent: false,
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Text(
                            items[index].$1,
                            style: TextStyle(
                              fontSize: 16,
                              fontWeight: FontWeight.w600,
                              color: colors.onSurface,
                            ),
                          ),
                          const SizedBox(height: 6),
                          Text(
                            items[index].$2,
                            textAlign: TextAlign.end,
                            style: TextStyle(
                              fontSize: 14,
                              color: colors.onSurfaceVariant,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                ),
        ),
      ],
    );
  }
}
