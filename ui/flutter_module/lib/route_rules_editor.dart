import 'dart:convert';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/prism_editor_kit.dart';
import 'package:sbr_flutter_ui/route_condition_tree.dart';
import 'package:sbr_flutter_ui/route_rule_import.dart';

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

  String _summary(Map<String, dynamic> rule) {
    const ignored = <String>{
      'action',
      'outbound',
      'outbounds',
      'server',
      'disable_cache',
      'rewrite_ttl',
      'method',
      'no_drop',
      'sniffer',
      'clash_mode',
      'type',
      'mode',
      'rules',
      'invert',
    };
    final conditions = rule.keys
        .where((key) => !ignored.contains(key))
        .toList();
    final action = rule['action']?.toString();
    final target = rule['outbound'] ?? rule['outbounds'] ?? rule['server'];
    return [
      if (action != null && action.isNotEmpty) action,
      if (target != null) target.toString(),
      if (conditions.isEmpty) '无条件' else conditions.take(3).join(' · '),
    ].join('  ·  ');
  }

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

  Future<Map<String, dynamic>?> _editRule(
    Map<String, dynamic> initial, {
    required String initialRemark,
  }) async {
    final conditioned = await RouteConditionTreeDialog.show(context, initial);
    if (conditioned == null || !mounted) return null;
    final existingAction = initial['action']?.toString() ?? '';
    const actions = ['route', 'reject', 'sniff', 'hijack-dns', 'resolve'];
    if (existingAction.isNotEmpty && !actions.contains(existingAction))
      return Map<String, dynamic>.from(conditioned)
        ..['_localRemark'] = initialRemark;
    var action = existingAction.isEmpty ? 'route' : existingAction;
    final root = jsonDecode(widget.content) as Map<String, dynamic>;
    final rawOutbounds = root['outbounds'], rawEndpoints = root['endpoints'];
    final choices = <String>{
      if (rawOutbounds is List)
        for (final item in rawOutbounds)
          if (item is Map && item['tag'] is String) (item['tag'] as String),
      if (rawEndpoints is List)
        for (final item in rawEndpoints)
          if (item is Map && item['tag'] is String) (item['tag'] as String),
      'direct',
      'block',
      if (initial['outbound'] is String &&
          (initial['outbound'] as String).isNotEmpty)
        initial['outbound'] as String,
    }.toList();
    var outbound = (initial['outbound'] ?? '').toString();
    var timeout = (initial['timeout'] ?? '').toString();
    final outboundController = TextEditingController(text: outbound);
    final timeoutController = TextEditingController(text: timeout);
    final remarkController = TextEditingController(text: initialRemark);
    String? error;
    final accepted = await showFullScreenEditor<Map<String, dynamic>>(
      context: context,
      child: StatefulBuilder(
        builder: (context, refresh) => prism.AlertDialog(
          title: '路由动作',
          hasFields: true,
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxHeight: 520, minWidth: 300),
            child: SingleChildScrollView(
              child: EditorGroup(
                rows: [
                  EditorSelectRow(
                    title: '动作',
                    value: action,
                    options: actions,
                    onChanged: (value) => refresh(() => action = value),
                  ),
                  if (action == 'route')
                    if (choices.isNotEmpty)
                      EditorSelectRow(
                        title: '目标出站',
                        value: outbound,
                        options: choices,
                        onChanged: (value) => refresh(() => outbound = value),
                      )
                    else
                      EditorTextRow(
                        label: '目标出站',
                        controller: outboundController,
                        onChanged: (value) => outbound = value,
                      ),
                  if (action == 'sniff' || action == 'resolve')
                    EditorTextRow(
                      label: '超时',
                      controller: timeoutController,
                      hint: '如 1s',
                      onChanged: (value) => timeout = value,
                    ),
                  EditorTextRow(
                    label: '备注（仅保存在本机）',
                    controller: remarkController,
                  ),
                  if (error != null)
                    Padding(
                      padding: const EdgeInsets.fromLTRB(16, 10, 16, 12),
                      child: Text(
                        error!,
                        style: TextStyle(
                          color: prism.Theme.of(context).colorScheme.error,
                        ),
                      ),
                    ),
                ],
              ),
            ),
          ),
          actions: [
            prism.TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('取消'),
            ),
            prism.FilledButton(
              onPressed: () {
                if (action == 'route' && outbound.trim().isEmpty) {
                  refresh(() => error = '请选择目标出站');
                  return;
                }
                final next = Map<String, dynamic>.from(conditioned)
                  ..['action'] = action;
                if (action == 'route')
                  next['outbound'] = outbound.trim();
                else
                  next.remove('outbound');
                if (action == 'sniff' || action == 'resolve') {
                  if (timeout.trim().isEmpty)
                    next.remove('timeout');
                  else
                    next['timeout'] = timeout.trim();
                } else
                  next.remove('timeout');
                if (action != 'reject') {
                  next.remove('method');
                  next.remove('no_drop');
                }
                if (action != 'sniff') next.remove('sniffer');
                next['_localRemark'] = remarkController.text;
                Navigator.pop(context, next);
              },
              child: const Text('应用'),
            ),
          ],
        ),
      ),
    );
    outboundController.dispose();
    timeoutController.dispose();
    remarkController.dispose();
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
      padding: const EdgeInsets.fromLTRB(18, 4, 18, 28),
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
              icon: const Icon(material.Icons.playlist_add, size: 18),
              label: const Text('批量导入'),
            ),
            prism.FilledButton.icon(
              onPressed: widget.saving ? null : () => _mutate(null),
              icon: const Icon(material.Icons.add, size: 18),
              label: const Text('添加'),
            ),
          ],
        ),
        const SizedBox(height: 10),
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
                        prism.Switch(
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
                        icon: const Icon(material.Icons.restore),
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
          '支持条件树、动作/目标、启用/禁用、备注、删除撤销和规则排序；未知字段与非对象数组项保留。',
          style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
        ),
      ],
    );
  }
}
