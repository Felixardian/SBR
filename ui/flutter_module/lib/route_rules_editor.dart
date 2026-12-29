import 'dart:convert';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/prism_editor_kit.dart';
import 'package:sbr_flutter_ui/route_rule_import.dart';
import 'package:sbr_flutter_ui/sbr_glass.dart';

class RouteRulesEditor extends StatefulWidget {
  const RouteRulesEditor({
    super.key,
    required this.content,
    required this.saving,
    required this.metadata,
    required this.onSave,
    required this.onToggleEnabled,
    required this.onSaveRemark,
    required this.onDeleteDisabled,
  });
  final String content;
  final bool saving;
  final Map<String, Object?> metadata;
  final Future<void> Function(String content) onSave;
  final Future<void> Function(
    int? rawIndex,
    int? disabledIndex,
    bool enabled,
    String ruleJson,
    String remark,
  )
  onToggleEnabled;
  final Future<void> Function(String ruleJson, String remark) onSaveRemark;
  final Future<void> Function(int disabledIndex, String ruleJson)
  onDeleteDisabled;
  @override
  State<RouteRulesEditor> createState() => _RouteRulesEditorState();
}

class _RouteRulesEditorState extends State<RouteRulesEditor> {
  late Map<String, dynamic> _root;
  late Map<String, dynamic> _route;
  late List<dynamic> _rules;
  @override
  void initState() {
    super.initState();
    _decode();
  }

