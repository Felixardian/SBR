import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/tool_shared.dart';

class BackupRestorePage extends StatefulWidget {
  const BackupRestorePage({
    super.key,
    required this.bridge,
    required this.profileId,
    required this.profileName,
    required this.onBack,
    this.onChanged,
  });

  final SbrBridgeClient bridge;
  final int profileId;
  final String profileName;
  final VoidCallback onBack;
  final VoidCallback? onChanged;

  @override
  State<BackupRestorePage> createState() => _BackupRestorePageState();
}

class _BackupRestorePageState extends State<BackupRestorePage> {
  SbrProfileDocument? _document;
  String? _error;
  bool _loading = true;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    try {
      if (widget.profileId <= 0) throw StateError('请先创建并选择一个配置。');
      final document = await widget.bridge.getProfileDocument(widget.profileId);
      if (mounted) setState(() { _document = document; _error = null; _loading = false; });
    } catch (error) {
      if (mounted) setState(() { _error = error.toString(); _loading = false; });
    }
  }

  void _show(String message) {
    if (mounted) showToolMessage(context, message);
  }

  Future<void> _exportBackup() async {
    if (_busy) return;
    setState(() { _busy = true; _error = null; });
    try {
      final safeName = widget.profileName.replaceAll(RegExp(r'[/\\:*?"<>|]'), '_');
      final result = await widget.bridge.exportProfileFile(
        profileId: widget.profileId,
        fileName: '$safeName.json',
      );
      _show(result['exported'] == true ? '配置已导出' : '已取消导出');
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _importBackup() async {
    if (_busy) return;
    setState(() { _busy = true; _error = null; });
    try {
      final result = await widget.bridge.importProfileFile();
      if (result['imported'] == true) {
        widget.onChanged?.call();
        _show('已恢复为新配置');
      } else {
        _show('已取消恢复');
      }
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final document = _document;
    final revision = document == null
        ? ''
        : document.revision.substring(0, document.revision.length.clamp(0, 10).toInt());
    final summary = document == null
        ? '读取中'
        : document.content.length.toString() + ' 个字符 · revision ' + revision;
    return ToolPageScaffold(
      title: '备份与恢复',
      onBack: widget.onBack,
      onRefresh: _load,
      loading: _loading,
      busy: _busy,
      error: _error,
      children: [
        ToolSection(title: '当前配置', children: [
          material.ListTile(title: Text(widget.profileName), subtitle: Text(summary)),
          const material.Divider(height: 1),
          material.ListTile(
            leading: const material.Icon(material.Icons.file_upload_outlined),
            title: const Text('导出当前配置 JSON'),
            subtitle: const Text('通过 Android 文件选择器选择保存位置'),
            onTap: _busy ? null : _exportBackup,
          ),
          const material.Divider(height: 1),
          material.ListTile(
            leading: const material.Icon(material.Icons.file_download_outlined),
            title: const Text('从文件恢复为新配置'),
            subtitle: const Text('不会覆盖现有配置'),
            onTap: _busy ? null : _importBackup,
          ),
        ]),
        const Text(
          '导出的配置可能包含节点凭据，请妥善保管。恢复操作会新建配置。',
          style: TextStyle(fontSize: 12),
        ),
      ],
    );
  }
}
