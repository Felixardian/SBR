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
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

class RuleSetsManagementPage extends StatefulWidget {
  const RuleSetsManagementPage({
    super.key,
    required this.bridge,
    required this.profileId,
    required this.onBack,
  });
  final SbrBridgeClient bridge;
  final int profileId;
  final VoidCallback onBack;
  @override
  State<RuleSetsManagementPage> createState() => _RuleSetsManagementPageState();
}

class _RuleSetsManagementPageState extends State<RuleSetsManagementPage> {
  SbrProfileDocument? document;
  List<Map<String, dynamic>> items = [];
  Object? error;
  bool loading = true, saving = false;
  final Set<String> updating = {};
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
      if (root is! Map<String, dynamic>)
        throw const FormatException('配置根节点必须是对象');
      final route = root['route'];
      if (route != null && route is! Map)
        throw const FormatException('route 必须是对象');
      final raw = route is Map ? route['rule_set'] : null;
      if (raw != null && raw is! List)
        throw const FormatException('route.rule_set 必须是数组');
      final parsed = (raw as List? ?? const []).map((v) {
        if (v is! Map) throw const FormatException('Rule Set 条目必须是对象');
        return Map<String, dynamic>.from(v);
      }).toList();
      if (mounted)
        setState(() {
          document = doc;
          items = parsed;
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

  Future<void> saveItems(List<Map<String, dynamic>> next) async {
    final doc = document;
    if (doc == null || saving || loading) return;
    final tags = <String>{};
    for (final item in next) {
      final tag = item['tag'];
      if (tag is! String || tag.trim().isEmpty) {
        setState(() => error = const FormatException('Rule Set tag 不能为空'));
        return;
      }
      if (!tags.add(tag)) {
        setState(() => error = StateError('Rule Set tag 重复：$tag'));
        return;
      }
    }
    setState(() {
      saving = true;
      error = null;
    });
    try {
      final root = jsonDecode(doc.content) as Map<String, dynamic>;
      final route = root['route'] is Map
          ? Map<String, dynamic>.from(root['route'] as Map)
          : <String, dynamic>{};
      route['rule_set'] = next;
      root['route'] = route;
      await widget.bridge.saveProfileContent(
        id: widget.profileId,
        content: const JsonEncoder.withIndent('  ').convert(root),
        revision: doc.revision,
      );
      final fresh = await widget.bridge.getProfileDocument(widget.profileId);
      if (mounted)
        setState(() {
          document = fresh;
          items = next;
          saving = false;
        });
    } catch (e) {
      if (mounted)
        setState(() {
          error = e;
          saving = false;
        });
    }
  }

  Future<void> edit({int? index}) async {
    final current = index == null
        ? <String, dynamic>{
            'type': 'remote',
            'tag': '',
            'format': 'binary',
            'url': '',
            'download_detour': '',
            'update_interval': '1d',
          }
        : Map<String, dynamic>.from(items[index]);
    final controller = TextEditingController(
      text: const JsonEncoder.withIndent('  ').convert(current),
    );
    String? dialogError;
    final result = await showFullScreenEditor<Map<String, dynamic>>(
      context: context,
      child: StatefulBuilder(
        builder: (ctx, update) => prism.AlertDialog(
          title: index == null ? '添加 Rule Set' : '编辑 ${current['tag']}',
          hasFields: true,
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxHeight: 520, minWidth: 300),
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  prism.TextField(
                    controller: controller,
                    minLines: 12,
                    maxLines: 20,
                    style: const TextStyle(
                      fontFamily: 'monospace',
                      fontSize: 12,
                    ),
                    decoration: const prism.InputDecoration(
                      helperText: '完整 JSON 对象；未知字段保留。',
                    ),
                  ),
                  if (dialogError != null)
                    Padding(
                      padding: const EdgeInsets.only(top: 12),
                      child: Text(
                        dialogError!,
                        style: TextStyle(
                          color: prism.Theme.of(ctx).colorScheme.error,
                          fontSize: 13,
                        ),
                      ),
                    ),
                ],
              ),
            ),
          ),
          actions: [
            prism.TextButton(
              onPressed: () => Navigator.pop(ctx),
              child: const Text('取消'),
            ),
            prism.FilledButton(
              onPressed: () {
                try {
                  final value = jsonDecode(controller.text);
                  if (value is! Map<String, dynamic>) {
                    throw const FormatException('必须是 JSON 对象');
                  }
                  if ((value['tag'] as String? ?? '').trim().isEmpty) {
                    throw const FormatException('tag 不能为空');
                  }
                  if (!{'remote', 'local'}.contains(value['type'])) {
                    throw const FormatException('type 必须是 remote 或 local');
                  }
                  Navigator.pop(ctx, value);
                } catch (e) {
                  update(() => dialogError = 'JSON 无效：$e');
                }
              },
              child: const Text('应用'),
            ),
          ],
        ),
      ),
    );
    controller.dispose();
    if (result == null || !mounted) return;
    final next = List<Map<String, dynamic>>.from(items);
    if (next.asMap().entries.any(
      (e) => e.key != index && e.value['tag'] == result['tag'],
    )) {
      setState(() => error = StateError('Rule Set tag 已存在'));
      return;
    }
    if (index == null)
      next.add(result);
    else
      next[index] = result;
    await saveItems(next);
  }

  Future<void> deleteItem(int index) async {
    if (saving || loading || index < 0 || index >= items.length) return;
    final item = items[index];
    final tag = item['tag']?.toString() ?? '';
    final confirmed = await showEditorConfirm(
      context,
      title: '删除 Rule Set',
      message: '确定删除「$tag」？此操作会立即写入当前配置。',
      confirmLabel: '删除',
      destructive: true,
    );
    if (!confirmed || !mounted) return;
    final next = List<Map<String, dynamic>>.from(items)..removeAt(index);
    await saveItems(next);
  }

  Future<void> updateItem(Map<String, dynamic> item) async {
    final rev = document?.revision, tag = item['tag'] as String? ?? '';
    if (rev == null ||
        tag.isEmpty ||
        saving ||
        loading ||
        updating.contains(tag))
      return;
    setState(() => updating.add(tag));
    try {
      await widget.bridge.updateRuleSet(
        profileId: widget.profileId,
        revision: rev,
        tag: tag,
      );
      await load();
    } catch (e) {
      if (mounted) setState(() => error = e);
    } finally {
      if (mounted) setState(() => updating.remove(tag));
    }
  }

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return EdgeSwipeBack(
      onBack: widget.onBack,
      child: Column(
        children: [
          PrismPageHeader(
            title: '规则集',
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
                if (error != null)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 12),
                    child: Text(
                      '操作失败：$error',
                      style: TextStyle(color: colors.error),
                    ),
                  ),
                if (!loading && items.isEmpty)
                  const EditorGroup(
                    rows: [EditorEmptyRow(message: '当前配置没有 Rule Set。')],
                  ),
                if (items.isNotEmpty)
                  EditorGroup(
                    rows: [
                      for (var i = 0; i < items.length; i++)
                        EditorRow(
                          onSwipeDelete: saving || loading
                              ? null
                              : () => unawaited(deleteItem(i)),
                          title: items[i]['tag']?.toString() ?? '',
                          subtitle:
                              [
                                    items[i]['type'],
                                    items[i]['format'],
                                    items[i]['url'] ?? items[i]['path'],
                                    items[i]['update_interval'],
                                  ]
                                  .whereType<String>()
                                  .where((v) => v.isNotEmpty)
                                  .join(' · '),
                          trailing: updating.contains(items[i]['tag'])
                              ? const prism.ActivityIndicator(size: 20)
                              : SbrLiquidMenuAnchor(
                                  title: '操作',
                                  enabled: !(saving || loading),
                                  itemsBuilder: () => [
                                    (
                                      label: '编辑 JSON',
                                      danger: false,
                                      onTap: () => unawaited(edit(index: i)),
                                    ),
                                    if (items[i]['type'] == 'remote')
                                      (
                                        label: '立即更新',
                                        danger: false,
                                        onTap: () =>
                                            unawaited(updateItem(items[i])),
                                      ),
                                    if (i > 0)
                                      (
                                        label: '上移',
                                        danger: false,
                                        onTap: () {
                                          final next =
                                              List<Map<String, dynamic>>.from(
                                                items,
                                              );
                                          final v = next.removeAt(i);
                                          next.insert(i - 1, v);
                                          unawaited(saveItems(next));
                                        },
                                      ),
                                    if (i < items.length - 1)
                                      (
                                        label: '下移',
                                        danger: false,
                                        onTap: () {
                                          final next =
                                              List<Map<String, dynamic>>.from(
                                                items,
                                              );
                                          final v = next.removeAt(i);
                                          next.insert(i + 1, v);
                                          unawaited(saveItems(next));
                                        },
                                      ),
                                    (
                                      label: '删除',
                                      danger: true,
                                      onTap: () => unawaited(deleteItem(i)),
                                    ),
                                  ],
                                  fallback: prism.PopupAnchor(
                                    targetBuilder: (open) => prism.IconButton(
                                      tooltip: '操作',
                                      onPressed: saving || loading
                                          ? null
                                          : open,
                                      icon: Icon(
                                        material.Icons.more_vert_rounded,
                                        color: colors.onSurfaceVariant,
                                      ),
                                    ),
                                    popupBuilder: (ctx) => prism.PopupMenu(
                                      items: [
                                        prism.PopupMenuItem(
                                          label: '编辑 JSON',
                                          onPressed: () =>
                                              unawaited(edit(index: i)),
                                        ),
                                        if (items[i]['type'] == 'remote')
                                          prism.PopupMenuItem(
                                            label: '立即更新',
                                            onPressed: () =>
                                                unawaited(updateItem(items[i])),
                                          ),
                                        if (i > 0)
                                          prism.PopupMenuItem(
                                            label: '上移',
                                            onPressed: () {
                                              final next =
                                                  List<
                                                    Map<String, dynamic>
                                                  >.from(items);
                                              final v = next.removeAt(i);
                                              next.insert(i - 1, v);
                                              unawaited(saveItems(next));
                                            },
                                          ),
                                        if (i < items.length - 1)
                                          prism.PopupMenuItem(
                                            label: '下移',
                                            onPressed: () {
                                              final next =
                                                  List<
                                                    Map<String, dynamic>
                                                  >.from(items);
                                              final v = next.removeAt(i);
                                              next.insert(i + 1, v);
                                              unawaited(saveItems(next));
                                            },
                                          ),
                                        prism.PopupMenuItem(
                                          label: '删除',
                                          danger: true,
                                          onPressed: () =>
                                              unawaited(deleteItem(i)),
                                        ),
                                      ],
                                    ),
                                  ),
                                ),
                        ),
                    ],
                  ),
                if (document != null)
                  Padding(
                    padding: const EdgeInsets.only(top: 16),
                    child: Text(
                      '保存前会校验配置。',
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
