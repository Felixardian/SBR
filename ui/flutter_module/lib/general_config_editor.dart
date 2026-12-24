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
    return EditorSelectRow(
      title: label,
      value: current,
      options: ['', for (final item in values.where((item) => item.isNotEmpty)) item],
      enabled: !widget.saving,
      onChanged: (value) => setState(() => changes[key] = value),
    );
  }

  final Map<String, TextEditingController> _textControllers = {};

  @override
  void dispose() {
    for (final controller in _textControllers.values) {
      controller.dispose();
    }
    super.dispose();
  }

  Widget textField(String label, String key, {bool obscure = false}) {
    final controller = _textControllers.putIfAbsent(
      key,
      () => TextEditingController(text: asText(readPath(key))),
    );
    return EditorValueTextRow(
      label: label,
      controller: controller,
      obscureText: obscure,
    );
  }

  void collectText() {
    for (final entry in _textControllers.entries) {
      final value = entry.value.text.trim();
      if (value != asText(readPath(entry.key))) {
        changes[entry.key] = value;
      }
    }
  }

  Widget boolField(String label, String key) {
    final value = changes[key] as bool? ?? (readPath(key) == true);
    return EditorSwitchRow(
      title: label,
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
        EditorGroup(title: '日志', rows: [
          enumField('日志级别', 'log.level', const ['panic', 'fatal', 'error', 'warn', 'info', 'debug', 'trace']),
          boolField('日志时间戳', 'log.timestamp'),
          boolField('禁用日志', 'log.disabled'),
          textField('输出文件', 'log.output'),
        ]),
        EditorGroup(title: 'DNS', rows: [
          enumField('最终服务器', 'dns.final', tags('dns.servers')),
          enumField('策略', 'dns.strategy', const ['prefer_ipv4', 'prefer_ipv6', 'ipv4_only', 'ipv6_only']),
          boolField('禁用缓存', 'dns.disable_cache'),
          boolField('禁用过期', 'dns.disable_expire'),
          boolField('独立缓存', 'dns.independent_cache'),
          boolField('反向映射', 'dns.reverse_mapping'),
          textField('客户端子网', 'dns.client_subnet'),
        ]),
        EditorGroup(title: '路由', rows: [
          enumField('最终出站', 'route.final', [...tags('outbounds'), ...tags('endpoints'), 'direct', 'block']),
          boolField('自动检测网络接口', 'route.auto_detect_interface'),
          enumField('默认域名解析器', 'route.default_domain_resolver', tags('dns.servers')),
          textField('默认接口', 'route.default_interface'),
          boolField('覆写 Android VPN', 'route.override_android_vpn'),
        ]),
        EditorGroup(title: 'Clash API', rows: [
          enumField('默认模式', 'experimental.clash_api.default_mode', modes.toList()),
          textField('外部控制', 'experimental.clash_api.external_controller'),
          textField('外部 UI', 'experimental.clash_api.external_ui'),
          textField('密钥', 'experimental.clash_api.secret', obscure: true),
        ]),
        EditorGroup(title: 'V2Ray API', rows: [
          textField('监听', 'experimental.v2ray_api.listen'),
        ]),
        EditorGroup(title: '缓存文件', rows: [
          boolField('启用缓存文件', 'experimental.cache_file.enabled'),
          boolField('保存 FakeIP', 'experimental.cache_file.store_fakeip'),
          boolField('保存 RDRC', 'experimental.cache_file.store_rdrc'),
          textField('缓存路径', 'experimental.cache_file.path'),
          textField('缓存 ID', 'experimental.cache_file.cache_id'),
        ]),
        const SizedBox(height: 18),
        Text('只提交本页实际修改的字段。原生端按 revision 校验并合并，未展示字段及数值类型不会经过 Dart JSON 重编码。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
        const SizedBox(height: 14),
        EditorActionButton(
          label: '保存修改',
          busy: widget.saving,
          onPressed: widget.saving ? null : () { collectText(); if (changes.isNotEmpty) widget.onSave(Map<String, Object?>.from(changes)); },
        ),
      ],
    );
  }
}
