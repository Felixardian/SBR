part of 'main.dart';

class GeneralConfigEditor extends StatefulWidget {
  const GeneralConfigEditor({super.key, required this.content, required this.saving, required this.onSave});
  final String content;
  final bool saving;
  final Future<void> Function(WireMap fields) onSave;
  @override
  State<GeneralConfigEditor> createState() => _GeneralConfigEditorState();
}

class _GeneralConfigEditorState extends State<GeneralConfigEditor> {
  late final Map<String, dynamic> root;
  final WireMap changes = <String, Object?>{};

  @override
  void initState() {
    super.initState();
    final decoded = jsonDecode(widget.content);
    if (decoded is! Map<String, dynamic>) throw const FormatException('配置根节点必须是 JSON 对象');
    root = decoded;
  }

  Object? readPath(String path) {
    Object? value = root;
    for (final part in path.split('.')) {
      if (value is! Map) return null;
      value = value[part];
    }
    return value;
  }

  String asText(Object? value) => value == null ? '' : value is String ? value : jsonEncode(value);

  List<String> tags(String path) {
    final value = readPath(path);
    if (value is! List) return const [];
    return value.whereType<Map>().map((item) => item['tag'])
        .whereType<String>().where((item) => item.isNotEmpty).toSet().toList();
  }

  void collectModes(Object? value, Set<String> modes) {
    if (value is Map) {
      final mode = value['clash_mode'];
      if (mode is String && mode.isNotEmpty) modes.add(mode);
      for (final child in value.values) { collectModes(child, modes); }
    } else if (value is List) {
      for (final child in value) { collectModes(child, modes); }
    }
  }

  Widget enumField(String label, String key, List<String> options) {
    final current = changes[key] as String? ?? asText(readPath(key));
    final values = <String>{...options, if (current.isNotEmpty) current}.toList();
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 9),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(label, style: const TextStyle(fontSize: 14, fontWeight: FontWeight.w600)),
        const SizedBox(height: 6),
        material.DropdownButtonFormField<String>(
          key: ValueKey(key + current),
          initialValue: current,
          isExpanded: true,
          items: [
            const material.DropdownMenuItem(value: '', child: Text('未设置')),
            for (final item in values.where((item) => item.isNotEmpty))
              material.DropdownMenuItem(value: item, child: Text(item, overflow: TextOverflow.ellipsis)),
          ],
          onChanged: widget.saving ? null : (value) {
            if (value != null) setState(() => changes[key] = value);
          },
          decoration: const material.InputDecoration(isDense: true, border: material.OutlineInputBorder()),
        ),
      ]),
    );
  }

  Widget boolField(String label, String key) {
    final value = changes[key] as bool? ?? (readPath(key) == true);
    return material.SwitchListTile(
      contentPadding: const EdgeInsets.symmetric(horizontal: 16),
      title: Text(label, style: const TextStyle(fontSize: 15)),
      value: value,
      onChanged: widget.saving ? null : (next) => setState(() => changes[key] = next),
    );
  }

  @override
  Widget build(BuildContext context) {
    final colors = context.colorScheme;
    final modes = <String>{'Rule'};
    collectModes(readPath('route.rules'), modes);
    final currentMode = asText(readPath('experimental.clash_api.default_mode'));
    if (currentMode.isNotEmpty) modes.add(currentMode);
    return ListView(
      key: const PageStorageKey('prism-general-editor'),
      padding: const EdgeInsets.fromLTRB(18, 6, 18, 28),
      children: [
        Text('基础运行选项', style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
        const SizedBox(height: 8),
        Surface(color: colors.surfaceContainerLow, child: Column(children: [
          enumField('日志级别', 'log.level', const ['panic', 'fatal', 'error', 'warn', 'info', 'debug', 'trace']),
          const material.Divider(height: 1),
          boolField('日志时间戳', 'log.timestamp'),
        ])),
        const SizedBox(height: 18),
        Text('路由', style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
        const SizedBox(height: 8),
        Surface(color: colors.surfaceContainerLow, child: Column(children: [
          enumField('最终出站', 'route.final', [...tags('outbounds'), ...tags('endpoints'), 'direct', 'block']),
          const Divider(height: 1),
          boolField('自动检测网络接口', 'route.auto_detect_interface'),
          const Divider(height: 1),
          enumField('默认域名解析器', 'route.default_domain_resolver', tags('dns.servers')),
        ])),
        const SizedBox(height: 18),
        Text('Clash API', style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
        const SizedBox(height: 8),
        Surface(color: colors.surfaceContainerLow, child: enumField('默认模式', 'experimental.clash_api.default_mode', modes.toList())),
        const SizedBox(height: 18),
        Text('缓存文件', style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
        const SizedBox(height: 8),
        Surface(color: colors.surfaceContainerLow, child: Column(children: [
          boolField('启用缓存文件', 'experimental.cache_file.enabled'),
          const Divider(height: 1),
          boolField('保存 FakeIP', 'experimental.cache_file.store_fakeip'),
          const Divider(height: 1),
          boolField('保存 RDRC', 'experimental.cache_file.store_rdrc'),
        ])),
        const SizedBox(height: 12),
        Text('只提交本页实际修改的字段。原生端按 revision 校验并合并，未展示字段及数值类型不会经过 Dart JSON 重编码。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
        const SizedBox(height: 14),
        material.FilledButton(
          onPressed: widget.saving || changes.isEmpty ? null : () => widget.onSave(Map<String, Object?>.from(changes)),
          child: widget.saving
              ? const SizedBox(width: 18, height: 18, child: material.CircularProgressIndicator(strokeWidth: 2))
              : Text(changes.isEmpty ? '没有修改' : '保存 ' + changes.length.toString() + ' 项'),
        ),
      ],
    );
  }
}