  @override
  void didUpdateWidget(covariant RouteRulesEditor oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.content != widget.content) _decode();
  }

  void _decode() {
    final decoded = jsonDecode(widget.content);
    if (decoded is! Map<String, dynamic>)
      throw const FormatException('配置根节点必须是 JSON 对象');
    final route = decoded['route'];
    if (route != null && route is! Map)
      throw const FormatException('route 必须是 JSON 对象');
    _root = decoded;
    _route = route == null
        ? <String, dynamic>{}
        : Map<String, dynamic>.from(route);
    final rules = _route['rules'];
    if (rules != null && rules is! List)
      throw const FormatException('route.rules 必须是数组');
    _rules = rules is List ? List<dynamic>.from(rules) : <dynamic>[];
  }

  String _summary(Map<String, dynamic> rule) => routeRuleSummary(rule);

  String _remarkFor(int rawIndex) {
    final active = widget.metadata['active'];
    if (active is! List) return '';
    for (final item in active)
      if (item is Map && item['rawIndex'] == rawIndex)
        return item['remark']?.toString() ?? '';
    return '';
  }

  List<Map<String, Object?>> get _disabledEntries =>
      (widget.metadata['disabled'] as List? ?? const [])
          .whereType<Map>()
          .map((item) => Map<String, Object?>.from(item))
          .toList(growable: false);

  /// Single-rule JSON editing (user decision .42): the whole rule
  /// object is edited as highlighted JSON on a full-screen page,
  /// replacing the condition-tree + action form. Nothing is
  /// dropped or rewritten: unknown fields round-trip verbatim,
  /// only the local remark stays outside the JSON.
  Future<Map<String, dynamic>?> _editRule(
    Map<String, dynamic> initial, {
    required String initialRemark,
  }) async {
    final controller = JsonHighlightController(
      text: const JsonEncoder.withIndent('  ').convert(initial),
    );
    final remarkController = TextEditingController(text: initialRemark);
    String? error;
    final accepted = await showFullScreenEditor<Map<String, dynamic>>(
      context: context,
      child: StatefulBuilder(
        builder: (context, refresh) => prism.AlertDialog(
          title: '编辑路由规则',
          hasFields: true,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Text(
                '配置内容',
                style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600),
              ),
              const SizedBox(height: 8),
              SizedBox(
                height: MediaQuery.sizeOf(context).height * 0.52,
                child: prism.TextField(
                  controller: controller,
                  expands: true,
                  maxLines: null,
                  textAlignVertical: TextAlignVertical.top,
                  style: const TextStyle(
                    fontFamily: 'monospace',
                    fontSize: 13,
                    height: 1.45,
                  ),
                  keyboardType: TextInputType.multiline,
                  autocorrect: false,
                  enableSuggestions: false,
                  decoration: const prism.InputDecoration(
                    hintText: '单条规则 JSON 对象',
                  ),
                ),
              ),
              const SizedBox(height: 6),
              const Text(
                '单条规则的完整 JSON 对象；未知字段保留，保存前校验。',
                style: TextStyle(fontSize: 12),
              ),
              const SizedBox(height: 12),
              EditorGroup(
                rows: [
                  EditorTextRow(
                    label: '备注（仅保存在本机）',
                    controller: remarkController,
                  ),
                ],
              ),
              if (error != null)
                Padding(
                  padding: const EdgeInsets.only(top: 12),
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
                  if (value.isEmpty) {
                    throw const FormatException('规则不能为空对象');
                  }
                  if (value['type'] == 'logical') {
                    if (!{'and', 'or'}.contains(value['mode'])) {
                      throw const FormatException(
                        'logical 规则的 mode 必须是 and 或 or',
                      );
                    }
                    if (value['rules'] is! List ||
                        (value['rules'] as List).isEmpty) {
                      throw const FormatException('logical 规则必须有非空 rules 数组');
                    }
                  }
                  final action = value['action']?.toString();
                  if ((action == null || action == 'route') &&
                      (value['outbound']?.toString() ?? '').trim().isEmpty) {
                    throw const FormatException('route 动作必须填写 outbound 目标出站');
                  }
                  value['_localRemark'] = remarkController.text;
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
    // Dispose after the pop animation: the exiting page still
    // builds with these controllers for a few frames.
    Future<void>.delayed(const Duration(milliseconds: 600), () {
      controller.dispose();
      remarkController.dispose();
    });
    return accepted;
  }

  Future<void> _mutate(int? index) async {
    if (widget.saving) return;
    final initial = index == null
        ? <String, dynamic>{
            'action': 'route',
            'outbound': 'direct',
            'domain_suffix': <String>[],
          }
        : Map<String, dynamic>.from(_rules[index] as Map);
    final currentRemark = index == null ? '' : _remarkFor(index);
    final edited = await _editRule(initial, initialRemark: currentRemark);
    if (edited == null || !mounted) return;
    final localRemark =
        edited.remove('_localRemark')?.toString() ?? currentRemark;
    final ruleJson = jsonEncode(edited);
    final saveRemark = widget.onSaveRemark;
    final next = List<dynamic>.from(_rules);
    if (index == null) {
      next.add(edited);
    } else {
      next[index] = edited;
    }
    await _save(next);
    await saveRemark(ruleJson, localRemark);
  }

  Future<void> _importRules() async {
    if (widget.saving) return;
    final controller = TextEditingController();
    final input = await showFullScreenEditor<String>(
      context: context,
      child: prism.AlertDialog(
        title: '批量导入路由规则',
        hasFields: true,
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxHeight: 520, minWidth: 300),
          child: prism.TextField(
            controller: controller,
            minLines: 10,
            maxLines: 18,
            style: const TextStyle(fontFamily: 'monospace', fontSize: 12),
            decoration: const prism.InputDecoration(
              hintText: '每行一条：DOMAIN-SUFFIX,example.com,proxy',
              helperText: '支持 JSON、Clash 规则和 条件=值,目标；以 # 开头的行为注释。',
            ),
          ),
        ),
        actions: [
          prism.TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('取消'),
          ),
          prism.FilledButton(
            onPressed: () => Navigator.pop(context, controller.text),
            child: const Text('解析'),
          ),
        ],
      ),
    );
    if (input == null || !mounted) return;
    final parsed = parseRouteRuleLines(input);
    if (parsed.rules.isEmpty) {
      await showFullScreenEditor<void>(
        context: context,
        child: prism.AlertDialog(
          title: '没有可导入的规则',
          child: Text(
            parsed.errors.isEmpty ? '没有识别到规则。' : parsed.errors.join('\\n'),
          ),
          actions: [
            prism.TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('确定'),
            ),
          ],
        ),
      );
      return;
    }
    if (parsed.errors.isNotEmpty) {
      final accepted = await showEditorConfirm(
        context,
        title: '识别到 ${parsed.rules.length} 条规则',
        message: '以下行无法识别，将跳过：\\n${parsed.errors.join('\\n')}',
        confirmLabel: '导入可识别项',
      );
      if (accepted != true || !mounted) return;
    }
    await _save([..._rules, ...parsed.rules]);
  }

  Future<void> _delete(int index) async {
    if (widget.saving) return;
    final accepted = await showEditorConfirm(
      context,
      title: '删除路由规则',
      message: '删除后会写入配置，并提供短暂的撤销操作。',
      confirmLabel: '删除',
      destructive: true,
    );
    if (accepted != true || !mounted) return;
    final previousContent = const JsonEncoder.withIndent('  ').convert(_root);
    final messenger = material.ScaffoldMessenger.of(context);
    final next = List<dynamic>.from(_rules)..removeAt(index);
    await _save(next);
    messenger.showSnackBar(
      material.SnackBar(
        content: const Text('已删除路由规则'),
        action: material.SnackBarAction(
          label: '撤销',
          onPressed: () => widget.onSave(previousContent),
        ),
      ),
    );
  }

  Future<void> _moveTo(int from, int target) async {
    if (widget.saving || from == target) return;
    if (target < 0 || target >= _rules.length) return;
    final next = List<dynamic>.from(_rules);
    final item = next.removeAt(from);
    next.insert(target, item);
    await _save(next);
  }

  Future<void> _save(List<dynamic> nextRules) async {
    final nextRoute = Map<String, dynamic>.from(_route)..['rules'] = nextRules;
    final nextRoot = Map<String, dynamic>.from(_root)..['route'] = nextRoute;
    await widget.onSave(const JsonEncoder.withIndent('  ').convert(nextRoot));
  }

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    final objectCount = _rules.whereType<Map>().length;
    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                '$objectCount 条对象规则 · 原始数组 ${_rules.length} 项',
                style: const TextStyle(fontSize: 12),
              ),
            ),
            prism.TextButton.icon(
              onPressed: widget.saving ? null : _importRules,
              icon: const Icon(material.Icons.playlist_add_rounded, size: 18),
              label: const Text('批量导入'),
            ),
            prism.FilledButton.icon(
              onPressed: widget.saving ? null : () => _mutate(null),
              icon: const Icon(material.Icons.add_rounded, size: 18),
              label: const Text('添加'),
            ),
          ],
        ),
        const SizedBox(height: 12),
        EditorGroup(
          rows: [
            if (_rules.isEmpty)
              const EditorEmptyRow(message: '暂无路由规则')
            else
              for (var index = 0; index < _rules.length; index++)
                if (_rules[index] is Map)
                  EditorRow(
                    title: '规则 ${index + 1}',
                    subtitle: _summary(
                      Map<String, dynamic>.from(_rules[index] as Map),
                    ),
                    trailing: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        SbrGlassControl.toggle(
                          child: prism.Switch(
                            value: true,
                            onChanged: widget.saving
                                ? null
                                : (value) => widget.onToggleEnabled(
                                    index,
                                    null,
                                    value,
                                    jsonEncode(_rules[index]),
                                    _remarkFor(index),
                                  ),
                          ),
                        ),
                      ],
                    ),
                    onTap: widget.saving ? null : () => _mutate(index),
                    onSwipeDelete: widget.saving ? null : () => _delete(index),
                    dragIndex: widget.saving ? null : index,
                    onDropIndex: widget.saving
                        ? null
                        : (from) => _moveTo(from, index),
                  )
                else
                  EditorRow(
                    title: '保留的非对象项 #${index + 1}',
                    subtitle: jsonEncode(_rules[index]),
                  ),
          ],
        ),
        if (_disabledEntries.isNotEmpty)
          EditorGroup(
            title: '已禁用（仅本机）',
            rows: [
              for (final item in _disabledEntries)
                EditorRow(
                  title:
                      (jsonDecode(item['ruleJson']?.toString() ?? '{}')
                              as Map)['action']
                          ?.toString() ??
                      '已禁用规则',
                  subtitle: item['remark']?.toString() ?? '',
                  trailing: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      prism.IconButton(
                        tooltip: '恢复启用',
                        onPressed: widget.saving
                            ? null
                            : () => widget.onToggleEnabled(
                                null,
                                item['disabledIndex'] as int,
                                true,
                                item['ruleJson'].toString(),
                                item['remark']?.toString() ?? '',
                              ),
                        icon: const Icon(material.Icons.restore_rounded),
                      ),
                    ],
                  ),
                  onSwipeDelete: widget.saving
                      ? null
                      : () => widget.onDeleteDisabled(
                          item['disabledIndex'] as int,
                          item['ruleJson'].toString(),
                        ),
                ),
            ],
          ),
        const SizedBox(height: 12),
        Text(
          '点规则以单条 JSON 全屏编辑；启用/禁用、备注、删除撤销和规则排序保留，未知字段与非对象数组项不丢。',
          style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
        ),
      ],
    );
  }
}

