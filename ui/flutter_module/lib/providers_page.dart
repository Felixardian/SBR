
import 'dart:async';
import 'dart:convert';
// ignore: deprecated_member_use
import 'package:flutter/material.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';

class ProviderManagementPage extends StatefulWidget {
  const ProviderManagementPage({super.key, required this.bridge, required this.profileId, required this.onBack});
  final SbrBridgeClient bridge;
  final int profileId;
  final VoidCallback onBack;
  @override
  State<ProviderManagementPage> createState() => _ProviderManagementPageState();
}

class _ProviderManagementPageState extends State<ProviderManagementPage> {
  SbrProvidersSnapshot? snapshot;
  SbrProfileDocument? document;
  Object? error;
  bool loading = true;
  final Set<String> busy = {};
  String query = '';
  @override
  void initState() { super.initState(); unawaited(load()); }

  Future<void> load() async {
    if (!mounted) return;
    setState(() { loading = true; error = null; });
    try {
      final values = await Future.wait([
        widget.bridge.getProfileDocument(widget.profileId),
        widget.bridge.getProvidersSnapshot(widget.profileId),
      ]);
      if (!mounted) return;
      setState(() { document = values[0] as SbrProfileDocument; snapshot = values[1] as SbrProvidersSnapshot; loading = false; });
    } catch (e) { if (mounted) setState(() { error = e; loading = false; }); }
  }

