import 'dart:convert';

// Prism UI 0.1.3 still targets the in-SDK Material widget types.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';

class DnsConfigEditor extends StatefulWidget {
  const DnsConfigEditor({super.key, required this.content, required this.saving,
    required this.onSaveOptions, required this.onSaveServer, required this.onDeleteServer, required this.onSaveContent, this.onOpenRules});
  final String content;
  final bool saving;
  final Future<void> Function(WireMap fields) onSaveOptions;
  final Future<void> Function(int? index, String type, WireMap fields) onSaveServer;
  final Future<void> Function(int index) onDeleteServer;
  final Future<void> Function(String content) onSaveContent;
  final VoidCallback? onOpenRules;
  @override
  State<DnsConfigEditor> createState() => _DnsConfigEditorState();
}

class _DnsConfigEditorState extends State<DnsConfigEditor> {
  late final Map<String, dynamic> root;
  final WireMap changes = <String, Object?>{};
  late final material.TextEditingController subnetController;
  @override
  void initState() {
    super.initState();
    final decoded = jsonDecode(widget.content);
    if (decoded is! Map<String, dynamic>) throw const FormatException('配置根节点必须是 JSON 对象');
    root = decoded;
    subnetController = material.TextEditingController(text: textValue(readPath(root, 'dns.client_subnet')));
  }

  @override
  void dispose() {
    subnetController.dispose();
    super.dispose();
  }

  Object? readPath(Object? source, String path) {
    Object? value = source;
    for (final part in path.split('.')) {
      if (value is! Map) return null;
      value = value[part];
    }
    return value;
  }

  String textValue(Object? value) => value == null ? '' : value is String ? value : value is Map || value is List ? jsonEncode(value) : value.toString();

  List<Map<String, dynamic>> get servers {
    final value = readPath(root, 'dns.servers');
    if (value is! List) return const [];
    return value.whereType<Map>().map((item) => Map<String, dynamic>.from(item)).toList();
  }

  List<String> tags(String path) {
    final value = readPath(root, path);
    if (value is! List) return const [];
    return value.whereType<Map>().map((item) => item['tag']).whereType<String>()
        .where((tag) => tag.isNotEmpty).toSet().toList();
  }

  Future<void> editServer(int? index) async {
    final existing = index == null ? <String, dynamic>{} : servers[index];
    const types = ['local', 'udp', 'tcp', 'tls', 'https', 'quic', 'h3', 'dhcp', 'mdns', 'fakeip'];
    var type = textValue(existing['type']).isEmpty ? 'https' : textValue(existing['type']);
    final controllers = <String, material.TextEditingController>{
      'tag': material.TextEditingController(text: textValue(existing['tag'])),
      'server': material.TextEditingController(text: textValue(existing['server'])),
      'server_port': material.TextEditingController(text: textValue(existing['server_port'])),
      'path': material.TextEditingController(text: textValue(existing['path'])),
      'tls.server_name': material.TextEditingController(text: textValue(readPath(existing, 'tls.server_name'))),
      'detour': material.TextEditingController(text: textValue(existing['detour'])),
      'domain_resolver': material.TextEditingController(text: textValue(existing['domain_resolver'])),
      'strategy': material.TextEditingController(text: textValue(existing['strategy'])),
      'client_subnet': material.TextEditingController(text: textValue(existing['client_subnet'])),
    };
    var insecure = readPath(existing, 'tls.insecure') == true;
    final accepted = await material.showDialog<bool>(
      context: context,
      builder: (context) => material.StatefulBuilder(builder: (context, refresh) {
        Widget field(String key, String label) => material.Padding(
          padding: const EdgeInsets.only(bottom: 10),
          child: material.TextField(controller: controllers[key],
            keyboardType: key == 'server_port' ? TextInputType.number : TextInputType.text,
            decoration: material.InputDecoration(labelText: label, isDense: true)),
        );
        return material.AlertDialog(
          title: material.Text(index == null ? '添加 DNS 服务器' : '编辑 DNS 服务器'),
          content: material.SingleChildScrollView(child: material.Column(mainAxisSize: MainAxisSize.min, children: [
            material.DropdownButtonFormField<String>(
              initialValue: type,
              items: [for (final item in types) material.DropdownMenuItem(value: item, child: material.Text(item))],
              onChanged: (value) { if (value != null) refresh(() => type = value); },
              decoration: const material.InputDecoration(labelText: '类型')),
            const SizedBox(height: 10),
            field('tag', '名称（必填）'),
            if (!const {'local', 'dhcp', 'mdns', 'fakeip'}.contains(type)) ...[
              field('server', '服务器地址'),
              field('server_port', '端口'),
              if (const {'https', 'h3'}.contains(type)) field('path', '路径'),
              field('tls.server_name', 'TLS SNI'),
              material.SwitchListTile(contentPadding: EdgeInsets.zero, title: const material.Text('跳过证书验证'),
                value: insecure, onChanged: (value) => refresh(() => insecure = value)),
            ],
            field('detour', '前置代理'),
            field('domain_resolver', '域名解析器'),
            field('strategy', '解析策略'),
            field('client_subnet', '客户端子网'),
          ])),
          actions: [
            material.TextButton(onPressed: () => Navigator.pop(context, false), child: const material.Text('取消')),
            material.FilledButton(onPressed: () => Navigator.pop(context, true), child: const material.Text('保存')),
          ]);
      }),
    );
    if (accepted == true && mounted) {
      final fields = <String, Object?>{'tag': controllers['tag']!.text.trim()};
      void changed(String path, String value) {
        if (value != textValue(readPath(existing, path))) fields[path] = value;
      }
      for (final key in ['server', 'server_port', 'path', 'tls.server_name', 'detour',
        'domain_resolver', 'strategy', 'client_subnet']) {
        changed(key, controllers[key]!.text);
      }
      if (insecure != (readPath(existing, 'tls.insecure') == true)) fields['tls.insecure'] = insecure;
      await widget.onSaveServer(index, type, fields);
    }
    for (final controller in controllers.values) { controller.dispose(); }
  }

