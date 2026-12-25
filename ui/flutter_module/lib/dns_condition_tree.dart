import 'dart:convert';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

const dnsConditionTypes = <String>[
  'domain',
  'domain_suffix',
  'domain_keyword',
  'domain_regex',
  'query_type',
  'ip_cidr',
  'source_ip_cidr',
  'port',
  'source_port',
  'inbound',
  'network',
  'protocol',
  'client',
  'ip_version',
  'ip_is_private',
  'source_ip_is_private',
  'package_name',
  'auth_user',
  'clash_mode',
  'network_type',
  'network_is_expensive',
  'wifi_ssid',
  'wifi_bssid',
  'rule_set',
  'logical',
];
const _labels = <String, String>{
  'domain': '域名',
  'domain_suffix': '域名后缀',
  'domain_keyword': '域名关键词',
  'domain_regex': '域名正则',
  'query_type': 'DNS 查询类型',
  'ip_cidr': '目标 IP 段',
  'source_ip_cidr': '来源 IP 段',
  'port': '目标端口',
  'source_port': '来源端口',
  'inbound': '入站',
  'network': '网络协议',
  'protocol': '探测协议',
  'client': '客户端',
  'ip_version': 'IP 版本',
  'ip_is_private': '目标为私有 IP',
  'source_ip_is_private': '来源为私有 IP',
  'package_name': '应用包名',
  'auth_user': '认证用户',
  'clash_mode': 'Clash 模式',
  'network_type': '网络类型',
  'network_is_expensive': '计费网络',
  'wifi_ssid': 'Wi-Fi 名称',
  'wifi_bssid': 'Wi-Fi BSSID',
  'rule_set': '规则集',
  'logical': '逻辑组合',
};
const _boolKeys = <String>{
  'ip_is_private',
  'source_ip_is_private',
  'network_is_expensive',
};
dynamic _clone(dynamic value) => jsonDecode(jsonEncode(value));

class DnsConditionTreeDialog extends StatefulWidget {
  const DnsConditionTreeDialog({super.key, required this.rule});
  final Map<String, dynamic> rule;
  static Future<Map<String, dynamic>?> show(
    BuildContext context,
    Map<String, dynamic> rule,
  ) => showFullScreenEditor<Map<String, dynamic>>(
    context: context,
    child: DnsConditionTreeDialog(rule: rule),
  );
  @override
  State<DnsConditionTreeDialog> createState() => _DnsConditionTreeDialogState();
}

class _DnsConditionTreeDialogState extends State<DnsConditionTreeDialog> {
  final _form = GlobalKey<FormState>();
  late Map<String, dynamic> _rule;
  late Map<String, dynamic> _condition;
  @override
  void initState() {
    super.initState();
    _rule = Map<String, dynamic>.from(_clone(widget.rule) as Map);
    _condition = {
      for (final e in _rule.entries)
        if (dnsConditionTypes.contains(e.key) ||
            const {'type', 'mode', 'rules', 'invert'}.contains(e.key))
          e.key: _clone(e.value),
    };
  }

  void _save() {
    if (!(_form.currentState?.validate() ?? false)) return;
    _form.currentState?.save();
    final result = Map<String, dynamic>.from(_rule);
    for (final key in dnsConditionTypes) {
      result.remove(key);
    }
    for (final key in const ['type', 'mode', 'rules', 'invert']) {
      result.remove(key);
    }
    result.addAll(_condition);
    Navigator.of(context).pop(result);
  }

  @override
  Widget build(BuildContext context) => EditorFullScreenPage(
    title: '可视化编辑 DNS 条件',
    child: Form(
      key: _form,
      child: SingleChildScrollView(
        child: _ConditionNode(
          node: _condition,
          depth: 0,
          onChanged: (v) => setState(
            () => _condition = Map<String, dynamic>.from(_clone(v) as Map),
          ),
        ),
      ),
    ),
    actions: [
      prism.TextButton(
        onPressed: () => Navigator.pop(context),
        child: const Text('取消'),
      ),
      prism.FilledButton(onPressed: _save, child: const Text('应用条件')),
    ],
  );
}

