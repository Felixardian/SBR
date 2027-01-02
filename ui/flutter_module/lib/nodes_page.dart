import 'dart:async';
import 'package:sbr_flutter_ui/sbr_liquid.dart';
import 'dart:convert';

import 'package:flutter/widgets.dart';
// Prism UI 0.1.3 still targets the in-SDK Material widget types; the
// material import stays only for Icons.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/node_editor.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

class NodeManagementPage extends StatefulWidget {
  const NodeManagementPage({
    super.key,
    required this.bridge,
    required this.profileId,
    required this.onBack,
  });

  final SbrBridgeClient bridge;
  final int profileId;
  final VoidCallback onBack;

  @override
  State<NodeManagementPage> createState() => _NodeManagementPageState();
}

class _NodeManagementPageState extends State<NodeManagementPage> {
  static const _groupTypes = {'selector', 'urltest', 'loadbalance'};

  SbrProfileDocument? document;
  List<int> nodeRawIndices = [];
  Object? error;
  bool loading = true;
  bool saving = false;
  String query = '';

  @override
  void initState() {
    super.initState();
    unawaited(load());
  }

  Future<void> load() async {
    if (!mounted) return;
    setState(() {
      loading = true;
      error = null;
    });
    try {
      final doc = await widget.bridge.getProfileDocument(widget.profileId);
      final root = jsonDecode(doc.content);
      if (root is! Map<String, dynamic>) {
        throw const FormatException('配置根节点必须是对象');
      }
      final raw = root['outbounds'];
      if (raw is! List) throw const FormatException('outbounds 必须是数组');
      final nodeIndices = <int>[];
      for (var i = 0; i < raw.length; i++) {
        final value = raw[i];
        if (value is! Map) continue;
        final type = value['type'];
        if (type is String && !_groupTypes.contains(type)) {
          nodeIndices.add(i);
        }
      }
      if (!mounted) return;
      setState(() {
        document = doc;
        nodeRawIndices = nodeIndices;
        loading = false;
      });
    } catch (e) {
      if (mounted)
        setState(() {
          error = e;
          loading = false;
        });
    }
  }

  Map<String, dynamic>? _nodeAt(int rawIndex) {
    final doc = document;
    if (doc == null) return null;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = root['outbounds'] as List;
    if (rawIndex < 0 || rawIndex >= raw.length || raw[rawIndex] is! Map)
      return null;
    return Map<String, dynamic>.from(raw[rawIndex] as Map);
  }

  List<Map<String, dynamic>> get _visibleNodes {
    final normalized = query.trim().toLowerCase();
    return nodeRawIndices
        .map(_nodeAt)
        .whereType<Map<String, dynamic>>()
        .where((node) {
          if (normalized.isEmpty) return true;
          return [
            node['tag'],
            node['type'],
            node['server'],
            node['server_name'],
            node['server_port'],
            node['username'],
          ].whereType<Object>().any(
            (value) => value.toString().toLowerCase().contains(normalized),
          );
        })
        .toList(growable: false);
  }

  Future<void> _saveOutbounds(List<dynamic> next) async {
    final doc = document;
    if (doc == null || saving || loading) return;
    setState(() {
      saving = true;
      error = null;
    });
    try {
      final root = jsonDecode(doc.content) as Map<String, dynamic>;
      root['outbounds'] = next;
      await widget.bridge.saveProfileContent(
        id: widget.profileId,
        content: const JsonEncoder.withIndent('  ').convert(root),
        revision: doc.revision,
      );
      await load();
    } catch (e) {
      if (mounted) setState(() => error = e);
    } finally {
      if (mounted) setState(() => saving = false);
    }
  }

  List<String> _tagsOf(String section) {
    final doc = document;
    if (doc == null) return const [];
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = root[section];
    if (raw is! List) return const [];
    return [
      for (final e in raw)
        if (e is Map && e['tag'] is String) e['tag'] as String,
    ];
  }

  List<String> get _dnsTags {
    final doc = document;
    if (doc == null) return const [];
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final dns = root['dns'];
    final servers = dns is Map ? dns['servers'] : null;
    if (servers is! List) return const [];
    return [
      for (final e in servers)
        if (e is Map && e['tag'] is String) e['tag'] as String,
    ];
  }

