import 'dart:convert';

// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

/// Top-level section visual editor (.42): the seven sections that
/// previously had no entry (endpoints / http_clients / ntp /
/// certificate / certificate_providers / services /
/// network_namespaces). List sections edit one object at a time
/// as highlighted JSON (unknown fields preserved, swipe-delete,
/// long-press reorder); object sections (ntp/certificate) edit
/// the whole object, with section removal.
class TopLevelSectionEditor extends StatefulWidget {
  const TopLevelSectionEditor({
    super.key,
    required this.content,
    required this.saving,
    required this.section,
    required this.title,
    required this.isList,
    required this.onSave,
  });
  final String content;
  final bool saving;
  final String section;
  final String title;
  final bool isList;
  final Future<void> Function(String content) onSave;

  @override
  State<TopLevelSectionEditor> createState() => _TopLevelSectionEditorState();
}

class _TopLevelSectionEditorState extends State<TopLevelSectionEditor> {
  late Map<String, dynamic> _root;

  @override
  void initState() {
    super.initState();
    _decode();
  }

  @override
  void didUpdateWidget(covariant TopLevelSectionEditor oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.content != widget.content) _decode();
  }

  void _decode() {
    final decoded = jsonDecode(widget.content);
    if (decoded is! Map<String, dynamic>) {
      throw const FormatException('配置根节点必须是 JSON 对象');
    }
    _root = decoded;
  }

  List<dynamic> get _items {
    final value = _root[widget.section];
    return value is List ? List<dynamic>.from(value) : <dynamic>[];
  }

  Future<void> _saveRoot(Map<String, dynamic> root) =>
      widget.onSave(const JsonEncoder.withIndent('  ').convert(root));

  Future<Map<String, dynamic>?> _editObject(
    Map<String, dynamic> initial,
    String title,
  ) async {
    final controller = JsonHighlightController(
      text: const JsonEncoder.withIndent('  ').convert(initial),
    );
    String? error;
    final accepted = await showFullScreenEditor<Map<String, dynamic>>(
      context: context,
      child: StatefulBuilder(
        builder: (context, refresh) => prism.AlertDialog(
          title: title,
          hasFields: true,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              SizedBox(
                height: MediaQuery.sizeOf(context).height * 0.55,
                child: JsonCodeEditor(controller: controller),
              ),
              if (error != null)
                Padding(
                  padding: const EdgeInsets.only(top: 10),
                  child: Text(
                    error!,
                    style: TextStyle(
                      color: prism.Theme.of(context).colorScheme.error,
                      fontSize: 13,
                    ),
                  ),
                ),
            ],
          ),
          actions: [
            prism.TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('取消'),
            ),
            prism.FilledButton(
              onPressed: () {
                try {
                  final value = jsonDecode(controller.text);
                  if (value is! Map<String, dynamic>) {
                    throw const FormatException('必须是 JSON 对象');
                  }
                  Navigator.pop(context, value);
                } catch (e) {
                  refresh(() => error = 'JSON 无效：$e');
                }
              },
              child: const Text('应用'),
            ),
          ],
        ),
      ),
    );
    Future<void>.delayed(
      const Duration(milliseconds: 600),
      controller.dispose,
    );
    return accepted;
  }

  Future<void> _mutateItem(int? index) async {
    if (widget.saving) return;
    final items = _items;
    final initial = index == null
        ? <String, dynamic>{'type': '', 'tag': ''}
        : Map<String, dynamic>.from(items[index] as Map);
    final edited = await _editObject(
      initial,
      index == null ? '添加${widget.title}' : '编辑 ${initial['tag'] ?? ''}',
    );
    if (edited == null || !mounted) return;
    final next = List<dynamic>.from(items);
    if (index == null) {
      next.add(edited);
    } else {
      next[index] = edited;
    }
    await _saveRoot(Map<String, dynamic>.from(_root)
      ..[widget.section] = next);
  }

  Future<void> _deleteItem(int index) async {
    final accepted = await showEditorConfirm(
      context,
      title: '删除${widget.title}',
      message: '删除后会写入配置。',
      confirmLabel: '删除',
      destructive: true,
    );
    if (accepted != true || !mounted) return;
    final next = List<dynamic>.from(_items)..removeAt(index);
    final root = Map<String, dynamic>.from(_root);
    if (next.isEmpty) {
      root.remove(widget.section);
    } else {
      root[widget.section] = next;
    }
    await _saveRoot(root);
  }

  Future<void> _moveItem(int from, int target) async {
    if (from == target) return;
    final next = List<dynamic>.from(_items);
    final item = next.removeAt(from);
    next.insert(target, item);
    await _saveRoot(Map<String, dynamic>.from(_root)
      ..[widget.section] = next);
  }

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    if (!widget.isList) {
      final value = _root[widget.section];
      return ListView(
        padding: const EdgeInsets.fromLTRB(18, 4, 18, 28),
        children: [
          EditorGroup(
            title: widget.title,
            rows: [
              EditorRow(
                title: value is Map ? '已配置' : '未配置',
                subtitle: value is Map
                    ? value.keys.take(4).join(' · ')
                    : '点击添加 ${widget.section} 对象',
                chevron: true,
                onTap: widget.saving
                    ? null
                    : () async {
                        final edited = await _editObject(
                          value is Map
                              ? Map<String, dynamic>.from(value)
                              : <String, dynamic>{},
                          '编辑${widget.title}',
                        );
                        if (edited == null || !mounted) return;
                        await _saveRoot(
                          Map<String, dynamic>.from(_root)
                            ..[widget.section] = edited,
                        );
                      },
              ),
              if (value is Map)
                EditorRow(
                  title: '删除整个 ${widget.section} 段',
                  titleColor: colors.error,
                  onTap: widget.saving
                      ? null
                      : () async {
                          final accepted = await showEditorConfirm(
                            context,
                            title: '删除${widget.title}',
                            message: '整段 ${widget.section} 会从配置移除。',
                            confirmLabel: '删除',
                            destructive: true,
                          );
                          if (accepted != true || !mounted) return;
                          await _saveRoot(
                            Map<String, dynamic>.from(_root)
                              ..remove(widget.section),
                          );
                        },
                ),
            ],
          ),
        ],
      );
    }
    final items = _items;
    return ListView(
      padding: const EdgeInsets.fromLTRB(18, 4, 18, 28),
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                '${items.length} 项 · ${widget.section}',
                style: const TextStyle(fontSize: 12),
              ),
            ),
            prism.FilledButton.icon(
              onPressed: widget.saving ? null : () => _mutateItem(null),
              icon: const Icon(material.Icons.add, size: 18),
              label: const Text('添加'),
            ),
          ],
        ),
        const SizedBox(height: 10),
        EditorGroup(
          rows: [
            if (items.isEmpty)
              EditorEmptyRow(message: '暂无${widget.title}')
            else
              for (var index = 0; index < items.length; index++)
                if (items[index] is Map)
                  EditorRow(
                    title:
                        (items[index] as Map)['tag']?.toString() ??
                        '${widget.title} ${index + 1}',
                    subtitle: (items[index] as Map)['type']?.toString() ?? '',
                    chevron: true,
                    onTap: widget.saving ? null : () => _mutateItem(index),
                    onSwipeDelete: widget.saving
                        ? null
                        : () => _deleteItem(index),
                    dragIndex: widget.saving ? null : index,
                    onDropIndex: widget.saving
                        ? null
                        : (from) => _moveItem(from, index),
                  )
                else
                  EditorRow(
                    title: '保留的非对象项 #${index + 1}',
                    subtitle: jsonEncode(items[index]),
                  ),
          ],
        ),
        const SizedBox(height: 12),
        Text(
          '单条 JSON 全屏编辑；未知字段与非对象项保留，左滑删除、长按排序。',
          style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
        ),
      ],
    );
  }
}
