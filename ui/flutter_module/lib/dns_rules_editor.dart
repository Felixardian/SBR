import 'dart:convert';

// Prism UI 0.1.3 still targets the in-SDK Material widget types.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

class DnsRulesEditor extends StatefulWidget {
  const DnsRulesEditor({
    super.key,
    required this.content,
    required this.saving,
    required this.onSave,
  });

  final String content;
  final bool saving;
  final Future<void> Function(String content) onSave;

  @override
  State<DnsRulesEditor> createState() => _DnsRulesEditorState();
}

class _DnsRulesEditorState extends State<DnsRulesEditor> {
  late Map<String, dynamic> root;
  late List<dynamic> rules;

  @override
  void initState() {
    super.initState();
    _decode();
  }

  @override
  void didUpdateWidget(covariant DnsRulesEditor oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.content != widget.content) _decode();
  }

  void _decode() {
    final decoded = jsonDecode(widget.content);
    if (decoded is! Map<String, dynamic>) {
      throw const FormatException('配置根节点必须是 JSON 对象');
    }
    root = decoded;
    final dns = root['dns'];
    final value = dns is Map ? dns['rules'] : null;
    rules = value is List ? List<dynamic>.from(value) : <dynamic>[];
  }

  List<MapEntry<int, Map<String, dynamic>>> get objectRules => [
    for (var i = 0; i < rules.length; i++)
      if (rules[i] is Map)
        MapEntry(i, Map<String, dynamic>.from(rules[i] as Map)),
  ];

  String _summary(Map<String, dynamic> rule) {
    final action = rule['action']?.toString();
    final target = rule['server'] ?? rule['outbound'] ?? rule['rcode'];
    final conditionKeys = rule.keys.where((key) => !const {
      'action', 'server', 'outbound', 'rcode', 'rewrite_ttl',
      'client_subnet', 'disable_cache', 'method', 'no_drop', 'sniffer',
    }.contains(key)).toList();
    final condition = conditionKeys.isEmpty
        ? '无条件'
        : conditionKeys.take(3).join(' · ');
    return [
      if (action != null && action.isNotEmpty) action,
      if (target != null && target.toString().isNotEmpty) target.toString(),
      condition,
    ].join('  ·  ');
  }

  Future<String?> _editRule(String title, String initial) async {
    final controller = material.TextEditingController(text: initial);
    try {
      return await material.showDialog<String>(
        context: context,
        builder: (dialogContext) => material.AlertDialog(
          title: Text(title),
          content: SizedBox(
            width: 620,
            child: material.TextField(
              controller: controller,
              autofocus: true,
              minLines: 12,
              maxLines: 20,
              keyboardType: TextInputType.multiline,
              autocorrect: false,
              enableSuggestions: false,
              style: const TextStyle(fontFamily: 'monospace', fontSize: 12),
              decoration: const material.InputDecoration(
                border: material.OutlineInputBorder(),
                hintText: 'DNS rule JSON object',
              ),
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
                  final parsed = jsonDecode(controller.text);
                  if (parsed is! Map<String, dynamic>) {
                    throw const FormatException('规则必须是 JSON 对象');
                  }
                  Navigator.pop(dialogContext, jsonEncode(parsed));
                } catch (error) {
                  material.ScaffoldMessenger.of(dialogContext).showSnackBar(
                    material.SnackBar(content: Text('JSON 无效：$error')),
                  );
                }
              },
              child: const Text('确定'),
            ),
          ],
        ),
      );
    } finally {
      controller.dispose();
    }
  }

  Future<void> _mutateRule(int? rawIndex) async {
    if (widget.saving) return;
    final current = rawIndex == null ? <String, dynamic>{
      'type': 'logical',
      'mode': 'and',
      'rules': <dynamic>[],
      'action': 'route',
    } : Map<String, dynamic>.from(rules[rawIndex] as Map);
    final result = await _editRule(
      rawIndex == null ? '添加 DNS 规则' : '编辑 DNS 规则',
      const JsonEncoder.withIndent('  ').convert(current),
    );
    if (result == null || !mounted) return;
    final parsed = jsonDecode(result) as Map<String, dynamic>;
    final next = List<dynamic>.from(rules);
    if (rawIndex == null) {
      next.add(parsed);
    } else {
      next[rawIndex] = parsed;
    }
    await _save(next);
  }

  Future<void> _deleteRule(int rawIndex) async {
    if (widget.saving) return;
    final accepted = await material.showDialog<bool>(
      context: context,
      builder: (dialogContext) => material.AlertDialog(
        title: const Text('删除 DNS 规则'),
        content: const Text('Prism 页面暂不提供撤销。需要使用撤销功能时，请在原生 DNS 规则页面执行删除。'),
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
    final next = List<dynamic>.from(rules)..removeAt(rawIndex);
    await _save(next);
  }

  Future<void> _save(List<dynamic> nextRules) async {
    final dns = root['dns'];
    final nextRoot = Map<String, dynamic>.from(root);
    final nextDns = dns is Map
        ? Map<String, dynamic>.from(dns)
        : <String, dynamic>{};
    nextDns['rules'] = nextRules;
    nextRoot['dns'] = nextDns;
    await widget.onSave(const JsonEncoder.withIndent('  ').convert(nextRoot));
  }

  @override
  Widget build(BuildContext context) {
    final entries = objectRules;
    return ListView(
      padding: const EdgeInsets.fromLTRB(18, 4, 18, 28),
      children: [
        Row(children: [
          Expanded(
            child: Text(
              '${entries.length} 条规则 · 原始数组 ${rules.length} 项',
              style: const TextStyle(fontSize: 12),
            ),
          ),
          material.FilledButton.tonalIcon(
            onPressed: widget.saving ? null : () => _mutateRule(null),
            icon: const Icon(material.Icons.add, size: 18),
            label: const Text('添加'),
          ),
        ]),
        const SizedBox(height: 10),
        if (rules.isEmpty)
          const Text('暂无 DNS 规则')
        else
          for (final entry in entries)
            Padding(
              padding: const EdgeInsets.only(bottom: 8),
              child: Surface(
                color: material.Theme.of(context).colorScheme.surfaceContainer,
                child: material.ListTile(
                  title: Text('规则 ${entry.key + 1}'),
                  subtitle: Text(
                    _summary(entry.value),
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                  ),
                  trailing: Wrap(children: [
                    material.IconButton(
                      tooltip: '编辑 JSON',
                      onPressed: widget.saving
                          ? null : () => _mutateRule(entry.key),
                      icon: const Icon(material.Icons.edit_outlined),
                    ),
                    material.IconButton(
                      tooltip: '删除',
                      onPressed: widget.saving
                          ? null : () => _deleteRule(entry.key),
                      icon: const Icon(material.Icons.delete_outline),
                    ),
                  ]),
                  onTap: widget.saving ? null : () => _mutateRule(entry.key),
                ),
              ),
            ),
        const SizedBox(height: 12),
        Text(
          '当前阶段支持规则列表、新增、编辑和删除。规则对象及嵌套条件以 JSON 编辑，'
          '未知字段和数组中的非对象项会保留；禁用规则、备注、条件树可视化编辑和撤销仍由原生页面负责。',
          style: TextStyle(
            color: material.Theme.of(context).colorScheme.onSurfaceVariant,
            fontSize: 12,
          ),
        ),
      ],
    );
  }
}