  /// Schema-driven node form: per-protocol official fields,
  /// selectors for enums/refs, switches for booleans, unknown
  /// fields preserved, blank optional fields removed.
  Future<void> edit({int? rawIndex}) async {
    final current = rawIndex == null
        ? <String, dynamic>{
            'type': 'socks',
            'tag': '',
            'server': '',
            'server_port': 1080,
          }
        : _nodeAt(rawIndex);
    if (current == null) return;
    // Both adding and editing offer proxy-group membership:
    // unchecked by default when adding, pre-checked with the
    // node's current groups when editing.
    final allOutbounds = document == null
        ? const <dynamic>[]
        : (jsonDecode(document!.content) as Map<String, dynamic>)['outbounds']
                  as List? ??
              const <dynamic>[];
    final groupOptions = nodeGroupOptions(allOutbounds);
    final initialJoinGroups = rawIndex == null
        ? const <String>{}
        : groupMembershipOf(allOutbounds, current['tag']?.toString() ?? '');
    final result = await showFullScreenEditor<NodeEditorResult>(
      context: context,
      child: NodeEditorPage(
        title: rawIndex == null ? '添加本地节点' : '编辑 ${current['tag']}',
        initial: current,
        types: nodeEditorTypes,
        refTags: [..._tagsOf('outbounds'), ..._tagsOf('endpoints')],
        dnsTags: _dnsTags,
        memberTags: _tagsOf('outbounds'),
        groupOptions: groupOptions,
        initialJoinGroups: initialJoinGroups,
        syncGroups: rawIndex != null,
      ),
    );
    if (result == null || !mounted) return;
    final node = result.node;

    final doc = document;
    if (doc == null) return;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    var raw = List<dynamic>.from(root['outbounds'] as List);
    final duplicate = raw.asMap().entries.any((entry) {
      if (entry.key == rawIndex || entry.value is! Map) return false;
      return (entry.value as Map)['tag'] == node['tag'];
    });
    if (duplicate) {
      setState(() => error = StateError('Tag 已存在：${node['tag']}'));
      return;
    }
    if (rawIndex == null) {
      raw.add(node);
      // Only the groups the user checked gain the new node;
      // unchecked groups stay exactly as they were.
      raw = applyGroupMembership(
        outbounds: raw,
        nodeTag: node['tag']?.toString() ?? '',
        selectedGroupTags: result.joinGroups,
      );
    } else {
      if (rawIndex < 0 || rawIndex >= raw.length) return;
      final previousTag = (raw[rawIndex] as Map)['tag']?.toString() ?? '';
      raw[rawIndex] = node;
      // Checked groups are the complete desired membership;
      // a rename also strips the old tag from every group.
      raw = syncGroupMembership(
        outbounds: raw,
        nodeTag: node['tag']?.toString() ?? '',
        selectedGroupTags: result.joinGroups,
        previousTag: previousTag,
      );
    }
    await _saveOutbounds(raw);
  }

