import 'dart:convert';

// Prism UI 0.1.3 still targets the in-SDK Material widget types.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';
import 'package:sbr_flutter_ui/dns_condition_tree.dart';

class DnsRulesEditor extends StatefulWidget {
  const DnsRulesEditor({
    super.key,
    required this.content,
    required this.saving,
    required this.onSave,
    required this.metadata,
    required this.onToggleEnabled,
    required this.onSaveRemark,
    required this.onDeleteDisabled,
  });

  final String content;
  final bool saving;
  final Future<void> Function(String content) onSave;
  final Map<String,Object?> metadata;
  final Future<void> Function(int? rawIndex,int? disabledIndex,bool enabled,String ruleJson,String remark) onToggleEnabled;
  final Future<void> Function(String ruleJson,String remark) onSaveRemark;
  final Future<void> Function(int disabledIndex,String ruleJson) onDeleteDisabled;

  @override
  State<DnsRulesEditor> createState() => _DnsRulesEditorState();
}

class _DnsRulesEditorState extends State<DnsRulesEditor> {
  late Map<String, dynamic> root;
  late List<dynamic> rules;

  @override
  void initState() {
    super.initState();
    _decode();
  }

  @override
  void didUpdateWidget(covariant DnsRulesEditor oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.content != widget.content) _decode();
  }

  void _decode() {
    final decoded = jsonDecode(widget.content);
    if (decoded is! Map<String, dynamic>) {
      throw const FormatException('配置根节点必须是 JSON 对象');
    }
    root = decoded;
    final dns = root['dns'];
    final value = dns is Map ? dns['rules'] : null;
    rules = value is List ? List<dynamic>.from(value) : <dynamic>[];
  }

  List<MapEntry<int, Map<String, dynamic>>> get objectRules => [
    for (var i = 0; i < rules.length; i++)
      if (rules[i] is Map)
        MapEntry(i, Map<String, dynamic>.from(rules[i] as Map)),
  ];

  String _summary(Map<String, dynamic> rule) {
    final action = rule['action']?.toString();
    final target = rule['server'] ?? rule['outbound'] ?? rule['rcode'];
    final conditionKeys = rule.keys.where((key) => !const {
      'action', 'server', 'outbound', 'rcode', 'rewrite_ttl',
      'client_subnet', 'disable_cache', 'method', 'no_drop', 'sniffer',
    }.contains(key)).toList();
    final condition = conditionKeys.isEmpty
        ? '无条件'
        : conditionKeys.take(3).join(' · ');
    return [
      if (action != null && action.isNotEmpty) action,
      if (target != null && target.toString().isNotEmpty) target.toString(),
      condition,
    ].join('  ·  ');
  }

  String _remarkFor(int rawIndex) {
    final active=widget.metadata['active'];
    if(active is! List)return '';
    for(final item in active)if(item is Map&&item['rawIndex']==rawIndex)return item['remark']?.toString()??'';
    return '';
  }
  List<Map<String,Object?>> get _disabledEntries => (widget.metadata['disabled'] as List? ?? const [])
      .whereType<Map>().map((item)=>Map<String,Object?>.from(item)).toList(growable:false);

  Future<Map<String,dynamic>?> _editRule(Map<String,dynamic> initial,{required String initialRemark}) async {
    final conditioned=await DnsConditionTreeDialog.show(context,initial);
    if(conditioned==null||!mounted)return null;
    final existingAction=initial['action']?.toString()??'';
    const actions=['route','reject','predefined','route-options'];
    if(existingAction.isNotEmpty&&!actions.contains(existingAction))return Map<String,dynamic>.from(conditioned)..['_localRemark']=initialRemark;
    var action=existingAction.isEmpty?'route':existingAction;
    final root=jsonDecode(widget.content) as Map<String,dynamic>;
    final dnsRoot=root['dns'],rawServers=dnsRoot is Map?dnsRoot['servers']:null;
    final servers=<String>{
      if(rawServers is List)for(final item in rawServers)
        if(item is Map&&item['tag'] is String)(item['tag'] as String),
      if((initial['server']??initial['outbound']) is String&&((initial['server']??initial['outbound']) as String).isNotEmpty)(initial['server']??initial['outbound']) as String,
    }.toList();
    var server=(initial['server']??initial['outbound']??'').toString();
    var rcode=(initial['rcode']??'').toString();
    var ttl=(initial['rewrite_ttl']??'').toString();
    var subnet=(initial['client_subnet']??'').toString();
    var disableCache=initial['disable_cache']==true;
    final serverController=material.TextEditingController(text:server);
    final rcodeController=material.TextEditingController(text:rcode);
    final ttlController=material.TextEditingController(text:ttl);
    final subnetController=material.TextEditingController(text:subnet);
    final remarkController=material.TextEditingController(text:initialRemark);
    String? error;
    final accepted=await material.showDialog<Map<String,dynamic>>(
      context:context,
      builder:(dialogContext)=>material.StatefulBuilder(builder:(context,refresh)=>material.AlertDialog(
        title:const Text('DNS 规则动作'),
        content:SizedBox(width:520,child:SingleChildScrollView(child:Column(
          mainAxisSize:MainAxisSize.min,children:[
            material.DropdownButtonFormField<String>(
              initialValue:action,decoration:const material.InputDecoration(labelText:'动作'),
              items:[for(final item in actions)material.DropdownMenuItem(value:item,child:Text(item))],
              onChanged:(value){if(value!=null)refresh(()=>action=value);},
            ),
            if(action=='route')...[
              const SizedBox(height:10),
              if(servers.isNotEmpty)material.DropdownButtonFormField<String>(
                initialValue:servers.contains(server)?server:null,isExpanded:true,
                decoration:const material.InputDecoration(labelText:'目标 DNS 服务器'),
                items:[for(final item in servers)material.DropdownMenuItem(value:item,child:Text(item))],
                onChanged:(value){if(value!=null)refresh(()=>server=value);},
              ) else material.TextField(controller:serverController,
                decoration:const material.InputDecoration(labelText:'目标 DNS 服务器'),
                onChanged:(value)=>server=value),
            ],
            if(action=='predefined')material.TextField(controller:rcodeController,
              decoration:const material.InputDecoration(labelText:'响应码 rcode'),
              onChanged:(value)=>rcode=value),
            material.SwitchListTile(contentPadding:EdgeInsets.zero,
              title:const Text('禁用缓存'),value:disableCache,
              onChanged:(value)=>refresh(()=>disableCache=value)),
            material.TextField(controller:ttlController,
              decoration:const material.InputDecoration(labelText:'改写 TTL（秒）'),
              keyboardType:TextInputType.number,onChanged:(value)=>ttl=value),
            material.TextField(controller:subnetController,
              decoration:const material.InputDecoration(labelText:'客户端子网'),
              onChanged:(value)=>subnet=value),
            material.TextField(controller:remarkController,
              decoration:const material.InputDecoration(labelText:'备注（仅保存在本机）')),
            if(error!=null)Text(error!,style:TextStyle(color:material.Theme.of(context).colorScheme.error)),
          ],
        ))),
        actions:[
          material.TextButton(onPressed:()=>Navigator.pop(dialogContext),child:const Text('取消')),
          material.FilledButton(onPressed:(){
            if(action=='route'&&server.trim().isEmpty){refresh(()=>error='请选择目标 DNS 服务器');return;}
            final parsedTtl=ttl.trim().isEmpty?null:int.tryParse(ttl.trim());
            if(ttl.trim().isNotEmpty&&parsedTtl==null){refresh(()=>error='TTL 必须是整数');return;}
            final next=Map<String,dynamic>.from(conditioned)..['action']=action;
            if(action=='route'){next['server']=server.trim();next.remove('outbound');}else{next.remove('server');}
            if(action=='predefined'&&rcode.trim().isNotEmpty)next['rcode']=rcode.trim();else next.remove('rcode');
            if(parsedTtl==null)next.remove('rewrite_ttl');else next['rewrite_ttl']=parsedTtl;
            if(subnet.trim().isEmpty)next.remove('client_subnet');else next['client_subnet']=subnet.trim();
            if(disableCache)next['disable_cache']=true;
            else if(initial.containsKey('disable_cache'))next['disable_cache']=false;
            else next.remove('disable_cache');
            next['_localRemark']=remarkController.text;
            Navigator.pop(dialogContext,next);
          },child:const Text('应用')),
        ],
      )),
    );
    serverController.dispose();rcodeController.dispose();ttlController.dispose();
    subnetController.dispose();remarkController.dispose();
    return accepted;
  }

  Future<void> _mutateRule(int? rawIndex) async {
    if (widget.saving) return;
    final current = rawIndex == null ? <String, dynamic>{
      'type': 'logical',
      'mode': 'and',
      'rules': <dynamic>[],
      'action': 'route',
    } : Map<String, dynamic>.from(rules[rawIndex] as Map);
    final currentRemark=rawIndex==null?'':_remarkFor(rawIndex);
    final parsed = await _editRule(current,initialRemark:currentRemark);
    if (parsed == null || !mounted) return;
    final localRemark=parsed.remove('_localRemark')?.toString()??currentRemark;
    final ruleJson=jsonEncode(parsed);
    final saveRemark=widget.onSaveRemark;
    final next = List<dynamic>.from(rules);
    if (rawIndex == null) {
      next.add(parsed);
    } else {
      next[rawIndex] = parsed;
    }
    await _save(next);
    await saveRemark(ruleJson,localRemark);
  }

  Future<void> _deleteRule(int rawIndex) async {
    if (widget.saving) return;
    final accepted = await material.showDialog<bool>(
      context: context,
      builder: (dialogContext) => material.AlertDialog(
        title: const Text('删除 DNS 规则'),
        content: const Text('删除后会写入配置，并提供短暂的撤销操作。'),
        actions: [
          material.TextButton(
            onPressed: () => Navigator.pop(dialogContext, false),
            child: const Text('取消'),
          ),
          material.TextButton(
            onPressed: () => Navigator.pop(dialogContext, true),
            child: const Text('删除'),
          ),
        ],
      ),
    );
    if (accepted != true || !mounted) return;
    final previousContent=const JsonEncoder.withIndent('  ').convert(root);
    final messenger=material.ScaffoldMessenger.of(context);
    final next = List<dynamic>.from(rules)..removeAt(rawIndex);
    await _save(next);
    messenger.showSnackBar(material.SnackBar(content:const Text('已删除 DNS 规则'),action:material.SnackBarAction(label:'撤销',onPressed:()=>widget.onSave(previousContent))));
  }

  Future<void> _save(List<dynamic> nextRules) async {
    final dns = root['dns'];
    final nextRoot = Map<String, dynamic>.from(root);
    final nextDns = dns is Map
        ? Map<String, dynamic>.from(dns)
        : <String, dynamic>{};
    nextDns['rules'] = nextRules;
    nextRoot['dns'] = nextDns;
    await widget.onSave(const JsonEncoder.withIndent('  ').convert(nextRoot));
  }

  @override
  Widget build(BuildContext context) {
    final entries = objectRules;
    return ListView(
      padding: const EdgeInsets.fromLTRB(18, 4, 18, 28),
      children: [
        Row(children: [
          Expanded(
            child: Text(
              '${entries.length} 条规则 · 原始数组 ${rules.length} 项',
              style: const TextStyle(fontSize: 12),
            ),
          ),
          material.FilledButton.tonalIcon(
            onPressed: widget.saving ? null : () => _mutateRule(null),
            icon: const Icon(material.Icons.add, size: 18),
            label: const Text('添加'),
          ),
        ]),
        const SizedBox(height: 10),
        if (rules.isEmpty)
          const Text('暂无 DNS 规则')
        else
          for (final entry in entries)
            Padding(
              padding: const EdgeInsets.only(bottom: 8),
              child: Surface(
                color: material.Theme.of(context).colorScheme.surfaceContainerLow,
                child: material.ListTile(
                  title: Text('规则 ${entry.key + 1}'),
                  subtitle: Text(
                    _summary(entry.value),
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                  ),
                  trailing: Wrap(children: [
                    material.Switch(value:true,onChanged:widget.saving?null:(value)=>widget.onToggleEnabled(entry.key,null,value,jsonEncode(entry.value),_remarkFor(entry.key))),
                    material.IconButton(
                      tooltip: '可视化编辑条件',
                      onPressed: widget.saving
                          ? null : () => _mutateRule(entry.key),
                      icon: const Icon(material.Icons.edit_outlined),
                    ),
                    material.IconButton(
                      tooltip: '删除',
                      onPressed: widget.saving
                          ? null : () => _deleteRule(entry.key),
                      icon: const Icon(material.Icons.delete_outline),
                    ),
                  ]),
                  onTap: widget.saving ? null : () => _mutateRule(entry.key),
                ),
              ),
            ),
        if(_disabledEntries.isNotEmpty)...[
          const SizedBox(height:18),
          const Text('已禁用（仅本机）',style:TextStyle(fontWeight:FontWeight.w600)),
          for(final item in _disabledEntries)Padding(padding:const EdgeInsets.only(top:8),child:Surface(color:material.Theme.of(context).colorScheme.surfaceContainerLow,child:material.ListTile(
            title:Text((jsonDecode(item['ruleJson']?.toString()??'{}') as Map)['action']?.toString()??'已禁用 DNS 规则'),
            subtitle:Text(item['remark']?.toString()??'',maxLines:2,overflow:TextOverflow.ellipsis),
            trailing:Wrap(children:[
              material.IconButton(tooltip:'恢复启用',onPressed:widget.saving?null:()=>widget.onToggleEnabled(null,item['disabledIndex'] as int,true,item['ruleJson'].toString(),item['remark']?.toString()??''),icon:const Icon(material.Icons.restore)),
              material.IconButton(tooltip:'永久删除',onPressed:widget.saving?null:()=>widget.onDeleteDisabled(item['disabledIndex'] as int,item['ruleJson'].toString()),icon:const Icon(material.Icons.delete_outline)),
            ]),
          ))),
        ],
        const SizedBox(height: 12),
        Text(
          '支持规则列表、动作/目标、条件树、启用/禁用、设备备注、删除撤销；未知字段、JSON 值类型及非对象数组项保留。',
          style: TextStyle(
            color: material.Theme.of(context).colorScheme.onSurfaceVariant,
            fontSize: 12,
          ),
        ),
      ],
    );
  }
}