/// Human summary of one route rule: action, target and the
/// actual match conditions with values. Logical rules recurse
/// into their sub-rules; `clash_mode`/`network_type` etc. are
/// conditions, not noise. A rule with truly no condition
/// matches all traffic and says so instead of "无条件".
String routeRuleSummary(Map<String, dynamic> rule) {
  final action = rule['action']?.toString();
  final target = rule['outbound'] ?? rule['outbounds'] ?? rule['server'];
  final conditions = _ruleConditions(rule);
  return [
    if (action != null && action.isNotEmpty) action,
    if (target != null) _conditionValue(target),
    if (conditions.isEmpty)
      '全部流量'
    else
      [
        ...conditions.take(4),
        if (conditions.length > 4) '+${conditions.length - 4}',
      ].join(' · '),
  ].join('  ·  ');
}

const _ruleActionKeys = <String>{
  'action',
  'outbound',
  'outbounds',
  'server',
  // Action parameters, not match conditions.
  'disable_cache',
  'rewrite_ttl',
  'method',
  'no_drop',
  'sniffer',
  'strategy',
  'route_only',
  'override_address',
  'override_port',
  'udp_disable_domain_unmapping',
  'udp_connect',
  'udp_timeout',
  'tls_fragment',
  'tls_record_fragment',
  'tls_spoof',
  'tls_spoof_method',
};

List<String> _ruleConditions(Map<String, dynamic> rule) {
  final out = <String>[];
  if (rule['type'] == 'logical') {
    final mode = rule['mode']?.toString() ?? 'and';
    final subs = rule['rules'];
    final parts = <String>[
      if (subs is List)
        for (final sub in subs)
          if (sub is Map) ..._ruleConditions(Map<String, dynamic>.from(sub)),
    ];
    if (parts.isNotEmpty) {
      out.add('${mode.toUpperCase()}(${parts.join(', ')})');
    }
  }
  for (final entry in rule.entries) {
    if (_ruleActionKeys.contains(entry.key)) continue;
    if (entry.key == 'type' || entry.key == 'mode' || entry.key == 'rules') {
      continue;
    }
    if (entry.key == 'invert') {
      if (entry.value == true) out.add('取反 invert');
      continue;
    }
    out.add('${entry.key}=${_conditionValue(entry.value)}');
  }
  return out;
}

String _conditionValue(Object? value) {
  final text = switch (value) {
    List list => list.map((e) => e.toString()).join('/'),
    Map map => jsonEncode(map),
    _ => value.toString(),
  };
  return text.length > 42 ? '${text.substring(0, 42)}…' : text;
}
