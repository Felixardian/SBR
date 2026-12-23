import 'dart:convert';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

class RouteRulesEditor extends StatefulWidget {
  const RouteRulesEditor({super.key, required this.content, required this.saving, required this.onSave});
  final String content;
  final bool saving;
  final Future<void> Function(String content) onSave;
  @override State<RouteRulesEditor> createState() => _RouteRulesEditorState();
}
class _RouteRulesEditorState extends State<RouteRulesEditor> {
  late Map<String, dynamic> _root;
  late Map<String, dynamic> _route;
  late List<dynamic> _rules;
  @override void initState() { super.initState(); _decode(); }
  @override void didUpdateWidget(covariant RouteRulesEditor oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.content != widget.content) _decode();
  }
  void _decode() {
    final decoded = jsonDecode(widget.content);
    if (decoded is! Map<String, dynamic>) throw const FormatException('配置根节点必须是 JSON 对象');
    final route = decoded['route'];
    if (route != null && route is! Map) throw const FormatException('route 必须是 JSON 对象');
    _root = decoded;
    _route = route == null ? <String, dynamic>{} : Map<String, dynamic>.from(route);
    final rules = _route['rules'];
    if (rules != null && rules is! List) throw const FormatException('route.rules 必须是数组');
    _rules = rules is List ? List<dynamic>.from(rules) : <dynamic>[];
  }
  String _summary(Map<String, dynamic> rule) {
    const ignored = <String>{'action','outbound','outbounds','server','disable_cache','rewrite_ttl','method','no_drop','sniffer','clash_mode','type','mode','rules','invert'};
    final conditions = rule.keys.where((key) => !ignored.contains(key)).toList();
    final action = rule['action']?.toString();
    final target = rule['outbound'] ?? rule['outbounds'] ?? rule['server'];
    return [if (action != null && action.isNotEmpty) action, if (target != null) target.toString(), if (conditions.isEmpty) '无条件' else conditions.take(3).join(' · ')].join('  ·  ');
  }
  Future<Map<String, dynamic>?> _editRule(Map<String, dynamic> initial) async {
    final controller = material.TextEditingController(text: const JsonEncoder.withIndent('  ').convert(initial));
    try {
      return await material.showDialog<Map<String, dynamic>>(context: context, builder: (dialogContext) => material.AlertDialog(
        title: const Text('编辑路由规则 JSON'),
        content: SizedBox(width: 720, child: material.TextField(controller: controller, autofocus: true, minLines: 12, maxLines: 22, keyboardType: TextInputType.multiline, style: const TextStyle(fontFamily: 'monospace', fontSize: 12), decoration: const material.InputDecoration(border: material.OutlineInputBorder(), helperText: '保留 sing-box route rule 的原始字段；未知字段不会被过滤。'))),
        actions: [
          material.TextButton(onPressed: () => Navigator.pop(dialogContext), child: const Text('取消')),
          material.FilledButton(onPressed: () {
            try {
              final value = jsonDecode(controller.text);
              if (value is! Map<String, dynamic>) throw const FormatException('规则必须是 JSON 对象');
              Navigator.pop(dialogContext, value);
            } on FormatException catch (error) {
              material.ScaffoldMessenger.maybeOf(dialogContext)?.showSnackBar(material.SnackBar(content: Text(error.message)));
            }
          }, child: const Text('应用')),
        ],
      ));
    } finally { controller.dispose(); }
  }
  Future<void> _mutate(int? index) async {
    if (widget.saving) return;
    final initial = index == null ? <String, dynamic>{'action':'route','outbound':'direct','domain_suffix':<String>[]} : Map<String, dynamic>.from(_rules[index] as Map);
    final edited = await _editRule(initial);
    if (edited == null || !mounted) return;
    final next = List<dynamic>.from(_rules);
    if (index == null) { next.add(edited); } else { next[index] = edited; }
    await _save(next);
  }
  Future<void> _delete(int index) async {
    if (widget.saving) return;
    final accepted = await material.showDialog<bool>(context: context, builder: (dialogContext) => material.AlertDialog(
      title: const Text('删除路由规则'), content: const Text('删除后立即写入配置；需要撤销时请使用原生规则页面。'),
      actions: [material.TextButton(onPressed: () => Navigator.pop(dialogContext, false), child: const Text('取消')), material.TextButton(onPressed: () => Navigator.pop(dialogContext, true), child: const Text('删除'))],
    ));
    if (accepted != true || !mounted) return;
    final next = List<dynamic>.from(_rules)..removeAt(index);
    await _save(next);
  }
  Future<void> _move(int index, int offset) async {
    if (widget.saving) return;
    final target = index + offset;
    if (target < 0 || target >= _rules.length) return;
    final next = List<dynamic>.from(_rules);
    final item = next.removeAt(index); next.insert(target, item);
    await _save(next);
  }
  Future<void> _save(List<dynamic> nextRules) async {
    final nextRoute = Map<String, dynamic>.from(_route)..['rules'] = nextRules;
    final nextRoot = Map<String, dynamic>.from(_root)..['route'] = nextRoute;
    await widget.onSave(const JsonEncoder.withIndent('  ').convert(nextRoot));
  }
  @override Widget build(BuildContext context) {
    final colors = material.Theme.of(context).colorScheme;
    final objectCount = _rules.whereType<Map>().length;
    return ListView(padding: const EdgeInsets.fromLTRB(18, 4, 18, 28), children: [
      Row(children: [
        Expanded(child: Text('$objectCount 条对象规则 · 原始数组 ${_rules.length} 项', style: const TextStyle(fontSize: 12))),
        material.FilledButton.tonalIcon(onPressed: widget.saving ? null : () => _mutate(null), icon: const Icon(material.Icons.add, size: 18), label: const Text('添加')),
      ]),
      const SizedBox(height: 10),
      if (_rules.isEmpty) const Text('暂无路由规则')
      else for (var index = 0; index < _rules.length; index++)
        if (_rules[index] is Map)
          Padding(padding: const EdgeInsets.only(bottom: 8), child: Surface(color: colors.surfaceContainer, child: material.ListTile(
            title: Text('规则 ${index + 1}'),
            subtitle: Text(_summary(Map<String, dynamic>.from(_rules[index] as Map)), maxLines: 2, overflow: TextOverflow.ellipsis),
            trailing: Wrap(mainAxisSize: MainAxisSize.min, children: [
              material.IconButton(tooltip: '上移', onPressed: widget.saving || index == 0 ? null : () => _move(index, -1), icon: const Icon(material.Icons.arrow_upward, size: 18)),
              material.IconButton(tooltip: '下移', onPressed: widget.saving || index == _rules.length - 1 ? null : () => _move(index, 1), icon: const Icon(material.Icons.arrow_downward, size: 18)),
              material.IconButton(tooltip: '编辑 JSON', onPressed: widget.saving ? null : () => _mutate(index), icon: const Icon(material.Icons.edit_outlined)),
              material.IconButton(tooltip: '删除', onPressed: widget.saving ? null : () => _delete(index), icon: const Icon(material.Icons.delete_outline)),
            ]),
            onTap: widget.saving ? null : () => _mutate(index),
          )))
        else
          Padding(padding: const EdgeInsets.only(bottom: 8), child: Surface(color: colors.surfaceContainer, child: ListRow(
            title: Text('保留的非对象项 #${index + 1}'), subtitle: Text(jsonEncode(_rules[index]), maxLines: 2, overflow: TextOverflow.ellipsis),
          ))),
      const SizedBox(height: 12),
      Text('支持新增、完整 JSON 编辑、删除和规则顺序调整。保存只替换 route.rules，保留 route 及配置根节点的其他字段；数组中的非对象项和规则未知字段均保留。禁用、撤销及可视化条件树编辑仍可在原生页面完成。', style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
    ]);
  }
}
