import 'dart:convert';

// Prism UI 0.1.3 still targets the in-SDK Material widget types.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

class InboundsEditor extends StatefulWidget {
  const InboundsEditor({
    super.key,
    required this.content,
    required this.saving,
    required this.onSave,
  });

  final String content;
  final bool saving;
  final Future<void> Function(String content) onSave;

  @override
  State<InboundsEditor> createState() => _InboundsEditorState();
}

class _InboundsEditorState extends State<InboundsEditor> {
  late Map<String, dynamic> root;
  late List<dynamic> inbounds;

  @override
  void initState() {
    super.initState();
    _decode();
  }

  @override
  void didUpdateWidget(covariant InboundsEditor oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.content != widget.content) _decode();
  }

  void _decode() {
    final decoded = jsonDecode(widget.content);
    if (decoded is! Map<String, dynamic>) {
      throw const FormatException('配置根节点必须是 JSON 对象');
    }
    root = decoded;
    final raw = root['inbounds'];
    inbounds = raw is List ? List<dynamic>.from(raw) : <dynamic>[];
  }

  String _summary(Map<String, dynamic> inbound) {
    final type = inbound['type']?.toString() ?? '未知类型';
    final tag = inbound['tag']?.toString() ?? '未命名';
    final listen = inbound['listen']?.toString() ?? '';
    final port = inbound['listen_port']?.toString() ?? '';
    return [type, tag, if (listen.isNotEmpty) listen, if (port.isNotEmpty) port]
        .join(' · ');
  }

  Future<Map<String, dynamic>?> _editJson(
    Map<String, dynamic> initial, {
    required bool creating,
  }) async {
    final controller = TextEditingController(
      text: const JsonEncoder.withIndent('  ').convert(initial),
    );
    String? error;
    final result = await material.showDialog<Map<String, dynamic>>(
      context: context,
      barrierDismissible: false,
      builder: (dialogContext) => StatefulBuilder(
        builder: (context, refresh) => material.AlertDialog(
          title: Text(creating ? '新增入站 · JSON' : '编辑入站 · JSON'),
          content: SizedBox(
            width: 720,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                SizedBox(
                  height: 420,
                  child: material.TextField(
                    controller: controller,
                    expands: true,
                    minLines: null,
                    maxLines: null,
                    keyboardType: TextInputType.multiline,
                    autocorrect: false,
                    enableSuggestions: false,
                    style: const TextStyle(fontFamily: 'monospace', fontSize: 12),
                    decoration: const material.InputDecoration(
                      border: material.OutlineInputBorder(),
                      hintText: '入站 JSON 对象',
                      alignLabelWithHint: true,
                    ),
                  ),
                ),
                if (error != null)
                  Align(
                    alignment: Alignment.centerLeft,
                    child: Padding(
                      padding: const EdgeInsets.only(top: 8),
                      child: Text(error!, style: TextStyle(
                        color: material.Theme.of(context).colorScheme.error,
                      )),
                    ),
                  ),
              ],
            ),
          ),
          actions: [
            material.TextButton(
              onPressed: () => Navigator.pop(dialogContext),
              child: const Text('取消'),
            ),
            material.FilledButton(
              onPressed: () {
                try {
                  final value = jsonDecode(controller.text);
                  if (value is! Map<String, dynamic>) {
                    throw const FormatException('入站必须是 JSON 对象');
                  }
                  if ((value['type']?.toString() ?? '').trim().isEmpty) {
                    throw const FormatException('必须填写 type');
                  }
                  if ((value['tag']?.toString() ?? '').trim().isEmpty) {
                    throw const FormatException('必须填写 tag');
                  }
                  Navigator.pop(dialogContext, value);
                } catch (e) {
                  refresh(() => error = e.toString());
                }
              },
              child: const Text('应用'),
            ),
          ],
        ),
      ),
    );
    controller.dispose();
    return result;
  }

  Future<void> _edit(int index) async {
    if (widget.saving || inbounds[index] is! Map) return;
    final edited = await _editJson(
      Map<String, dynamic>.from(inbounds[index] as Map),
      creating: false,
    );
    if (edited == null || !mounted) return;
    final next = List<dynamic>.from(inbounds)..[index] = edited;
    await _save(next);
  }

  Future<void> _add() async {
    if (widget.saving) return;
    final added = await _editJson({
      'type': 'mixed',
      'tag': 'mixed-in',
      'listen': '127.0.0.1',
      'listen_port': 2080,
    }, creating: true);
    if (added == null || !mounted) return;
    final next = List<dynamic>.from(inbounds)..add(added);
    await _save(next);
  }

  Future<void> _delete(int index) async {
    if (widget.saving) return;
    final accepted = await material.showDialog<bool>(
      context: context,
      builder: (dialogContext) => material.AlertDialog(
        title: const Text('删除入站'),
        content: const Text('此操作会从配置中移除该入站，保存后不可在此页面撤销。'),
        actions: [
          material.TextButton(
            onPressed: () => Navigator.pop(dialogContext, false),
            child: const Text('取消'),
          ),
          material.TextButton(
            onPressed: () => Navigator.pop(dialogContext, true),
            child: const Text('删除'),
          ),
        ],
      ),
    );
    if (accepted != true || !mounted) return;
    final next = List<dynamic>.from(inbounds)..removeAt(index);
    await _save(next);
  }

  Future<void> _save(List<dynamic> next) async {
    final nextRoot = Map<String, dynamic>.from(root);
    nextRoot['inbounds'] = next;
    await widget.onSave(const JsonEncoder.withIndent('  ').convert(nextRoot));
  }

  @override
  Widget build(BuildContext context) {
    final entries = [
      for (var i = 0; i < inbounds.length; i++)
        if (inbounds[i] is Map)
          MapEntry(i, Map<String, dynamic>.from(inbounds[i] as Map)),
    ];
    final colors = material.Theme.of(context).colorScheme;
    return ListView(
      padding: const EdgeInsets.fromLTRB(18, 4, 18, 28),
      children: [
        Row(children: [
          Expanded(child: Text(
            '${entries.length} 个入站 · 原始数组 ${inbounds.length} 项',
            style: const TextStyle(fontSize: 12),
          )),
          material.FilledButton.tonalIcon(
            onPressed: widget.saving ? null : _add,
            icon: const Icon(material.Icons.add, size: 18),
            label: const Text('添加'),
          ),
        ]),
        const SizedBox(height: 10),
        if (inbounds.isEmpty) const Text('暂无入站'),
        for (final entry in entries)
          Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: Surface(
              color: colors.surfaceContainer,
              child: material.ListTile(
                title: Text(_summary(entry.value)),
                subtitle: Text('第 ${entry.key + 1} 项 · 完整 JSON 字段保留'),
                trailing: Wrap(children: [
                  material.IconButton(
                    tooltip: '编辑 JSON',
                    onPressed: widget.saving ? null : () => _edit(entry.key),
                    icon: const Icon(material.Icons.edit_outlined),
                  ),
                  material.IconButton(
                    tooltip: '删除',
                    onPressed: widget.saving ? null : () => _delete(entry.key),
                    icon: const Icon(material.Icons.delete_outline),
                  ),
                ]),
                onTap: widget.saving ? null : () => _edit(entry.key),
              ),
            ),
          ),
        const SizedBox(height: 12),
        Text(
          '此阶段提供入站列表、新增、编辑和删除。编辑器保留原始 JSON 中未识别的协议字段与嵌套结构；'
          '原生 Compose 的类型化表单、字段提示和高级用户/TLS/传输编辑仍保留作为完整功能入口。',
          style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
        ),
      ],
    );
  }
}
