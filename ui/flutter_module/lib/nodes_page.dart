import 'dart:async';
import 'dart:convert';
// ignore: deprecated_member_use
import 'package:flutter/material.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';

class NodeManagementPage extends StatefulWidget {
  const NodeManagementPage({
    super.key,
    required this.bridge,
    required this.profileId,
    required this.onBack,
  });

  final SbrBridgeClient bridge;
  final int profileId;
  final VoidCallback onBack;

  @override
  State<NodeManagementPage> createState() => _NodeManagementPageState();
}

class _NodeManagementPageState extends State<NodeManagementPage> {
  static const _groupTypes = {'selector', 'urltest', 'loadbalance'};
  static const _nonNodeTypes = {'direct', 'block', 'dns'};

  SbrProfileDocument? document;
  List<int> nodeRawIndices = [];
  Object? error;
  bool loading = true;
  bool saving = false;
  String query = '';

  @override
  void initState() {
    super.initState();
    unawaited(load());
  }

  Future<void> load() async {
    if (!mounted) return;
    setState(() {
      loading = true;
      error = null;
    });
    try {
      final doc = await widget.bridge.getProfileDocument(widget.profileId);
      final root = jsonDecode(doc.content);
      if (root is! Map<String, dynamic>) {
        throw const FormatException('配置根节点必须是对象');
      }
      final raw = root['outbounds'];
      if (raw is! List) throw const FormatException('outbounds 必须是数组');
      final nodeIndices = <int>[];
      for (var i = 0; i < raw.length; i++) {
        final value = raw[i];
        if (value is! Map) continue;
        final type = value['type'];
        if (type is String && !_groupTypes.contains(type) && !_nonNodeTypes.contains(type)) {
          nodeIndices.add(i);
        }
      }
      if (!mounted) return;
      setState(() {
        document = doc;
        nodeRawIndices = nodeIndices;
        loading = false;
      });
    } catch (e) {
      if (mounted) setState(() {
        error = e;
        loading = false;
      });
    }
  }

  Map<String, dynamic>? _nodeAt(int rawIndex) {
    final doc = document;
    if (doc == null) return null;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = root['outbounds'] as List;
    if (rawIndex < 0 || rawIndex >= raw.length || raw[rawIndex] is! Map) return null;
    return Map<String, dynamic>.from(raw[rawIndex] as Map);
  }

  List<Map<String, dynamic>> get _visibleNodes {
    final normalized = query.trim().toLowerCase();
    return nodeRawIndices.map(_nodeAt).whereType<Map<String, dynamic>>()
        .where((node) {
          if (normalized.isEmpty) return true;
          return [
            node['tag'], node['type'], node['server'], node['server_name'],
            node['server_port'], node['username'],
          ].whereType<Object>().any((value) => value.toString().toLowerCase().contains(normalized));
        }).toList(growable: false);
  }

  Future<void> _saveOutbounds(List<dynamic> next) async {
    final doc = document;
    if (doc == null || saving || loading) return;
    setState(() {
      saving = true;
      error = null;
    });
    try {
      final root = jsonDecode(doc.content) as Map<String, dynamic>;
      root['outbounds'] = next;
      await widget.bridge.saveProfileContent(
        id: widget.profileId,
        content: const JsonEncoder.withIndent('  ').convert(root),
        revision: doc.revision,
      );
      await load();
    } catch (e) {
      if (mounted) setState(() => error = e);
    } finally {
      if (mounted) setState(() => saving = false);
    }
  }