class _ConditionNode extends StatefulWidget {
  const _ConditionNode({
    super.key,
    required this.node,
    required this.depth,
    required this.onChanged,
    this.onRemove,
  });
  final Map<String, dynamic> node;
  final int depth;
  final ValueChanged<Map<String, dynamic>> onChanged;
  final VoidCallback? onRemove;
  @override
  State<_ConditionNode> createState() => _ConditionNodeState();
}

class _ConditionNodeState extends State<_ConditionNode> {
  late Map<String, dynamic> n;
  bool get logical => n['type'] == 'logical';
  @override
  void initState() {
    super.initState();
    n = Map<String, dynamic>.from(_clone(widget.node) as Map);
  }

  @override
  void didUpdateWidget(covariant _ConditionNode old) {
    super.didUpdateWidget(old);
    if (!identical(old.node, widget.node))
      n = Map<String, dynamic>.from(_clone(widget.node) as Map);
  }

  void commit() =>
      widget.onChanged(Map<String, dynamic>.from(_clone(n) as Map));
  void add(String key) {
    if (key == 'logical') {
      final children = List<dynamic>.from(
        n['rules'] is List ? n['rules'] as List : const [],
      )..add({'type': 'logical', 'mode': 'and', 'rules': <dynamic>[]});
      n['type'] = 'logical';
      n['mode'] ??= 'and';
      n['rules'] = children;
    } else {
      n[key] = _boolKeys.contains(key) ? true : <dynamic>[];
    }
    commit();
  }

  void childChanged(int i, Map<String, dynamic> value) {
    final a = List<dynamic>.from(n['rules'] as List)..[i] = value;
    n['rules'] = a;
    commit();
  }

  void childRemoved(int i) {
    final a = List<dynamic>.from(n['rules'] as List)..removeAt(i);
    n['rules'] = a;
    commit();
  }

  @override
  Widget build(BuildContext context) {
    final keys = n.keys.where(dnsConditionTypes.contains).toList();
    final children = n['rules'] is List
        ? List<dynamic>.from(n['rules'] as List)
        : <dynamic>[];
    return Padding(
      padding: EdgeInsets.only(left: widget.depth == 0 ? 0 : 16, bottom: 12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (widget.onRemove != null)
            Align(
              alignment: Alignment.centerRight,
              child: prism.IconButton(
                onPressed: widget.onRemove,
                icon: const Icon(material.Icons.close_rounded),
              ),
            ),
          EditorGroup(
            rows: [
              if (logical) ...[
                const EditorRow(title: '逻辑组合'),
                EditorSelectRow(
                  title: '匹配模式',
                  value: n['mode'] == 'or' ? '任一满足 OR' : '全部满足 AND',
                  options: const ['全部满足 AND', '任一满足 OR'],
                  onChanged: (v) {
                    n['mode'] = v == '任一满足 OR' ? 'or' : 'and';
                    commit();
                  },
                ),
                EditorSwitchRow(
                  title: '反转此逻辑组',
                  value: n['invert'] == true,
                  onChanged: (v) {
                    if (v) {
                      n['invert'] = true;
                    } else {
                      n.remove('invert');
                    }
                    commit();
                  },
                ),
                for (var i = 0; i < children.length; i++)
                  if (children[i] is Map)
                    Padding(
                      padding: const EdgeInsets.fromLTRB(12, 8, 12, 0),
                      child: _ConditionNode(
                        key: ValueKey('child-' + i.toString()),
                        node: Map<String, dynamic>.from(children[i] as Map),
                        depth: widget.depth + 1,
                        onChanged: (v) => childChanged(i, v),
                        onRemove: () => childRemoved(i),
                      ),
                    )
                  else
                    EditorRow(
                      title: '保留的非对象条件 #' + (i + 1).toString(),
                      subtitle: jsonEncode(children[i]),
                    ),
                _AddCondition(onAdd: add),
              ] else ...[
                if (keys.isEmpty)
                  const EditorEmptyRow(message: '无可识别条件字段；添加条件不会删除未知字段。'),
                for (final key in keys)
                  _ConditionValue(
                    key: ValueKey(key),
                    keyName: key,
                    value: n[key],
                    onKey: (next) {
                      final v = n.remove(key);
                      n[next] = v;
                      commit();
                    },
                    onValue: (v) {
                      n[key] = v;
                      commit();
                    },
                    onRemove: () {
                      n.remove(key);
                      commit();
                    },
                  ),
                EditorSwitchRow(
                  title: '反转此条件',
                  value: n['invert'] == true,
                  onChanged: (v) {
                    if (v) {
                      n['invert'] = true;
                    } else {
                      n.remove('invert');
                    }
                    commit();
                  },
                ),
                _AddCondition(onAdd: add),
              ],
            ],
          ),
        ],
      ),
    );
  }
}