  /// Paste share links, recognize them via the same bridge path
  /// as shared-text import, confirm, then write into this profile.
  Future<void> _importLink() async {
    if (saving || loading) return;
    final controller = TextEditingController();
    final accepted = await showEditorFormDialog(
      context,
      title: '导入链接',
      confirmLabel: '识别',
      builder: (_) => EditorTextRow(
        label: '节点分享链接（可多行）',
        controller: controller,
        hint: 'vless://… / vmess://… / hysteria2://…',
        maxLines: 6,
      ),
    );
    final text = controller.text.trim();
    // Sheet exit animation still builds the field; dispose after it.
    unawaited(
      Future<void>.delayed(
        const Duration(milliseconds: 600),
        controller.dispose,
      ),
    );
    if (!accepted || text.isEmpty || !mounted) return;
    setState(() => error = null);
    try {
      final imported = await widget.bridge.importSharedText(text);
      if (!mounted) return;
      if (imported['kind'] == 'profiles') {
        throw const FormatException('这是配置/订阅链接，请到配置列表导入');
      }
      if (imported['kind'] != 'nodes') {
        throw const FormatException('未识别到节点链接');
      }
      final nodes = (imported['nodes'] as List? ?? const [])
          .whereType<Map>()
          .map((node) => Map<String, Object?>.from(node))
          .toList();
      if (nodes.isEmpty) throw const FormatException('未识别到节点链接');
      final confirmed = await showEditorFormDialog(
        context,
        title: '识别到 ${nodes.length} 个节点',
        confirmLabel: '导入到当前配置',
        builder: (_) => Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            if ((imported['skipped'] as int? ?? 0) > 0)
              Text('另有 ${imported['skipped']} 项无法识别，将跳过。'),
            const SizedBox(height: 8),
            for (final node in nodes)
              EditorRow(
                title: node['tag']?.toString() ?? '未命名节点',
                subtitle: node['type']?.toString() ?? '未知类型',
              ),
          ],
        ),
      );
      if (!confirmed || !mounted) return;
      setState(() => saving = true);
      final doc = await widget.bridge.getProfileDocument(widget.profileId);
      await widget.bridge.importNodeLinks(
        profileId: widget.profileId,
        revision: doc.revision,
        text: text,
      );
      await load();
    } catch (e) {
      if (mounted) setState(() => error = e);
    } finally {
      if (mounted) setState(() => saving = false);
    }
  }

  Future<void> _delete(int rawIndex) async {
    final node = _nodeAt(rawIndex);
    if (node == null || saving || loading) return;
    final tag = node['tag']?.toString() ?? '未命名节点';
    final doc = document;
    if (doc == null) return;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = List<dynamic>.from(root['outbounds'] as List);
    if (rawIndex < 0 || rawIndex >= raw.length) return;
    // Deleting a node must not leave dangling group references:
    // they fail validation and block the save entirely.
    final referencing = groupsReferencingNode(raw, tag);
    final confirmed = await showEditorConfirm(
      context,
      title: '删除节点',
      message: referencing.isEmpty
          ? '确定删除「$tag」？'
          : '确定删除「$tag」？将同步从 ${referencing.length} 个策略组移除：${referencing.join('、')}。',
      confirmLabel: '删除',
      destructive: true,
    );
    if (!confirmed || !mounted) return;
    raw.removeAt(rawIndex);
    await _saveOutbounds(removeNodeFromGroups(outbounds: raw, nodeTag: tag));
  }

  Future<void> _move(int rawIndex, int direction) async {
    if (saving || loading) return;
    final position = nodeRawIndices.indexOf(rawIndex);
    final targetPosition = position + direction;
    if (position < 0 ||
        targetPosition < 0 ||
        targetPosition >= nodeRawIndices.length)
      return;
    final doc = document;
    if (doc == null) return;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = List<dynamic>.from(root['outbounds'] as List);
    final targetRaw = nodeRawIndices[targetPosition];
    final value = raw[rawIndex];
    raw[rawIndex] = raw[targetRaw];
    raw[targetRaw] = value;
    await _saveOutbounds(raw);
  }

  @override
  Widget build(BuildContext context) {
    final visible = _visibleNodes;
    final colors = prism.Theme.of(context).colorScheme;
    return EdgeSwipeBack(
      onBack: widget.onBack,
      child: Column(
        children: [
          PrismPageHeader(
            title: '本地节点',
            onBack: widget.onBack,
            trailing: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                prism.IconButton(
                  tooltip: '刷新',
                  onPressed: loading || saving ? null : load,
                  icon: Icon(
                    material.Icons.refresh_rounded,
                    color: colors.onSurface,
                  ),
                ),
                prism.IconButton(
                  tooltip: '导入链接',
                  onPressed: loading || saving ? null : _importLink,
                  icon: Icon(
                    material.Icons.link_rounded,
                    color: colors.onSurface,
                  ),
                ),
                const SizedBox(width: 8),
                prism.FilledButton.icon(
                  onPressed: loading || saving ? null : () => edit(),
                  icon: const Icon(material.Icons.add_rounded),
                  label: const Text('添加'),
                ),
              ],
            ),
          ),
          Expanded(
            child: ListView(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
              children: [
                if (loading || saving) ...[
                  const prism.LinearProgressIndicator(),
                  const SizedBox(height: 12),
                ],
                if (nodeRawIndices.isNotEmpty) ...[
                  SbrLiquidSearch(
                    onChanged: (value) => setState(() => query = value),
                    hintText: '搜索 Tag、类型、服务器或用户名',
                  ),
                  const SizedBox(height: 16),
                ],
                if (error != null)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 12),
                    child: Text(
                      '操作失败：${dedupeErrorMessage(error!)}',
                      style: TextStyle(color: colors.error),
                    ),
                  ),
                if (!loading && nodeRawIndices.isEmpty)
                  const EditorGroup(
                    rows: [EditorEmptyRow(message: '当前配置没有本地节点。')],
                  ),
                if (!loading && nodeRawIndices.isNotEmpty && visible.isEmpty)
                  const EditorGroup(
                    rows: [EditorEmptyRow(message: '没有匹配的节点。')],
                  ),
                if (visible.isNotEmpty)
                  EditorGroup(
                    rows: [
                      for (var i = 0; i < visible.length; i++)
                        EditorRow(
                          onSwipeDelete: saving || loading
                              ? null
                              : () => unawaited(
                                  _delete(
                                    nodeRawIndices.firstWhere(
                                      (index) =>
                                          _nodeAt(index)?['tag'] ==
                                          visible[i]['tag'],
                                    ),
                                  ),
                                ),
                          title: visible[i]['tag']?.toString() ?? '未命名节点',
                          subtitle: [
                            visible[i]['type']?.toString() ?? '未知类型',
                            if (visible[i]['server'] != null)
                              visible[i]['server'].toString(),
                            if (visible[i]['server_port'] != null)
                              visible[i]['server_port'].toString(),
                          ].join(' · '),
                          trailing: SbrLiquidMenuAnchor(
                            title: '操作',
                            enabled: !(saving || loading),
                            itemsBuilder: () {
                              final rawIndex = nodeRawIndices.firstWhere(
                                (index) =>
                                    _nodeAt(index)?['tag'] == visible[i]['tag'],
                              );
                              final position = nodeRawIndices.indexOf(rawIndex);
                              return [
                                (
                                  label: '编辑',
                                  danger: false,
                                  onTap: () =>
                                      unawaited(edit(rawIndex: rawIndex)),
                                ),
                                if (position > 0)
                                  (
                                    label: '上移',
                                    danger: false,
                                    onTap: () => unawaited(_move(rawIndex, -1)),
                                  ),
                                if (position < nodeRawIndices.length - 1)
                                  (
                                    label: '下移',
                                    danger: false,
                                    onTap: () => unawaited(_move(rawIndex, 1)),
                                  ),
                                (
                                  label: '删除',
                                  danger: true,
                                  onTap: () => unawaited(_delete(rawIndex)),
                                ),
                              ];
                            },
                            fallback: prism.PopupAnchor(
                              targetBuilder: (open) => prism.IconButton(
                                tooltip: '操作',
                                onPressed: saving || loading ? null : open,
                                icon: Icon(
                                  material.Icons.more_vert_rounded,
                                  color: colors.onSurfaceVariant,
                                ),
                              ),
                              popupBuilder: (ctx) {
                                final rawIndex = nodeRawIndices.firstWhere(
                                  (index) =>
                                      _nodeAt(index)?['tag'] ==
                                      visible[i]['tag'],
                                );
                                final position = nodeRawIndices.indexOf(
                                  rawIndex,
                                );
                                return prism.PopupMenu(
                                  items: [
                                    prism.PopupMenuItem(
                                      label: '编辑',
                                      onPressed: () =>
                                          unawaited(edit(rawIndex: rawIndex)),
                                    ),
                                    if (position > 0)
                                      prism.PopupMenuItem(
                                        label: '上移',
                                        onPressed: () =>
                                            unawaited(_move(rawIndex, -1)),
                                      ),
                                    if (position < nodeRawIndices.length - 1)
                                      prism.PopupMenuItem(
                                        label: '下移',
                                        onPressed: () =>
                                            unawaited(_move(rawIndex, 1)),
                                      ),
                                    prism.PopupMenuItem(
                                      label: '删除',
                                      danger: true,
                                      onPressed: () =>
                                          unawaited(_delete(rawIndex)),
                                    ),
                                  ],
                                );
                              },
                            ),
                          ),
                        ),
                    ],
                  ),
                if (document != null)
                  Padding(
                    padding: const EdgeInsets.only(top: 16),
                    child: Text(
                      '只修改节点，其他字段保持不变。',
                      style: TextStyle(
                        color: colors.onSurfaceVariant,
                        fontSize: 12,
                      ),
                    ),
                  ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