  Widget optionText(String label, String key, List<String> options) {
    final current = changes[key] as String? ?? textValue(readPath(root, 'dns.$key'));
    final values = <String>{...options, if (current.isNotEmpty) current};
    return material.ListTile(title: material.Text(label), subtitle: material.DropdownButton<String>(
      isExpanded: true, value: current,
      items: [
        const material.DropdownMenuItem(value: '', child: material.Text('未设置')),
        for (final item in values.where((item) => item.isNotEmpty))
          material.DropdownMenuItem(value: item, child: material.Text(item)),
      ],
      onChanged: widget.saving ? null : (value) {
        if (value != null) setState(() => changes['dns.$key'] = value);
      }));
  }

  Widget optionBool(String label, String key) {
    final value = changes['dns.$key'] as bool? ?? (readPath(root, 'dns.$key') == true);
    return material.SwitchListTile(title: material.Text(label), value: value,
      onChanged: widget.saving ? null : (next) => setState(() => changes['dns.$key'] = next));
  }

  @override
  Widget build(BuildContext context) {
    final colors = material.Theme.of(context).colorScheme;
    final serverTags = servers.map((item) => textValue(item['tag'])).where((tag) => tag.isNotEmpty).toList();
    return material.ListView(padding: const EdgeInsets.fromLTRB(18, 8, 18, 28), children: [
      material.Row(children: [
        const Expanded(child: material.Text('DNS 服务器', style: material.TextStyle(fontSize: 17, fontWeight: material.FontWeight.w600))),
        material.TextButton.icon(onPressed: widget.saving ? null : () => editServer(null),
          icon: const material.Icon(material.Icons.add, size: 18), label: const material.Text('添加')),
      ]),
      material.Card(child: material.Column(children: [
        if (servers.isEmpty) const material.ListTile(title: material.Text('暂无 DNS 服务器')),
        for (var i = 0; i < servers.length; i++) ...[
          if (i > 0) const material.Divider(height: 1),
          material.ListTile(
            title: material.Text(textValue(servers[i]['tag']).isEmpty ? '未命名服务器' : textValue(servers[i]['tag'])),
            subtitle: material.Text([textValue(servers[i]['type']), textValue(servers[i]['server']),
              textValue(servers[i]['server_port'])].where((v) => v.isNotEmpty).join(' · ')),
            onTap: widget.saving ? null : () => editServer(i),
            trailing: material.IconButton(icon: const material.Icon(material.Icons.delete_outline),
              onPressed: widget.saving ? null : () async {
                final ok = await material.showDialog<bool>(context: context, builder: (context) =>
                  material.AlertDialog(title: const material.Text('删除 DNS 服务器？'),
                    content: material.Text('将删除「' + textValue(servers[i]['tag']) + '」。'),
                    actions: [
                      material.TextButton(onPressed: () => Navigator.pop(context, false), child: const material.Text('取消')),
                      material.FilledButton(onPressed: () => Navigator.pop(context, true), child: const material.Text('删除')),
                    ]));
                if (ok == true) {
                  final previousContent=const JsonEncoder.withIndent('  ').convert(root);
                  final messenger=material.ScaffoldMessenger.of(context);
                  await widget.onDeleteServer(i);
                  messenger.showSnackBar(material.SnackBar(
                    content:const material.Text('已删除 DNS 服务器'),
                    action:material.SnackBarAction(label:'撤销',
                      onPressed:()=>widget.onSaveContent(previousContent)),
                  ));
                }
              })),
        ],
      ])),
      const SizedBox(height: 18),
      const material.Text('DNS 选项', style: material.TextStyle(fontSize: 17, fontWeight: material.FontWeight.w600)),
      material.Card(child: material.Column(children: [
        optionText('最终服务器', 'final', serverTags),
        const material.Divider(height: 1),
        optionText('解析策略', 'strategy', const ['prefer_ipv4', 'prefer_ipv6', 'ipv4_only', 'ipv6_only']),
        const material.Divider(height: 1),
        optionBool('禁用缓存', 'disable_cache'),
        const material.Divider(height: 1),
        optionBool('禁用过期', 'disable_expire'),
        const material.Divider(height: 1),
        optionBool('独立缓存', 'independent_cache'),
        const material.Divider(height: 1),
        optionBool('反向映射', 'reverse_mapping'),
        material.ListTile(title: const material.Text('客户端子网'),
          subtitle: material.TextField(
            controller: subnetController,
            onChanged: (value) => changes['dns.client_subnet'] = value,
            decoration: const material.InputDecoration(hintText: '可选'))),
      ])),
      const SizedBox(height: 12),
      material.FilledButton(onPressed: widget.saving || changes.isEmpty ? null :
        () => widget.onSaveOptions(Map<String, Object?>.from(changes)),
        child: widget.saving ? const material.CircularProgressIndicator(strokeWidth: 2) : const material.Text('保存 DNS 选项')),
      const SizedBox(height: 10),
      if (widget.onOpenRules != null)
        material.Card(child: material.ListTile(
          title: const material.Text('DNS 规则'),
          trailing: const material.Icon(material.Icons.chevron_right),
          onTap: widget.saving ? null : widget.onOpenRules,
        )),
      const SizedBox(height: 10),
      material.Text('DNS 规则由 Flutter 条件树编辑；服务器删除支持撤销。',
        style: material.TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
    ]);
  }
}
