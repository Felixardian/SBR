import 'dart:async';
import 'dart:convert';

import 'package:flutter/widgets.dart';
// Prism UI 0.1.3 still targets the in-SDK Material widget types; the
// material import stays only for Icons.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

class ProviderManagementPage extends StatefulWidget {
  const ProviderManagementPage({
    super.key,
    required this.bridge,
    required this.profileId,
    required this.onBack,
  });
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
  final Set<String> expandedNodeLists = {};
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
      final values = await Future.wait([
        widget.bridge.getProfileDocument(widget.profileId),
        widget.bridge.getProvidersSnapshot(widget.profileId),
      ]);
      if (!mounted) return;
      setState(() {
        document = values[0] as SbrProfileDocument;
        snapshot = values[1] as SbrProvidersSnapshot;
        loading = false;
      });
    } catch (e) {
      if (mounted)
        setState(() {
          error = e;
          loading = false;
        });
    }
  }

  Future<void> edit({SbrProviderSummary? provider}) async {
    final doc = document;
    if (doc == null) return;
    final originalType = provider?.type ?? 'remote';
    final unknownType =
        provider != null && !{'remote', 'local'}.contains(originalType);
    var selectedType = originalType;
    final name = TextEditingController(text: provider?.name ?? '');
    final url = TextEditingController(text: provider?.url ?? '');
    final path = TextEditingController(
      text: provider?.options['path']?.toString() ?? '',
    );
    final tag = TextEditingController(text: provider?.tag ?? '');
    final interval = TextEditingController(
      text: (provider?.interval ?? 360).toString(),
    );
    final selectedGroups = (provider?.groups ?? const <String>[]).toSet();
    final availableGroups =
        (snapshot?.groups ?? const <WireMap>[])
            .map((group) => group['tag']?.toString() ?? '')
            .where((tag) => tag.isNotEmpty)
            .toSet()
          ..addAll(selectedGroups);
    final options = TextEditingController(
      text: const JsonEncoder.withIndent(
        '  ',
      ).convert(provider?.options ?? const {}),
    );
    var auto = provider?.autoUpdate ?? true;
    String? dialogError;
    final values = await prism.showFloatingDialog<Map<String, Object?>>(
      context: context,
      child: StatefulBuilder(
        builder: (ctx, update) {
          final editable = !unknownType;
          return prism.AlertDialog(
            title: provider == null ? '添加 Provider' : '编辑 ' + provider.tag,
            hasFields: true,
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxHeight: 520, minWidth: 300),
              child: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    EditorGroup(
                      rows: [
                        if (provider == null || !unknownType)
                          EditorSelectRow(
                            title: '类型',
                            value: selectedType == 'remote' ? '远程订阅' : '本地文件',
                            options: const ['远程订阅', '本地文件'],
                            enabled: provider == null,
                            onChanged: (v) => update(
                              () => selectedType = v == '远程订阅'
                                  ? 'remote'
                                  : 'local',
                            ),
                          )
                        else
                          Padding(
                            padding: const EdgeInsets.all(16),
                            child: Text(
                              '类型：$originalType（未知/内联类型保持原样，仅调整策略组引用）',
                            ),
                          ),
                        EditorTextRow(
                          label: '名称',
                          controller: name,
                          enabled: !unknownType,
                        ),
                        EditorTextRow(
                          label: 'Tag / 节点前缀',
                          controller: tag,
                          enabled: !unknownType,
                        ),
                        if (selectedType == 'remote' && !unknownType) ...[
                          EditorTextRow(label: '订阅 URL', controller: url),
                          EditorTextRow(
                            label: '更新间隔（分钟，至少 15）',
                            controller: interval,
                            keyboardType: TextInputType.number,
                          ),
                          EditorSwitchRow(
                            title: '自动更新',
                            value: auto,
                            onChanged: (v) => update(() => auto = v),
                          ),
                        ],
                        if (selectedType == 'local' && !unknownType)
                          EditorTextRow(label: '本地文件路径', controller: path),
                      ],
                    ),
                    if (availableGroups.isNotEmpty)
                      EditorGroup(
                        title: '加入策略组',
                        rows: [
                          for (final groupTag in availableGroups)
                            EditorCheckboxRow(
                              title: groupTag,
                              value: selectedGroups.contains(groupTag),
                              onChanged: (checked) => update(() {
                                if (checked == true) {
                                  selectedGroups.add(groupTag);
                                } else {
                                  selectedGroups.remove(groupTag);
                                }
                              }),
                            ),
                        ],
                      ),
                    if (editable)
                      EditorGroup(
                        rows: [
                          EditorTextRow(
                            label:
                                '高级选项 JSON（支持 healthCheck、include/exclude、User-Agent、HTTP client、下载前置代理及各类 override）',
                            controller: options,
                            maxLines: 14,
                          ),
                        ],
                      ),
                    if (dialogError != null)
                      Padding(
                        padding: const EdgeInsets.only(top: 10),
                        child: Text(
                          dialogError!,
                          style: TextStyle(
                            color: prism.Theme.of(ctx).colorScheme.error,
                            fontSize: 13,
                          ),
                        ),
                      ),
                  ],
                ),
              ),
            ),
            actions: [
              prism.TextButton(
                onPressed: () => Navigator.pop(ctx),
                child: const Text('取消'),
              ),
              prism.FilledButton(
                onPressed: () {
                  try {
                    final parsed = editable
                        ? jsonDecode(options.text)
                        : <String, Object?>{};
                    if (parsed is! Map<String, dynamic>) {
                      throw const FormatException('高级选项必须是 JSON 对象');
                    }
                    final mins = int.tryParse(interval.text) ?? 360;
                    if (selectedType == 'remote' && editable && mins < 15) {
                      throw const FormatException('更新间隔至少 15 分钟');
                    }
                    if (tag.text.trim().isEmpty) {
                      throw const FormatException('Tag 不能为空');
                    }
                    if (selectedType == 'remote' && editable) {
                      final uri = Uri.tryParse(url.text);
                      if (uri == null ||
                          !{'http', 'https'}.contains(uri.scheme) ||
                          uri.host.isEmpty) {
                        throw const FormatException('请输入有效的 HTTP(S) URL');
                      }
                    }
                    if (selectedType == 'local' &&
                        editable &&
                        path.text.trim().isEmpty) {
                      throw const FormatException('本地 Provider 必须填写文件路径');
                    }
                    final optionMap = Map<String, Object?>.from(parsed);
                    if (editable) optionMap['prefix'] = tag.text.trim();
                    Navigator.pop(ctx, {
                      'name': name.text.trim(),
                      'url': url.text.trim(),
                      'path': path.text.trim(),
                      'tag': tag.text.trim(),
                      'interval': mins,
                      'autoUpdate': auto,
                      'type': selectedType,
                      'groups': selectedGroups.toList(),
                      'options': optionMap,
                    });
                  } catch (e) {
                    update(() => dialogError = '输入无效：$e');
                  }
                },
                child: const Text('保存'),
              ),
            ],
          );
        },
      ),
    );
    name.dispose();
    url.dispose();
    path.dispose();
    tag.dispose();
    interval.dispose();
    options.dispose();
    if (values == null || !mounted) return;
    await runAction(provider?.tag ?? 'new', () async {
      final selectedGroups = (values['groups']! as List).cast<String>();
      if (unknownType) {
        // Inline and future/unknown provider types are deliberately not
        // reconstructed by a form that does not understand their schema.
        // Only group membership is changed, under the profile revision.
        final root = jsonDecode(doc.content);
        if (root is! Map<String, dynamic>)
          throw const FormatException('配置根节点必须是对象');
        final outbounds = root['outbounds'];
        if (outbounds is List) {
          for (final item in outbounds) {
            if (item is! Map || item['use_all_providers'] == true) continue;
            final refs = item['providers'] is List
                ? (item['providers'] as List)
                      .whereType<String>()
                      .where((v) => v != provider.tag)
                      .toList()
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
          id: widget.profileId,
          content: const JsonEncoder.withIndent('  ').convert(root),
          revision: doc.revision,
        );
      } else if (provider == null && values['type'] == 'local') {
        // Local providers are config-owned, not downloaded subscriptions.
        // Use the guarded profile-document write, preserving every other field.
        final root = jsonDecode(doc.content);
        if (root is! Map<String, dynamic>)
          throw const FormatException('配置根节点必须是对象');
        final providers = root['providers'] is List
            ? root['providers'] as List
            : <dynamic>[];
        if (providers.any(
          (entry) => entry is Map && entry['tag'] == values['tag'],
        )) {
          throw StateError('Provider tag 已存在');
        }
        final optionMap = values['options']! as Map<String, Object?>;
        final localEntry = <String, dynamic>{
          'type': 'local',
          'tag': values['tag'],
          'path': values['path'],
        };
        final health = optionMap['healthCheck'];
        if (health is Map) {
          final healthEntry = <String, dynamic>{};
          if (health['enabled'] is bool)
            healthEntry['enabled'] = health['enabled'];
          for (final pair in const {
            'interval': 'interval',
            'url': 'url',
            'timeout': 'timeout',
          }.entries) {
            final value = health[pair.key];
            if (value is String && value.trim().isNotEmpty)
              healthEntry[pair.value] = value.trim();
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
          if (value is Map && value.isNotEmpty)
            localEntry[pair.value] = Map<String, dynamic>.from(value);
        }
        providers.add(localEntry);
        root['providers'] = providers;
        final outbounds = root['outbounds'];
        if (outbounds is List) {
          for (final item in outbounds) {
            if (item is! Map || !selectedGroups.contains(item['tag'])) continue;
            final refs = item['providers'] is List
                ? List<String>.from(item['providers'] as List)
                : <String>[];
            if (!refs.contains(values['tag']))
              refs.add(values['tag']! as String);
            item['providers'] = refs;
          }
        }
        await widget.bridge.saveProfileContent(
          id: widget.profileId,
          content: const JsonEncoder.withIndent('  ').convert(root),
          revision: doc.revision,
        );
      } else if (provider == null) {
        await widget.bridge.importProvider({
          'profileId': widget.profileId,
          'revision': doc.revision,
          'name': values['name'],
          'url': values['url'],
          'interval': values['interval'],
          'autoUpdate': values['autoUpdate'],
          'nodesOnly': true,
          'groups': selectedGroups,
          'options': values['options'],
        });
      } else {
        await widget.bridge.saveProvider({
          'profileId': widget.profileId,
          'revision': doc.revision,
          if (provider.sourceId.isNotEmpty) 'id': provider.sourceId,
          'providerTag': provider.tag,
          'type': values['type'],
          'name': values['name'],
          'url': values['url'],
          'path': values['path'],
          'interval': values['interval'],
          'autoUpdate': values['autoUpdate'],
          'groups': selectedGroups,
          'options': values['options'],
        });
      }
    });
  }

  Future<void> runAction(String key, Future<void> Function() action) async {
    setState(() {
      busy.add(key);
      error = null;
    });
    try {
      await action();
      await load();
    } catch (e) {
      if (mounted) setState(() => error = e);
    } finally {
      if (mounted) setState(() => busy.remove(key));
    }
  }

  Future<void> remove(SbrProviderSummary p) async {
    final ok = await showEditorConfirm(
      context,
      title: '删除 Provider',
      message: '确定删除 ${p.tag} 及其组引用？',
      confirmLabel: '删除',
      destructive: true,
    );
    if (!ok || !mounted || document == null) return;
    await runAction(p.tag, () async {
      await widget.bridge.deleteProvider(
        profileId: widget.profileId,
        revision: document!.revision,
        sourceId: p.sourceId.isEmpty ? null : p.sourceId,
        tag: p.sourceId.isEmpty ? p.tag : null,
      );
    });
  }

  @override
  Widget build(BuildContext context) {
    final currentSnapshot = snapshot;
    final items = currentSnapshot?.providers ?? const <SbrProviderSummary>[];
    final providerGroups = currentSnapshot?.groups ?? const <WireMap>[];
    final normalizedQuery = query.trim().toLowerCase();
    final visibleItems = items
        .where(
          (provider) =>
              normalizedQuery.isEmpty ||
              provider.name.toLowerCase().contains(normalizedQuery) ||
              provider.tag.toLowerCase().contains(normalizedQuery) ||
              provider.type.toLowerCase().contains(normalizedQuery) ||
              provider.url.toLowerCase().contains(normalizedQuery) ||
              provider.groups.any(
                (group) => group.toLowerCase().contains(normalizedQuery),
              ),
        )
        .toList();
    final colors = prism.Theme.of(context).colorScheme;
    return EdgeSwipeBack(
      onBack: widget.onBack,
      child: Column(
        children: [
          PrismPageHeader(
            title: '节点订阅',
            onBack: widget.onBack,
            trailing: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                prism.IconButton(
                  tooltip: '刷新',
                  onPressed: loading ? null : load,
                  icon: Icon(
                    material.Icons.refresh_rounded,
                    color: colors.onSurface,
                  ),
                ),
                const SizedBox(width: 8),
                prism.FilledButton.icon(
                  onPressed: loading || document == null ? null : () => edit(),
                  icon: const Icon(material.Icons.add_rounded),
                  label: const Text('添加'),
                ),
              ],
            ),
          ),
          Expanded(
            child: ListView(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
              children: [
                if (loading) ...[
                  const prism.LinearProgressIndicator(),
                  const SizedBox(height: 12),
                ],
                if (items.isNotEmpty) ...[
                  prism.SearchField(
                    onChanged: (value) => setState(() => query = value),
                    hintText: '搜索名称、Tag、类型、URL 或策略组',
                  ),
                  const SizedBox(height: 16),
                ],
                if (error != null)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 12),
                    child: Text(
                      '操作失败：$error',
                      style: TextStyle(color: colors.error),
                    ),
                  ),
                if (!loading && items.isEmpty)
                  const EditorGroup(
                    rows: [EditorEmptyRow(message: '当前配置没有 Provider。')],
                  ),
                if (!loading && items.isNotEmpty && visibleItems.isEmpty)
                  const EditorGroup(
                    rows: [EditorEmptyRow(message: '没有匹配的 Provider。')],
                  ),
                for (final p in visibleItems) ...[
                  EditorGroup(
                    rows: [
                      EditorRow(title: p.name, subtitle: p.tag, value: p.type),
                      if (p.url.isNotEmpty)
                        Padding(
                          padding: const EdgeInsets.fromLTRB(16, 10, 16, 10),
                          child: Text(
                            p.url,
                            maxLines: 2,
                            overflow: TextOverflow.ellipsis,
                          ),
                        ),
                      Padding(
                        padding: const EdgeInsets.fromLTRB(16, 10, 16, 10),
                        child: Wrap(
                          spacing: 12,
                          children: [
                            Text(
                              p.nodeCount < 0 ? '节点数未知' : '节点 ${p.nodeCount}',
                            ),
                            Text(
                              p.autoUpdate ? '自动更新 · ${p.interval} 分钟' : '手动更新',
                            ),
                            if (p.running) const Text('运行中'),
                          ],
                        ),
                      ),
                      if (p.groups.isNotEmpty)
                        EditorRow(title: '策略组', value: p.groups.join('、')),
                      if (p.nodes.isNotEmpty) ...[
                        EditorRow(
                          title: '节点列表（${p.nodes.length}）',
                          trailing: Icon(
                            expandedNodeLists.contains(p.tag)
                                ? material.Icons.expand_less_rounded
                                : material.Icons.expand_more_rounded,
                            color: colors.onSurfaceVariant,
                          ),
                          onTap: () => setState(() {
                            if (!expandedNodeLists.remove(p.tag)) {
                              expandedNodeLists.add(p.tag);
                            }
                          }),
                        ),
                        if (expandedNodeLists.contains(p.tag))
                          for (final node in p.nodes)
                            EditorRow(
                              title: node['tag']?.toString() ?? '',
                              value: node['type']?.toString() ?? '',
                            ),
                      ],
                      if (p.fields['hasSubscriptionInfo'] == true)
                        Padding(
                          padding: const EdgeInsets.fromLTRB(16, 10, 16, 10),
                          child: Text(
                            '上传 ${p.fields['upload']} · 下载 ${p.fields['download']} · 总量 ${p.fields['total']} · 到期 ${p.fields['expire']}',
                          ),
                        ),
                      Padding(
                        padding: const EdgeInsets.fromLTRB(8, 4, 8, 8),
                        child: Wrap(
                          crossAxisAlignment: WrapCrossAlignment.center,
                          children: [
                            prism.TextButton(
                              onPressed: busy.contains(p.tag)
                                  ? null
                                  : () => edit(provider: p),
                              child: const Text('编辑'),
                            ),
                            if (p.canUpdate)
                              prism.TextButton(
                                onPressed: busy.contains(p.tag)
                                    ? null
                                    : () => runAction(p.tag, () async {
                                        await widget.bridge.updateProvider(
                                          profileId: widget.profileId,
                                          tag: p.tag,
                                        );
                                      }),
                                child: const Text('立即更新'),
                              ),
                            prism.TextButton(
                              onPressed: busy.contains(p.tag)
                                  ? null
                                  : () => remove(p),
                              child: Text(
                                '删除',
                                style: TextStyle(color: colors.error),
                              ),
                            ),
                            if (busy.contains(p.tag))
                              const prism.ActivityIndicator(size: 18),
                          ],
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 16),
                ],
                if (providerGroups.isNotEmpty)
                  Padding(
                    padding: const EdgeInsets.only(top: 4),
                    child: Text(
                      '可用策略组：${providerGroups.map((g) => g['tag']).join(' · ')}',
                      style: TextStyle(
                        color: colors.onSurfaceVariant,
                        fontSize: 12,
                      ),
                    ),
                  ),
                if (document != null)
                  Padding(
                    padding: const EdgeInsets.only(top: 8),
                    child: Text(
                      '所有写入使用配置 revision ${document!.revision.substring(0, document!.revision.length > 12 ? 12 : document!.revision.length)}。',
                      style: TextStyle(
                        color: colors.onSurfaceVariant,
                        fontSize: 12,
                      ),
                    ),
                  ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
