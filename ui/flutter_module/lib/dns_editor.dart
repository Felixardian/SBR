import 'dart:convert';

// Prism UI 0.1.3 still targets the in-SDK Material widget types.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

class DnsConfigEditor extends StatefulWidget {
  const DnsConfigEditor({
    super.key,
    required this.content,
    required this.saving,
    required this.onSaveOptions,
    required this.onSaveServer,
    required this.onDeleteServer,
    required this.onSaveContent,
    this.onOpenRules,
  });
  final String content;
  final bool saving;
  final Future<void> Function(WireMap fields) onSaveOptions;
  final Future<void> Function(int? index, String type, WireMap fields)
  onSaveServer;
  final Future<void> Function(int index) onDeleteServer;
  final Future<void> Function(String content) onSaveContent;
  final VoidCallback? onOpenRules;
  @override
  State<DnsConfigEditor> createState() => _DnsConfigEditorState();
}

class _DnsConfigEditorState extends State<DnsConfigEditor> {
  late final Map<String, dynamic> root;
  final WireMap changes = <String, Object?>{};
  late final TextEditingController subnetController;
  @override
  void initState() {
    super.initState();
    final decoded = jsonDecode(widget.content);
    if (decoded is! Map<String, dynamic>)
      throw const FormatException('配置根节点必须是 JSON 对象');
    root = decoded;
    subnetController = TextEditingController(
      text: textValue(readPath(root, 'dns.client_subnet')),
    );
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

  String textValue(Object? value) => value == null
      ? ''
      : value is String
      ? value
      : value is Map || value is List
      ? jsonEncode(value)
      : value.toString();

  List<Map<String, dynamic>> get servers {
    final value = readPath(root, 'dns.servers');
    if (value is! List) return const [];
    return value
        .whereType<Map>()
        .map((item) => Map<String, dynamic>.from(item))
        .toList();
  }

  List<String> tags(String path) {
    final value = readPath(root, path);
    if (value is! List) return const [];
    return value
        .whereType<Map>()
        .map((item) => item['tag'])
        .whereType<String>()
        .where((tag) => tag.isNotEmpty)
        .toSet()
        .toList();
  }

  Future<void> editServer(int? index) async {
    final existing = index == null ? <String, dynamic>{} : servers[index];
    // Kernel DNS server types (option/dns.go); fields below are
    // shown only where the type actually has them.
    const types = [
      'local',
      'hosts',
      'udp',
      'tcp',
      'tls',
      'https',
      'quic',
      'h3',
      'dhcp',
      'mdns',
      'fakeip',
      'group',
      'tailscale',
      'ikev2',
      'openconnect',
      'openvpn',
      'sstp',
      'resolved',
    ];
    const remote = {'udp', 'tcp', 'tls', 'https', 'quic', 'h3'};
    const remoteTls = {'tls', 'https', 'quic', 'h3'};
    const localLike = {'local', 'dhcp', 'mdns'};
    const endpoint = {'tailscale', 'ikev2', 'openconnect', 'openvpn', 'sstp'};
    var type = textValue(existing['type']).isEmpty
        ? 'https'
        : textValue(existing['type']);
    String listText(Object? value) => value is List
        ? value.map((e) => e.toString()).join(', ')
        : textValue(value);
    final controllers = <String, TextEditingController>{
      'tag': TextEditingController(text: textValue(existing['tag'])),
      'server': TextEditingController(text: textValue(existing['server'])),
      'server_port': TextEditingController(
        text: textValue(existing['server_port']),
      ),
      'path': TextEditingController(text: listText(existing['path'])),
      'tls.server_name': TextEditingController(
        text: textValue(readPath(existing, 'tls.server_name')),
      ),
      'detour': TextEditingController(text: textValue(existing['detour'])),
      'domain_resolver': TextEditingController(
        text: textValue(existing['domain_resolver']),
      ),
      'interface': TextEditingController(text: listText(existing['interface'])),
      'neighbor_domain': TextEditingController(
        text: listText(existing['neighbor_domain']),
      ),
      'inet4_range': TextEditingController(
        text: textValue(existing['inet4_range']),
      ),
      'inet6_range': TextEditingController(
        text: textValue(existing['inet6_range']),
      ),
      'predefined': TextEditingController(
        text: existing['predefined'] == null
            ? ''
            : const JsonEncoder.withIndent(
                '  ',
              ).convert(existing['predefined']),
      ),
      'endpoint': TextEditingController(text: textValue(existing['endpoint'])),
      'service': TextEditingController(text: textValue(existing['service'])),
    };
    var insecure = readPath(existing, 'tls.insecure') == true;
    var preferGo = existing['prefer_go'] == true;
    var acceptDefault = existing['accept_default_resolvers'] == true;
    var acceptSearch = existing['accept_search_domain'] == true;
    final members = <String>{
      if (existing['servers'] is List)
        ...(existing['servers'] as List).map((e) => e.toString()),
    };
    // Group members: other servers, never group/fakeip/self.
    final memberOptions = [
      for (final server in servers)
        if (textValue(server['tag']).isNotEmpty &&
            textValue(server['tag']) != textValue(existing['tag']) &&
            !const {'group', 'fakeip'}.contains(textValue(server['type'])))
          textValue(server['tag']),
    ];
    final accepted = await showEditorFormDialog(
      context,
      title: index == null ? '添加 DNS 服务器' : '编辑 DNS 服务器',
      builder: (context) => StatefulBuilder(
        builder: (context, refresh) {
          Widget field(String key, String label, {int maxLines = 1}) =>
              EditorTextRow(
                label: label,
                controller: controllers[key]!,
                maxLines: maxLines,
                keyboardType: key == 'server_port'
                    ? TextInputType.number
                    : TextInputType.text,
              );
          return EditorGroup(
            rows: [
              EditorSelectRow(
                title: '类型',
                value: type,
                options: types,
                onChanged: (value) => refresh(() => type = value),
              ),
              field('tag', '名称（必填）'),
              if (remote.contains(type)) ...[
                field('server', '服务器地址'),
                field('server_port', '端口'),
                if (const {'https', 'h3'}.contains(type)) field('path', '路径'),
                if (remoteTls.contains(type)) ...[
                  field('tls.server_name', 'TLS SNI'),
                  EditorSwitchRow(
                    title: '跳过证书验证',
                    value: insecure,
                    onChanged: (value) => refresh(() => insecure = value),
                  ),
                ],
                field('detour', '前置代理'),
                field('domain_resolver', '域名解析器'),
              ],
              if (localLike.contains(type)) ...[
                if (type != 'local') field('interface', '接口'),
                field('detour', '前置代理'),
                EditorSwitchRow(
                  title: 'prefer_go',
                  value: preferGo,
                  onChanged: (value) => refresh(() => preferGo = value),
                ),
                field('neighbor_domain', '邻居域名（逗号分隔）'),
              ],
              if (type == 'hosts') ...[
                field('path', 'hosts 文件路径（逗号分隔）'),
                field('predefined', '预定义（JSON 对象）', maxLines: 6),
              ],
              if (type == 'fakeip') ...[
                field('inet4_range', 'IPv4 范围'),
                field('inet6_range', 'IPv6 范围'),
              ],
              if (type == 'group') ...[
                if (memberOptions.isEmpty)
                  const EditorEmptyRow(message: '暂无可加入的成员服务器'),
                for (final tag in memberOptions)
                  EditorCheckboxRow(
                    title: tag,
                    value: members.contains(tag),
                    onChanged: (value) => refresh(() {
                      if (value == true) {
                        members.add(tag);
                      } else {
                        members.remove(tag);
                      }
                    }),
                  ),
              ],
              if (endpoint.contains(type)) ...[
                field('endpoint', '端点'),
                EditorSwitchRow(
                  title: '接受默认解析器',
                  value: acceptDefault,
                  onChanged: (value) => refresh(() => acceptDefault = value),
                ),
                EditorSwitchRow(
                  title: '接受搜索域',
                  value: acceptSearch,
                  onChanged: (value) => refresh(() => acceptSearch = value),
                ),
              ],
              if (type == 'resolved') ...[
                field('service', '服务'),
                EditorSwitchRow(
                  title: '接受默认解析器',
                  value: acceptDefault,
                  onChanged: (value) => refresh(() => acceptDefault = value),
                ),
              ],
            ],
          );
        },
      ),
    );
    if (accepted == true && mounted) {
      final fields = <String, Object?>{'tag': controllers['tag']!.text.trim()};
      void put(String path, Object? value) => fields[path] = value;
      List<String> splitList(String text) => text
          .split(',')
          .map((e) => e.trim())
          .where((e) => e.isNotEmpty)
          .toList();
      if (remote.contains(type)) {
        put('server', controllers['server']!.text);
        put('server_port', controllers['server_port']!.text);
        if (const {'https', 'h3'}.contains(type)) {
          put('path', controllers['path']!.text);
        }
        if (remoteTls.contains(type)) {
          put('tls.server_name', controllers['tls.server_name']!.text);
          put('tls.insecure', insecure);
        }
        put('detour', controllers['detour']!.text);
        put('domain_resolver', controllers['domain_resolver']!.text);
      }
      if (localLike.contains(type)) {
        if (type == 'dhcp') put('interface', controllers['interface']!.text);
        if (type == 'mdns') {
          put('interface', splitList(controllers['interface']!.text));
        }
        put('detour', controllers['detour']!.text);
        put('prefer_go', preferGo);
        put('neighbor_domain', splitList(controllers['neighbor_domain']!.text));
      }
      if (type == 'hosts') {
        put('path', splitList(controllers['path']!.text));
        put('predefined', controllers['predefined']!.text);
      }
      if (type == 'fakeip') {
        put('inet4_range', controllers['inet4_range']!.text);
        put('inet6_range', controllers['inet6_range']!.text);
      }
      if (type == 'group') put('servers', members.toList());
      if (endpoint.contains(type)) {
        put('endpoint', controllers['endpoint']!.text);
        put('accept_default_resolvers', acceptDefault);
        put('accept_search_domain', acceptSearch);
      }
      if (type == 'resolved') {
        put('service', controllers['service']!.text);
        put('accept_default_resolvers', acceptDefault);
      }
      await widget.onSaveServer(index, type, fields);
    }
    for (final controller in controllers.values) {
      controller.dispose();
    }
  }

  Widget optionText(String label, String key, List<String> options) {
    final current =
        changes[key] as String? ?? textValue(readPath(root, 'dns.$key'));
    final values = <String>{...options, if (current.isNotEmpty) current};
    return EditorSelectRow(
      title: label,
      value: current,
      options: [
        '',
        for (final item in values.where((item) => item.isNotEmpty)) item,
      ],
      enabled: !widget.saving,
      onChanged: (value) => setState(() => changes['dns.$key'] = value),
    );
  }

  Widget optionBool(String label, String key) {
    final value =
        changes['dns.$key'] as bool? ?? (readPath(root, 'dns.$key') == true);
    return EditorSwitchRow(
      title: label,
      value: value,
      onChanged: widget.saving
          ? null
          : (next) => setState(() => changes['dns.$key'] = next),
    );
  }

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    final serverTags = servers
        .map((item) => textValue(item['tag']))
        .where((tag) => tag.isNotEmpty)
        .toList();
    return ListView(
      padding: const EdgeInsets.fromLTRB(18, 8, 18, 28),
      children: [
        EditorGroup(
          title: 'DNS 服务器',
          trailing: prism.TextButton.icon(
            onPressed: widget.saving ? null : () => editServer(null),
            icon: const Icon(material.Icons.add, size: 18),
            label: const Text('添加'),
          ),
          rows: [
            if (servers.isEmpty) const EditorEmptyRow(message: '暂无 DNS 服务器'),
            for (var i = 0; i < servers.length; i++)
              EditorRow(
                title: textValue(servers[i]['tag']).isEmpty
                    ? '未命名服务器'
                    : textValue(servers[i]['tag']),
                subtitle: [
                  textValue(servers[i]['type']),
                  textValue(servers[i]['server']),
                  textValue(servers[i]['server_port']),
                ].where((v) => v.isNotEmpty).join(' · '),
                onTap: widget.saving ? null : () => editServer(i),
                onSwipeDelete: widget.saving
                    ? null
                    : () async {
                          final ok = await showEditorConfirm(
                            context,
                            title: '删除 DNS 服务器？',
                            message:
                                '将删除「' + textValue(servers[i]['tag']) + '」。',
                            confirmLabel: '删除',
                            destructive: true,
                          );
                          if (ok) {
                            final previousContent =
                                const JsonEncoder.withIndent(
                                  '  ',
                                ).convert(root);
                            final messenger = material.ScaffoldMessenger.of(
                              context,
                            );
                            await widget.onDeleteServer(i);
                            messenger.showSnackBar(
                              material.SnackBar(
                                content: const Text('已删除 DNS 服务器'),
                                action: material.SnackBarAction(
                                  label: '撤销',
                                  onPressed: () =>
                                      widget.onSaveContent(previousContent),
                                ),
                              ),
                            );
                          }
                        },
              ),
          ],
        ),
        EditorGroup(
          title: 'DNS 选项',
          rows: [
            optionText('最终服务器', 'final', serverTags),
            optionText('解析策略', 'strategy', const [
              'prefer_ipv4',
              'prefer_ipv6',
              'ipv4_only',
              'ipv6_only',
            ]),
            optionBool('禁用缓存', 'disable_cache'),
            optionBool('禁用过期', 'disable_expire'),
            optionBool('独立缓存', 'independent_cache'),
            optionBool('反向映射', 'reverse_mapping'),
            EditorTextRow(
              label: '客户端子网',
              controller: subnetController,
              hint: '可选',
              onChanged: (value) => changes['dns.client_subnet'] = value,
            ),
          ],
        ),
        const SizedBox(height: 18),
        EditorActionButton(
          label: '保存 DNS 选项',
          busy: widget.saving,
          onPressed: widget.saving || changes.isEmpty
              ? null
              : () => widget.onSaveOptions(Map<String, Object?>.from(changes)),
        ),
        const SizedBox(height: 10),
        if (widget.onOpenRules != null)
          EditorGroup(
            rows: [
              EditorRow(
                title: 'DNS 规则',
                chevron: true,
                onTap: widget.saving ? null : widget.onOpenRules,
              ),
            ],
          ),
        const SizedBox(height: 10),
        Text(
          'DNS 规则由 Flutter 条件树编辑；服务器删除支持撤销。',
          style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
        ),
      ],
    );
  }
}
