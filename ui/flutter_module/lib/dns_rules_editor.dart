import 'dart:convert';

// Prism UI 0.1.3 still targets the in-SDK Material widget types.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/dns_condition_tree.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';
import 'package:sbr_flutter_ui/sbr_glass.dart';

class DnsRulesEditor extends StatefulWidget {
  const DnsRulesEditor({
    super.key,
    required this.content,
    required this.saving,
    required this.onSave,
    required this.metadata,
    required this.onToggleEnabled,
    required this.onSaveRemark,
    required this.onDeleteDisabled,
  });

  final String content;
  final bool saving;
  final Future<void> Function(String content) onSave;
  final Map<String, Object?> metadata;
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
    final conditionKeys = rule.keys
        .where(
          (key) => !const {
            'action',
            'server',
            'outbound',
            'rcode',
            'rewrite_ttl',
            'client_subnet',
            'disable_cache',
            'method',
            'no_drop',
            'sniffer',
          }.contains(key),
        )
        .toList();
    final condition = conditionKeys.isEmpty
        ? '无条件'
        : conditionKeys.take(3).join(' · ');
    return [
      if (action != null && action.isNotEmpty) action,
      if (target != null && target.toString().isNotEmpty) target.toString(),
      condition,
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
    final conditioned = await DnsConditionTreeDialog.show(context, initial);
    if (conditioned == null || !mounted) return null;
    final existingAction = initial['action']?.toString() ?? '';
    const actions = ['route', 'reject', 'predefined', 'route-options'];
    if (existingAction.isNotEmpty && !actions.contains(existingAction))
      return Map<String, dynamic>.from(conditioned)
        ..['_localRemark'] = initialRemark;
    var action = existingAction.isEmpty ? 'route' : existingAction;
    final root = jsonDecode(widget.content) as Map<String, dynamic>;
    final dnsRoot = root['dns'],
        rawServers = dnsRoot is Map ? dnsRoot['servers'] : null;
    final servers = <String>{
      if (rawServers is List)
        for (final item in rawServers)
          if (item is Map && item['tag'] is String) (item['tag'] as String),
      if ((initial['server'] ?? initial['outbound']) is String &&
          ((initial['server'] ?? initial['outbound']) as String).isNotEmpty)
        (initial['server'] ?? initial['outbound']) as String,
    }.toList();
    var server = (initial['server'] ?? initial['outbound'] ?? '').toString();
    var rcode = (initial['rcode'] ?? '').toString();
    var ttl = (initial['rewrite_ttl'] ?? '').toString();
    var subnet = (initial['client_subnet'] ?? '').toString();
    var disableCache = initial['disable_cache'] == true;
    final serverController = TextEditingController(text: server);
    final rcodeController = TextEditingController(text: rcode);
    final ttlController = TextEditingController(text: ttl);
    final subnetController = TextEditingController(text: subnet);
    final remarkController = TextEditingController(text: initialRemark);
    String? error;
    final accepted = await showFullScreenEditor<Map<String, dynamic>>(
      context: context,
      child: StatefulBuilder(
        builder: (context, refresh) => prism.AlertDialog(
          title: 'DNS 规则动作',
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
                    if (servers.isNotEmpty)
                      EditorSelectRow(
                        title: '目标 DNS 服务器',
                        value: server,
                        options: servers,
                        onChanged: (value) => refresh(() => server = value),
                      )
                    else
                      EditorTextRow(
                        label: '目标 DNS 服务器',
                        controller: serverController,
                        onChanged: (value) => server = value,
                      ),
                  if (action == 'predefined')
                    EditorTextRow(
                      label: '响应码 rcode',
                      controller: rcodeController,
                      onChanged: (value) => rcode = value,
                    ),
                  EditorSwitchRow(
                    title: '禁用缓存',
                    value: disableCache,
                    onChanged: (value) => refresh(() => disableCache = value),
                  ),
                  EditorTextRow(
                    label: '改写 TTL（秒）',
                    controller: ttlController,
                    keyboardType: TextInputType.number,
                    onChanged: (value) => ttl = value,
                  ),
                  EditorTextRow(
                    label: '客户端子网',
                    controller: subnetController,
                    onChanged: (value) => subnet = value,
                  ),
                  EditorTextRow(
                    label: '备注（仅保存在本机）',
                    controller: remarkController,
                  ),
                  if (error != null)
                    Padding(
                      padding: const EdgeInsets.fromLTRB(16, 12, 16, 12),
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
                if (action == 'route' && server.trim().isEmpty) {
                  refresh(() => error = '请选择目标 DNS 服务器');
                  return;
                }
                final parsedTtl = ttl.trim().isEmpty
                    ? null
                    : int.tryParse(ttl.trim());
                if (ttl.trim().isNotEmpty && parsedTtl == null) {
                  refresh(() => error = 'TTL 必须是整数');
                  return;
                }
                final next = Map<String, dynamic>.from(conditioned)
                  ..['action'] = action;
                if (action == 'route') {
                  next['server'] = server.trim();
                  next.remove('outbound');
                } else {
                  next.remove('server');
                }
                if (action == 'predefined' && rcode.trim().isNotEmpty)
                  next['rcode'] = rcode.trim();
                else
                  next.remove('rcode');
                if (parsedTtl == null)
                  next.remove('rewrite_ttl');
                else
                  next['rewrite_ttl'] = parsedTtl;
                if (subnet.trim().isEmpty)
                  next.remove('client_subnet');
                else
                  next['client_subnet'] = subnet.trim();
                if (disableCache)
                  next['disable_cache'] = true;
                else if (initial.containsKey('disable_cache'))
                  next['disable_cache'] = false;
                else
                  next.remove('disable_cache');
                next['_localRemark'] = remarkController.text;
                Navigator.pop(context, next);
              },
              child: const Text('应用'),
            ),
          ],
        ),
      ),
    );
    serverController.dispose();
    rcodeController.dispose();
    ttlController.dispose();
    subnetController.dispose();
    remarkController.dispose();
    return accepted;
  }

  Future<void> _mutateRule(int? rawIndex) async {
    if (widget.saving) return;
    final current = rawIndex == null
        ? <String, dynamic>{
            'type': 'logical',
            'mode': 'and',
            'rules': <dynamic>[],
            'action': 'route',
          }
        : Map<String, dynamic>.from(rules[rawIndex] as Map);
    final currentRemark = rawIndex == null ? '' : _remarkFor(rawIndex);
    final parsed = await _editRule(current, initialRemark: currentRemark);
    if (parsed == null || !mounted) return;
    final localRemark =
        parsed.remove('_localRemark')?.toString() ?? currentRemark;
    final ruleJson = jsonEncode(parsed);
    final saveRemark = widget.onSaveRemark;
    final next = List<dynamic>.from(rules);
    if (rawIndex == null) {
      next.add(parsed);
    } else {
      next[rawIndex] = parsed;
    }
    await _save(next);
    await saveRemark(ruleJson, localRemark);
  }

  Future<void> _deleteRule(int rawIndex) async {
    if (widget.saving) return;
    final accepted = await showEditorConfirm(
      context,
      title: '删除 DNS 规则',
      message: '删除后会写入配置，并提供短暂的撤销操作。',
      confirmLabel: '删除',
      destructive: true,
    );
    if (accepted != true || !mounted) return;
    final previousContent = const JsonEncoder.withIndent('  ').convert(root);
    final messenger = material.ScaffoldMessenger.of(context);
    final next = List<dynamic>.from(rules)..removeAt(rawIndex);
    await _save(next);
    messenger.showSnackBar(
      material.SnackBar(
        content: const Text('已删除 DNS 规则'),
        action: material.SnackBarAction(
          label: '撤销',
          onPressed: () => widget.onSave(previousContent),
        ),
      ),
    );
  }

  Future<void> _moveTo(int from, int target) async {
    if (widget.saving || from == target) return;
    if (target < 0 || target >= rules.length) return;
    final next = List<dynamic>.from(rules);
    final item = next.removeAt(from);
    next.insert(target, item);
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
      padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                '${entries.length} 条规则 · 原始数组 ${rules.length} 项',
                style: const TextStyle(fontSize: 12),
              ),
            ),
            prism.FilledButton.icon(
              onPressed: widget.saving ? null : () => _mutateRule(null),
              icon: const Icon(material.Icons.add_rounded, size: 18),
              label: const Text('添加'),
            ),
          ],
        ),
        const SizedBox(height: 12),
        EditorGroup(
          rows: [
            if (rules.isEmpty)
              const EditorEmptyRow(message: '暂无 DNS 规则')
            else
              for (final entry in entries)
                EditorRow(
                  title: '规则 ${entry.key + 1}',
                  subtitle: _summary(entry.value),
                  trailing: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      SbrGlassControl.toggle(
                        child: prism.Switch(
                          value: true,
                          onChanged: widget.saving
                              ? null
                              : (value) => widget.onToggleEnabled(
                                  entry.key,
                                  null,
                                  value,
                                  jsonEncode(entry.value),
                                  _remarkFor(entry.key),
                                ),
                        ),
                      ),
                    ],
                  ),
                  onTap: widget.saving ? null : () => _mutateRule(entry.key),
                  onSwipeDelete: widget.saving
                      ? null
                      : () => _deleteRule(entry.key),
                  dragIndex: widget.saving ? null : entry.key,
                  onDropIndex: widget.saving
                      ? null
                      : (from) => _moveTo(from, entry.key),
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
                      '已禁用 DNS 规则',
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
          '支持规则列表、动作/目标、条件树、启用/禁用、设备备注、删除撤销；未知字段、JSON 值类型及非对象数组项保留。',
          style: TextStyle(
            color: prism.Theme.of(context).colorScheme.onSurfaceVariant,
            fontSize: 12,
          ),
        ),
      ],
    );
  }
}