  Future<void> edit({int? rawIndex}) async {
    final current = rawIndex == null
        ? <String, dynamic>{'type': 'socks', 'tag': '', 'server': '', 'server_port': 1080}
        : _nodeAt(rawIndex);
    if (current == null) return;
    final controller = TextEditingController(
      text: const JsonEncoder.withIndent('  ').convert(current),
    );
    final result = await showDialog<Map<String, dynamic>>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(rawIndex == null ? '添加本地节点' : '编辑 ${current['tag']}'),
        content: SizedBox(
          width: 560,
          child: TextField(
            controller: controller,
            minLines: 12,
            maxLines: 20,
            style: const TextStyle(fontFamily: 'monospace', fontSize: 12),
            decoration: const InputDecoration(
              border: OutlineInputBorder(),
              helperText: '完整 JSON 对象；未知字段会原样保留。',
            ),
          ),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('取消')),
          FilledButton(
            onPressed: () {
              try {
                final value = jsonDecode(controller.text);
                if (value is! Map<String, dynamic>) {
                  throw const FormatException('必须是 JSON 对象');
                }
                final tag = value['tag'];
                final type = value['type'];
                if (tag is! String || tag.trim().isEmpty) {
                  throw const FormatException('tag 不能为空');
                }
                if (type is! String || type.trim().isEmpty ||
                    _groupTypes.contains(type) || _nonNodeTypes.contains(type)) {
                  throw const FormatException('必须填写有效的节点出站 type');
                }
                Navigator.pop(ctx, value);
              } catch (e) {
                ScaffoldMessenger.of(ctx).showSnackBar(
                  SnackBar(content: Text('输入无效：$e')),
                );
              }
            },
            child: const Text('保存'),
          ),
        ],
      ),
    );
    controller.dispose();
    if (result == null || !mounted) return;

    final doc = document;
    if (doc == null) return;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = List<dynamic>.from(root['outbounds'] as List);
    final duplicate = raw.asMap().entries.any((entry) {
      if (entry.key == rawIndex || entry.value is! Map) return false;
      return (entry.value as Map)['tag'] == result['tag'];
    });
    if (duplicate) {
      setState(() => error = StateError('Tag 已存在：${result['tag']}'));
      return;
    }
    if (rawIndex == null) {
      raw.add(result);
    } else {
      if (rawIndex < 0 || rawIndex >= raw.length) return;
      raw[rawIndex] = result;
    }
    await _saveOutbounds(raw);
  }

  Future<void> _delete(int rawIndex) async {
    final node = _nodeAt(rawIndex);
    if (node == null || saving || loading) return;
    final tag = node['tag']?.toString() ?? '未命名节点';
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('删除节点'),
        content: Text('确定删除「$tag」？引用该节点的策略组可能需要同步调整。'),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('取消')),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('删除')),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    final doc = document;
    if (doc == null) return;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = List<dynamic>.from(root['outbounds'] as List);
    if (rawIndex < 0 || rawIndex >= raw.length) return;
    raw.removeAt(rawIndex);
    await _saveOutbounds(raw);
  }

  Future<void> _move(int rawIndex, int direction) async {
    if (saving || loading) return;
    final position = nodeRawIndices.indexOf(rawIndex);
    final targetPosition = position + direction;
    if (position < 0 || targetPosition < 0 || targetPosition >= nodeRawIndices.length) return;
    final doc = document;
    if (doc == null) return;
    final root = jsonDecode(doc.content) as Map<String, dynamic>;
    final raw = List<dynamic>.from(root['outbounds'] as List);
    final targetRaw = nodeRawIndices[targetPosition];
    final value = raw[rawIndex];
    raw[rawIndex] = raw[targetRaw];
    raw[targetRaw] = value;
    await _saveOutbounds(raw);
  }

  @override
  Widget build(BuildContext context) {
    final visible = _visibleNodes;
    return ListView(
      padding: const EdgeInsets.all(18),
      children: [
        Row(children: [
          TextButton.icon(onPressed: widget.onBack, icon: const Icon(Icons.arrow_back), label: const Text('更多')),
          const Spacer(),
          IconButton(onPressed: loading || saving ? null : load, icon: const Icon(Icons.refresh)),
          FilledButton.icon(
            onPressed: loading || saving ? null : () => edit(),
            icon: const Icon(Icons.add),
            label: const Text('添加'),
          ),
        ]),
        if (loading || saving) const LinearProgressIndicator(),
        if (nodeRawIndices.isNotEmpty)
          Material(
            color: Theme.of(context).colorScheme.surface,
            child: TextField(
              onChanged: (value) => setState(() => query = value),
              decoration: InputDecoration(
                prefixIcon: const Icon(Icons.search),
                hintText: '搜索 Tag、类型、服务器或用户名',
                suffixIcon: query.isEmpty ? null : IconButton(
                  tooltip: '清除搜索',
                  icon: const Icon(Icons.clear),
                  onPressed: () => setState(() => query = ''),
                ),
              ),
            ),
          ),
        if (error != null)
          Text('操作失败：$error', style: TextStyle(color: Theme.of(context).colorScheme.error)),
        if (!loading && nodeRawIndices.isEmpty)
          const Padding(padding: EdgeInsets.all(20), child: Text('当前配置没有本地节点。')),
        if (!loading && nodeRawIndices.isNotEmpty && visible.isEmpty)
          const Padding(padding: EdgeInsets.all(20), child: Text('没有匹配的节点。')),
        for (var i = 0; i < visible.length; i++)
          Card(
            child: ListTile(
              title: Text(visible[i]['tag']?.toString() ?? '未命名节点'),
              subtitle: Text([
                visible[i]['type']?.toString() ?? '未知类型',
                if (visible[i]['server'] != null) visible[i]['server'].toString(),
                if (visible[i]['server_port'] != null) visible[i]['server_port'].toString(),
              ].join(' · ')),
              trailing: PopupMenuButton<String>(
                enabled: !saving && !loading,
                onSelected: (action) {
                  final rawIndex = nodeRawIndices.firstWhere((index) =>
                    _nodeAt(index)?['tag'] == visible[i]['tag']);
                  if (action == 'edit') unawaited(edit(rawIndex: rawIndex));
                  if (action == 'delete') unawaited(_delete(rawIndex));
                  if (action == 'up') unawaited(_move(rawIndex, -1));
                  if (action == 'down') unawaited(_move(rawIndex, 1));
                },
                itemBuilder: (ctx) {
                  final rawIndex = nodeRawIndices.firstWhere((index) =>
                    _nodeAt(index)?['tag'] == visible[i]['tag']);
                  final position = nodeRawIndices.indexOf(rawIndex);
                  return [
                    const PopupMenuItem(value: 'edit', child: Text('编辑 JSON')),
                    if (position > 0) const PopupMenuItem(value: 'up', child: Text('上移')),
                    if (position < nodeRawIndices.length - 1)
                      const PopupMenuItem(value: 'down', child: Text('下移')),
                    const PopupMenuItem(value: 'delete', child: Text('删除')),
                  ];
                },
              ),
            ),
          ),
        if (document != null)
          Text(
            '写入使用配置 revision ${document!.revision.substring(0, document!.revision.length > 12 ? 12 : document!.revision.length)}；非节点出站与其他配置字段不会被重建。',
            style: Theme.of(context).textTheme.bodySmall,
          ),
      ],
    );
  }
}
