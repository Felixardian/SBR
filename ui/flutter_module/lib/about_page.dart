import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';
import 'package:sbr_flutter_ui/tool_shared.dart';

class AboutPage extends StatefulWidget {
  const AboutPage({super.key, required this.bridge, required this.onBack});
  final SbrBridgeClient bridge;
  final VoidCallback onBack;

  @override
  State<AboutPage> createState() => _AboutPageState();
}

class _AboutPageState extends State<AboutPage> {
  WireMap? _data;
  String? _error;
  bool _loading = true;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    try {
      final value = await widget.bridge.getAboutSnapshot();
      if (mounted) setState(() { _data = value; _error = null; _loading = false; });
    } catch (error) {
      if (mounted) setState(() { _error = error.toString(); _loading = false; });
    }
  }

  @override
  Widget build(BuildContext context) {
    final data = _data ?? const <String, Object?>{};
    return ToolPageScaffold(
      title: '关于',
      onBack: widget.onBack,
      onRefresh: _load,
      loading: _loading,
      busy: false,
      error: _error,
      children: [
        ToolSection(title: 'Singbox R', children: [
          EditorRow(title: '应用版本', value: (data['appVersion'] ?? '—').toString()),
          EditorRow(title: '内核', subtitle: (data['coreVersion'] ?? '—').toString()),
          EditorRow(title: '界面', value: (data['ui'] ?? 'Flutter + Prism UI').toString()),
          EditorRow(
            title: '项目仓库',
            subtitle: (data['repository'] ?? 'https://github.com/Felixardian/SBR').toString(),
            chevron: true,
            onTap: () => Clipboard.setData(ClipboardData(text: (data['repository'] ?? '').toString())),
          ),
        ]),
        Padding(
          padding: const EdgeInsets.fromLTRB(4, 12, 4, 0),
          child: Text(
            'sing-box 分支客户端，包含 providers、规则集、可视化配置及相关扩展功能。',
            style: TextStyle(
              fontSize: 12,
              color: prism.Theme.of(context).colorScheme.onSurfaceVariant,
            ),
          ),
        ),
      ],
    );
  }
}