  Future<void> edit({SbrProviderSummary? provider}) async {
    final doc = document;
    if (doc == null) return;
    final originalType = provider?.type ?? 'remote';
    final unknownType = provider != null && !{'remote', 'local'}.contains(originalType);
    var selectedType = originalType;
    final name = TextEditingController(text: provider?.name ?? '');
    final url = TextEditingController(text: provider?.url ?? '');
    final path = TextEditingController(text: provider?.options['path']?.toString() ?? '');
    final tag = TextEditingController(text: provider?.tag ?? '');
    final interval = TextEditingController(text: (provider?.interval ?? 360).toString());
    final selectedGroups = (provider?.groups ?? const <String>[]).toSet();
    final availableGroups = (snapshot?.groups ?? const <WireMap>[])
        .map((group) => group['tag']?.toString() ?? '')
        .where((tag) => tag.isNotEmpty).toSet()
      ..addAll(selectedGroups);
    final options = TextEditingController(text: const JsonEncoder.withIndent('  ').convert(provider?.options ?? const {}));
    var auto = provider?.autoUpdate ?? true;
    final values = await showDialog<Map<String, Object?>>(
      context: context,
      builder: (ctx) => StatefulBuilder(builder: (ctx, update) {
        final editable = !unknownType;
        return AlertDialog(
          title: Text(provider == null ? '添加 Provider' : '编辑 ' + provider.tag),
          content: SizedBox(width: 560, child: SingleChildScrollView(child: Column(
            mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              if (provider == null || !unknownType)
                DropdownButtonFormField<String>(
                  initialValue: selectedType,
                  decoration: const InputDecoration(labelText: '类型'),
                  items: const [
                    DropdownMenuItem(value: 'remote', child: Text('远程订阅')),
                    DropdownMenuItem(value: 'local', child: Text('本地文件')),
                  ],
                  onChanged: provider == null ? (v) { if (v != null) update(() => selectedType = v); } : null,
                )
              else
                Text('类型：$originalType（未知/内联类型保持原样，仅调整策略组引用）'),
              TextField(controller: name, readOnly: unknownType, decoration: const InputDecoration(labelText: '名称')),
              TextField(controller: tag, decoration: const InputDecoration(labelText: 'Tag / 节点前缀'), readOnly: unknownType),
              if (selectedType == 'remote' && !unknownType) ...[
                TextField(controller: url, decoration: const InputDecoration(labelText: '订阅 URL')),
                TextField(controller: interval, keyboardType: TextInputType.number, decoration: const InputDecoration(labelText: '更新间隔（分钟，至少 15）')),
                SwitchListTile(contentPadding: EdgeInsets.zero, title: const Text('自动更新'), value: auto, onChanged: (v) => update(() => auto = v)),
              ],
              if (selectedType == 'local' && !unknownType)
                TextField(controller: path, decoration: const InputDecoration(labelText: '本地文件路径')),
              if (availableGroups.isNotEmpty) ...[
                const SizedBox(height: 8),
                const Text('加入策略组'),
                for (final groupTag in availableGroups)
                  CheckboxListTile(
                    dense: true, contentPadding: EdgeInsets.zero,
                    title: Text(groupTag), value: selectedGroups.contains(groupTag),
                    onChanged: (checked) => update(() {
                      if (checked == true) {
                        selectedGroups.add(groupTag);
                      } else {
                        selectedGroups.remove(groupTag);
                      }
                    }),
                  ),
              ],
              if (editable) ...[
                const SizedBox(height: 8),
                const Text('高级选项 JSON（支持 healthCheck、include/exclude、User-Agent、HTTP client、下载前置代理及各类 override）'),
                TextField(controller: options, minLines: 7, maxLines: 14, style: const TextStyle(fontFamily: 'monospace', fontSize: 12), decoration: const InputDecoration(border: OutlineInputBorder())),
              ],
            ],
          ))),
          actions: [
            TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('取消')),
            FilledButton(onPressed: () {
              try {
                final parsed = editable ? jsonDecode(options.text) : <String, Object?>{};
                if (parsed is! Map<String, dynamic>) throw const FormatException('高级选项必须是 JSON 对象');
                final mins = int.tryParse(interval.text) ?? 360;
                if (selectedType == 'remote' && editable && mins < 15) throw const FormatException('更新间隔至少 15 分钟');
                if (tag.text.trim().isEmpty) throw const FormatException('Tag 不能为空');
                if (selectedType == 'remote' && editable) {
                  final uri = Uri.tryParse(url.text);
                  if (uri == null || !{'http', 'https'}.contains(uri.scheme) || uri.host.isEmpty) {
                    throw const FormatException('请输入有效的 HTTP(S) URL');
                  }
                }
                if (selectedType == 'local' && editable && path.text.trim().isEmpty) {
                  throw const FormatException('本地 Provider 必须填写文件路径');
                }
                final optionMap = Map<String, Object?>.from(parsed);
                if (editable) optionMap['prefix'] = tag.text.trim();
                Navigator.pop(ctx, {
                  'name': name.text.trim(), 'url': url.text.trim(), 'path': path.text.trim(),
                  'tag': tag.text.trim(), 'interval': mins, 'autoUpdate': auto,
                  'type': selectedType,
                  'groups': selectedGroups.toList(),
                  'options': optionMap,
                });
              } catch (e) {
                ScaffoldMessenger.of(ctx).showSnackBar(SnackBar(content: Text('输入无效：$e')));
              }
            }, child: const Text('保存')),
          ],
        );
      }),
    );
    name.dispose(); url.dispose(); path.dispose(); tag.dispose(); interval.dispose(); options.dispose();
    if (values == null || !mounted) return;
    await runAction(provider?.tag ?? 'new', () async {
      final selectedGroups = (values['groups']! as List).cast<String>();
      if (unknownType) {
        // Inline and future/unknown provider types are deliberately not
        // reconstructed by a form that does not understand their schema.
        // Only group membership is changed, under the profile revision.
        final root = jsonDecode(doc.content);
        if (root is! Map<String, dynamic>) throw const FormatException('配置根节点必须是对象');
        final outbounds = root['outbounds'];
        if (outbounds is List) {
          for (final item in outbounds) {
            if (item is! Map || item['use_all_providers'] == true) continue;
            final refs = item['providers'] is List
                ? (item['providers'] as List).whereType<String>().where((v) => v != provider.tag).toList()
                : <String>[];
            if (selectedGroups.contains(item['tag'])) refs.add(provider.tag);
            if (refs.isEmpty) {
              item.remove('providers');
            } else {
              item['providers'] = refs;
            }
          }
        }
        await widget.bridge.saveProfileContent(
          id: widget.profileId, content: const JsonEncoder.withIndent('  ').convert(root), revision: doc.revision,
        );
      } else if (provider == null && values['type'] == 'local') {
        // Local providers are config-owned, not downloaded subscriptions.
        // Use the guarded profile-document write, preserving every other field.
        final root = jsonDecode(doc.content);
        if (root is! Map<String, dynamic>) throw const FormatException('配置根节点必须是对象');
        final providers = root['providers'] is List ? root['providers'] as List : <dynamic>[];
        if (providers.any((entry) => entry is Map && entry['tag'] == values['tag'])) {
          throw StateError('Provider tag 已存在');
        }
        final optionMap = values['options']! as Map<String, Object?>;
        final localEntry = <String, dynamic>{
          'type': 'local', 'tag': values['tag'], 'path': values['path'],
        };
        final health = optionMap['healthCheck'];
        if (health is Map) {
          final healthEntry = <String, dynamic>{};
          if (health['enabled'] is bool) healthEntry['enabled'] = health['enabled'];
          for (final pair in const {'interval': 'interval', 'url': 'url', 'timeout': 'timeout'}.entries) {
            final value = health[pair.key];
            if (value is String && value.trim().isNotEmpty) healthEntry[pair.value] = value.trim();
          }
          if (healthEntry.isNotEmpty) localEntry['health_check'] = healthEntry;
        }
        for (final pair in const {
          'overrideDialer': 'override_dialer',
          'overrideTls': 'override_tls',
          'overrideAnytls': 'override_anytls',
          'overrideEndpoint': 'override_endpoint',
        }.entries) {
          final value = optionMap[pair.key];
          if (value is Map && value.isNotEmpty) localEntry[pair.value] = Map<String, dynamic>.from(value);
        }
        providers.add(localEntry);
        root['providers'] = providers;
        final outbounds = root['outbounds'];
        if (outbounds is List) {
          for (final item in outbounds) {
            if (item is! Map || !selectedGroups.contains(item['tag'])) continue;
            final refs = item['providers'] is List ? List<String>.from(item['providers'] as List) : <String>[];
            if (!refs.contains(values['tag'])) refs.add(values['tag']! as String);
            item['providers'] = refs;
          }
        }
        await widget.bridge.saveProfileContent(
          id: widget.profileId, content: const JsonEncoder.withIndent('  ').convert(root), revision: doc.revision,
        );
      } else if (provider == null) {
        await widget.bridge.importProvider({
          'profileId': widget.profileId, 'revision': doc.revision,
          'name': values['name'], 'url': values['url'], 'interval': values['interval'],
          'autoUpdate': values['autoUpdate'], 'nodesOnly': true,
          'groups': selectedGroups, 'options': values['options'],
        });
      } else {
        await widget.bridge.saveProvider({
          'profileId': widget.profileId, 'revision': doc.revision,
          if (provider.sourceId.isNotEmpty) 'id': provider.sourceId,
          'providerTag': provider.tag, 'type': values['type'],
          'name': values['name'], 'url': values['url'], 'path': values['path'],
          'interval': values['interval'], 'autoUpdate': values['autoUpdate'],
          'groups': selectedGroups, 'options': values['options'],
        });
      }
    });
  }

  Future<void> runAction(String key, Future<void> Function() action) async {
    setState(() { busy.add(key); error = null; });
    try { await action(); await load(); }
    catch (e) { if (mounted) setState(() => error = e); }
    finally { if (mounted) setState(() => busy.remove(key)); }
  }

  Future<void> remove(SbrProviderSummary p) async {
    final ok = await showDialog<bool>(context: context, builder: (ctx) => AlertDialog(
      title: const Text('删除 Provider'), content: Text('确定删除 ${p.tag} 及其组引用？'),
      actions: [TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('取消')),
        TextButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('删除'))],
    ));
    if (ok != true || !mounted || document == null) return;
    await runAction(p.tag, () async {
      await widget.bridge.deleteProvider(
        profileId: widget.profileId, revision: document!.revision,
        sourceId: p.sourceId.isEmpty ? null : p.sourceId, tag: p.sourceId.isEmpty ? p.tag : null,
      );
    });
  }

  @override
  Widget build(BuildContext context) {
    final currentSnapshot = snapshot;
    final items = currentSnapshot?.providers ?? const <SbrProviderSummary>[];
    final providerGroups = currentSnapshot?.groups ?? const <WireMap>[];
    final normalizedQuery = query.trim().toLowerCase();
    final visibleItems = items.where((provider) => normalizedQuery.isEmpty ||
      provider.name.toLowerCase().contains(normalizedQuery) ||
      provider.tag.toLowerCase().contains(normalizedQuery) ||
      provider.type.toLowerCase().contains(normalizedQuery) ||
      provider.url.toLowerCase().contains(normalizedQuery) ||
      provider.groups.any((group) => group.toLowerCase().contains(normalizedQuery))).toList();
    return ListView(padding: const EdgeInsets.all(18), children: [
      Row(children: [TextButton.icon(onPressed: widget.onBack, icon: const Icon(Icons.arrow_back), label: const Text('更多')),
        const Spacer(), IconButton(onPressed: loading ? null : load, icon: const Icon(Icons.refresh)),
        FilledButton.icon(onPressed: loading || document == null ? null : () => edit(), icon: const Icon(Icons.add), label: const Text('添加'))]),
      if (loading) const LinearProgressIndicator(),
      if (items.isNotEmpty) Material(
        color: Theme.of(context).colorScheme.surface,
        child: TextField(
        onChanged: (value) => setState(() => query = value),
        decoration: InputDecoration(
          prefixIcon: const Icon(Icons.search),
          hintText: '搜索名称、Tag、类型、URL 或策略组',
          suffixIcon: query.isEmpty ? null : IconButton(
            tooltip: '清除搜索', icon: const Icon(Icons.clear),
            onPressed: () => setState(() => query = ''),
          ),
        ),
      )),
      if (error != null) Text('操作失败：$error', style: TextStyle(color: Theme.of(context).colorScheme.error)),
      if (!loading && items.isEmpty) const Padding(padding: EdgeInsets.all(20), child: Text('当前配置没有 Provider。')),
      if (!loading && items.isNotEmpty && visibleItems.isEmpty)
        const Padding(padding: EdgeInsets.all(20), child: Text('没有匹配的 Provider。')),
      for (final p in visibleItems) Card(child: Padding(padding: const EdgeInsets.all(14), child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Row(children: [Expanded(child: Text(p.name, style: Theme.of(context).textTheme.titleMedium)), Text(p.type)]),
        Text(p.tag, style: Theme.of(context).textTheme.bodySmall),
        if (p.url.isNotEmpty) Text(p.url, maxLines: 2, overflow: TextOverflow.ellipsis),
        const SizedBox(height: 6),
        Wrap(spacing: 12, children: [
          Text(p.nodeCount < 0 ? '节点数未知' : '节点 ${p.nodeCount}'),
          Text(p.autoUpdate ? '自动更新 · ${p.interval} 分钟' : '手动更新'),
          if (p.running) const Text('运行中'),
        ]),
        if (p.groups.isNotEmpty) Text('策略组：${p.groups.join('、')}'),
        if (p.nodes.isNotEmpty) ExpansionTile(title: Text('节点列表（${p.nodes.length}）'), children: [
          for (final node in p.nodes) ListTile(dense: true, title: Text(node['tag']?.toString() ?? ''), trailing: Text(node['type']?.toString() ?? '')),
        ]),
        if (p.fields['hasSubscriptionInfo'] == true) Text('上传 ${p.fields['upload']} · 下载 ${p.fields['download']} · 总量 ${p.fields['total']} · 到期 ${p.fields['expire']}'),
        Wrap(children: [
          TextButton(onPressed: busy.contains(p.tag) ? null : () => edit(provider: p), child: const Text('编辑')),
          if (p.canUpdate) TextButton(onPressed: busy.contains(p.tag) ? null : () => runAction(p.tag, () async { await widget.bridge.updateProvider(profileId: widget.profileId, tag: p.tag); }), child: const Text('立即更新')),
          TextButton(onPressed: busy.contains(p.tag) ? null : () => remove(p), child: Text('删除', style: TextStyle(color: Theme.of(context).colorScheme.error))),
          if (busy.contains(p.tag)) const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2)),
        ]),
      ]))),
      if (providerGroups.isNotEmpty) Text('可用策略组：${providerGroups.map((g) => g['tag']).join(' · ')}'),
      if (document != null) Text('所有写入使用配置 revision ${document!.revision.substring(0, document!.revision.length > 12 ? 12 : document!.revision.length)}。'),
    ]);
  }
}
