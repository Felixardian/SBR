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

class GroupManagementPage extends StatefulWidget {
  const GroupManagementPage({
    super.key,
    required this.bridge,
    required this.profileId,
    required this.onBack,
  });

  final SbrBridgeClient bridge;
  final int profileId;
  final VoidCallback onBack;

  @override
  State<GroupManagementPage> createState() => _GroupManagementPageState();
}

class _GroupManagementPageState extends State<GroupManagementPage> {
  static const _groupTypes = {'selector', 'urltest', 'loadbalance'};
  SbrProfileDocument? document;
  List<int> groupRawIndices = [];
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
      final indices = <int>[];
      for (var i = 0; i < raw.length; i++) {
        final entry = raw[i];
        if (entry is Map && _groupTypes.contains(entry['type'])) indices.add(i);
      }
      if (!mounted) return;
      setState(() {
        document = doc;
        groupRawIndices = indices;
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

  Map<String, dynamic>? _groupAt(int rawIndex) {
    final doc = document;
    if (doc == null) return null;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = root['outbounds'] as List;
    if (rawIndex < 0 || rawIndex >= raw.length || raw[rawIndex] is! Map)
      return null;
    return Map<String, dynamic>.from(raw[rawIndex] as Map);
  }

  List<Map<String, dynamic>> get _visibleGroups {
    final normalized = query.trim().toLowerCase();
    return groupRawIndices
        .map(_groupAt)
        .whereType<Map<String, dynamic>>()
        .where((group) {
          if (normalized.isEmpty) return true;
          final members = group['outbounds'] is List
              ? (group['outbounds'] as List).join(' ')
              : '';
          return [
            group['tag'],
            group['type'],
            group['url'],
            members,
            group['interval'],
            group['tolerance'],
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

  /// Visual group form: members/default are selectors over
  /// existing outbound+endpoint tags, not hand-typed JSON.
  Future<void> edit({int? rawIndex}) async {
    final current = rawIndex == null
        ? <String, dynamic>{
            'type': 'selector',
            'tag': '',
            'outbounds': <String>[],
          }
        : _groupAt(rawIndex);
    if (current == null) return;
    final members = [
      for (final tag in [..._tagsOf('outbounds'), ..._tagsOf('endpoints')])
        if (tag != current['tag']) tag,
    ];
    final result = await showFullScreenEditor<NodeEditorResult>(
      context: context,
      child: NodeEditorPage(
        title: rawIndex == null ? '添加策略组' : '编辑 ${current['tag']}',
        initial: current,
        types: groupEditorTypes,
        refTags: members,
        dnsTags: const [],
        memberTags: members,
      ),
    );
    if (result == null || !mounted) return;
    final group = result.node;

    final doc = document;
    if (doc == null) return;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = List<dynamic>.from(root['outbounds'] as List);
    final duplicate = raw.asMap().entries.any((entry) {
      if (entry.key == rawIndex || entry.value is! Map) return false;
      return (entry.value as Map)['tag'] == group['tag'];
    });
    if (duplicate) {
      setState(() => error = StateError('Tag 已存在：${group['tag']}'));
      return;
    }
    if (rawIndex == null) {
      raw.add(group);
    } else {
      if (rawIndex < 0 || rawIndex >= raw.length) return;
      raw[rawIndex] = group;
    }
    await _saveOutbounds(raw);
  }

  Future<void> _delete(int rawIndex) async {
    final group = _groupAt(rawIndex);
    if (group == null || saving || loading) return;
    final tag = group['tag']?.toString() ?? '未命名策略组';
    final confirmed = await showEditorConfirm(
      context,
      title: '删除策略组',
      message: '确定删除「$tag」？路由规则、DNS 规则或其他策略组对它的引用需要自行检查。',
      confirmLabel: '删除',
      destructive: true,
    );
    if (!confirmed || !mounted) return;
    final doc = document;
    if (doc == null) return;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = List<dynamic>.from(root['outbounds'] as List);
    if (rawIndex < 0 || rawIndex >= raw.length) return;
    raw.removeAt(rawIndex);
    await _saveOutbounds(raw);
  }

  Future<void> _move(int rawIndex, int direction) async {
    if (saving || loading) return;
    final position = groupRawIndices.indexOf(rawIndex);
    final targetPosition = position + direction;
    if (position < 0 ||
        targetPosition < 0 ||
        targetPosition >= groupRawIndices.length)
      return;
    final doc = document;
    if (doc == null) return;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = List<dynamic>.from(root['outbounds'] as List);
    final targetRaw = groupRawIndices[targetPosition];
    final value = raw[rawIndex];
    raw[rawIndex] = raw[targetRaw];
    raw[targetRaw] = value;
    await _saveOutbounds(raw);
  }

  @override
  Widget build(BuildContext context) {
    final visible = _visibleGroups;
    final colors = prism.Theme.of(context).colorScheme;
    return EdgeSwipeBack(
      onBack: widget.onBack,
      child: Column(
        children: [
          PrismPageHeader(
            title: '策略组管理',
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
                if (groupRawIndices.isNotEmpty) ...[
                  SbrLiquidSearch(
                    onChanged: (value) => setState(() => query = value),
                    hintText: '搜索策略组 Tag、类型或成员节点',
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
                if (!loading && groupRawIndices.isEmpty)
                  const EditorGroup(
                    rows: [EditorEmptyRow(message: '当前配置没有策略组。')],
                  ),
                if (!loading && groupRawIndices.isNotEmpty && visible.isEmpty)
                  const EditorGroup(
                    rows: [EditorEmptyRow(message: '没有匹配的策略组。')],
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
                                    groupRawIndices.firstWhere(
                                      (index) =>
                                          _groupAt(index)?['tag'] ==
                                          visible[i]['tag'],
                                    ),
                                  ),
                                ),
                          title: visible[i]['tag']?.toString() ?? '未命名策略组',
                          subtitle: [
                            visible[i]['type']?.toString() ?? '未知类型',
                            if (visible[i]['outbounds'] is List)
                              '成员 ${(visible[i]['outbounds'] as List).length}',
                            if (visible[i]['url'] is String)
                              visible[i]['url'] as String,
                          ].join(' · '),
                          trailing: SbrLiquidMenuAnchor(
                            title: '操作',
                            enabled: !(saving || loading),
                            itemsBuilder: () {
                              final rawIndex = groupRawIndices.firstWhere(
                                (index) =>
                                    _groupAt(index)?['tag'] ==
                                    visible[i]['tag'],
                              );
                              final position = groupRawIndices.indexOf(
                                rawIndex,
                              );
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
                                if (position < groupRawIndices.length - 1)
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
                                final rawIndex = groupRawIndices.firstWhere(
                                  (index) =>
                                      _groupAt(index)?['tag'] ==
                                      visible[i]['tag'],
                                );
                                final position = groupRawIndices.indexOf(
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
                                    if (position < groupRawIndices.length - 1)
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
                      '只修改策略组，其他字段保持不变。',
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