class _AddCondition extends StatefulWidget {
  const _AddCondition({required this.onAdd});
  final ValueChanged<String> onAdd;
  @override
  State<_AddCondition> createState() => _AddConditionState();
}

class _AddConditionState extends State<_AddCondition> {
  String selected = 'domain_suffix';
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(right: 12),
    child: Row(
      children: [
        Expanded(
          child: EditorSelectRow(
            title: '条件类型',
            value: _labels[selected] ?? selected,
            options: [for (final key in dnsConditionTypes) _labels[key] ?? key],
            onChanged: (v) {
              final key = _labels.entries
                  .firstWhere((e) => e.value == v, orElse: () => MapEntry(v, v))
                  .key;
              setState(() => selected = key);
            },
          ),
        ),
        prism.OutlinedButton.icon(
          onPressed: () => widget.onAdd(selected),
          icon: const Icon(material.Icons.add_rounded, size: 18),
          label: const Text('添加'),
        ),
      ],
    ),
  );
}

class _ConditionValue extends StatelessWidget {
  const _ConditionValue({
    super.key,
    required this.keyName,
    required this.value,
    required this.onKey,
    required this.onValue,
    required this.onRemove,
  });
  final String keyName;
  final dynamic value;
  final ValueChanged<String> onKey;
  final ValueChanged<dynamic> onValue;
  final VoidCallback onRemove;
  @override
  Widget build(BuildContext context) {
    final isBool = _boolKeys.contains(keyName);
    final colors = prism.Theme.of(context).colorScheme;
    return SwipeDeleteRow(
      onDelete: onRemove,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Padding(
            padding: const EdgeInsets.only(right: 4),
            child: Row(
              children: [
                Expanded(
                  child: EditorSelectRow(
                    title: '条件字段',
                    value: _labels[keyName] ?? keyName,
                    options: [
                      for (final key in dnsConditionTypes.where(
                        (v) => v != 'logical',
                      ))
                        _labels[key] ?? key,
                    ],
                    onChanged: (v) {
                      final key = _labels.entries
                          .firstWhere(
                            (e) => e.value == v,
                            orElse: () => MapEntry(v, v),
                          )
                          .key;
                      if (key != keyName) onKey(key);
                    },
                  ),
                ),
              ],
            ),
          ),
          if (isBool)
            EditorSwitchRow(
              title: '匹配为真',
              value: value == true,
              onChanged: onValue,
            )
          else
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 12),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    '值（JSON 字面量）',
                    style: TextStyle(
                      color: colors.onSurfaceVariant,
                      fontSize: 13,
                    ),
                  ),
                  const SizedBox(height: 6),
                  prism.TextFormField(
                    key: ValueKey('value-' + keyName + '-' + jsonEncode(value)),
                    initialValue: const JsonEncoder.withIndent(
                      '  ',
                    ).convert(value),
                    minLines: 1,
                    maxLines: 4,
                    decoration: const prism.InputDecoration(
                      helperText: '字符串请带双引号；数组、数字和字符串按原 JSON 类型保存。',
                      isDense: true,
                    ),
                    validator: (v) {
                      try {
                        jsonDecode(v ?? '');
                        return null;
                      } catch (_) {
                        return '请输入有效 JSON 值';
                      }
                    },
                    onSaved: (v) {
                      try {
                        onValue(jsonDecode(v ?? 'null'));
                      } catch (_) {}
                    },
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }
}
