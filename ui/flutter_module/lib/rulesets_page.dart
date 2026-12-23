
import 'dart:async';
import 'dart:convert';
// ignore: deprecated_member_use
import 'package:flutter/material.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';

class RuleSetsManagementPage extends StatefulWidget {
  const RuleSetsManagementPage({super.key, required this.bridge, required this.profileId, required this.onBack});
  final SbrBridgeClient bridge;
  final int profileId;
  final VoidCallback onBack;
  @override
  State<RuleSetsManagementPage> createState() => _RuleSetsManagementPageState();
}

class _RuleSetsManagementPageState extends State<RuleSetsManagementPage> {
  SbrProfileDocument? document;
  List<Map<String, dynamic>> items = [];
  Object? error;
  bool loading = true, saving = false;
  final Set<String> updating = {};
  @override
  void initState() { super.initState(); unawaited(load()); }

  Future<void> load() async {
    if (!mounted) return;
    setState(() { loading = true; error = null; });
    try {
      final doc = await widget.bridge.getProfileDocument(widget.profileId);
      final root = jsonDecode(doc.content);
      if (root is! Map<String, dynamic>) throw const FormatException('配置根节点必须是对象');
      final route = root['route'];
      if (route != null && route is! Map) throw const FormatException('route 必须是对象');
      final raw = route is Map ? route['rule_set'] : null;
      if (raw != null && raw is! List) throw const FormatException('route.rule_set 必须是数组');
      final parsed = (raw as List? ?? const []).map((v) {
        if (v is! Map) throw const FormatException('Rule Set 条目必须是对象');
        return Map<String, dynamic>.from(v);
      }).toList();
      if (mounted) setState(() { document = doc; items = parsed; loading = false; });
    } catch (e) { if (mounted) setState(() { error = e; loading = false; }); }
  }

  Future<void> saveItems(List<Map<String, dynamic>> next) async {
    final doc = document;
    if (doc == null || saving || loading) return;
    final tags = <String>{};
    for (final item in next) {
      final tag = item['tag'];
      if (tag is! String || tag.trim().isEmpty) {
        setState(() => error = const FormatException('Rule Set tag 不能为空'));
        return;
      }
      if (!tags.add(tag)) {
        setState(() => error = StateError('Rule Set tag 重复：$tag'));
        return;
      }
    }
    setState(() { saving = true; error = null; });
    try {
      final root = jsonDecode(doc.content) as Map<String, dynamic>;
      final route = root['route'] is Map ? Map<String, dynamic>.from(root['route'] as Map) : <String, dynamic>{};
      route['rule_set'] = next; root['route'] = route;
      await widget.bridge.saveProfileContent(id: widget.profileId, content: const JsonEncoder.withIndent('  ').convert(root), revision: doc.revision);
      final fresh = await widget.bridge.getProfileDocument(widget.profileId);
      if (mounted) setState(() { document = fresh; items = next; saving = false; });
    } catch (e) { if (mounted) setState(() { error = e; saving = false; }); }
  }

  Future<void> edit({int? index}) async {
    final current = index == null ? <String, dynamic>{'type':'remote','tag':'','format':'binary','url':'','download_detour':'','update_interval':'1d'} : Map<String, dynamic>.from(items[index]);
    final controller = TextEditingController(text: const JsonEncoder.withIndent('  ').convert(current));
    final result = await showDialog<Map<String, dynamic>>(context: context, builder: (ctx) => AlertDialog(
      title: Text(index == null ? '添加 Rule Set' : '编辑 ${current['tag']}'),
      content: SizedBox(width: 560, child: TextField(controller: controller, minLines: 12, maxLines: 20, style: const TextStyle(fontFamily:'monospace',fontSize:12), decoration: const InputDecoration(border: OutlineInputBorder(), helperText:'完整 JSON 对象；未知字段保留。'))),
      actions: [TextButton(onPressed:()=>Navigator.pop(ctx), child:const Text('取消')),
        FilledButton(onPressed:(){
          try {
            final value=jsonDecode(controller.text);
            if(value is! Map<String,dynamic>) throw const FormatException('必须是 JSON 对象');
            if((value['tag'] as String? ?? '').trim().isEmpty) throw const FormatException('tag 不能为空');
            if(!{'remote','local'}.contains(value['type'])) throw const FormatException('type 必须是 remote 或 local');
            Navigator.pop(ctx,value);
          } catch(e) { ScaffoldMessenger.of(ctx).showSnackBar(SnackBar(content:Text('JSON 无效：$e'))); }
        }, child:const Text('应用'))],
    ));
    controller.dispose();
    if(result==null || !mounted) return;
    final next=List<Map<String,dynamic>>.from(items);
    if(next.asMap().entries.any((e)=>e.key!=index && e.value['tag']==result['tag'])) { setState(()=>error=StateError('Rule Set tag 已存在')); return; }
    if(index==null) next.add(result); else next[index]=result;
    await saveItems(next);
  }

  Future<void> deleteItem(int index) async {
    if (saving || loading || index < 0 || index >= items.length) return;
    final item = items[index];
    final tag = item['tag']?.toString() ?? '';
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('删除 Rule Set'),
        content: Text('确定删除「$tag」？此操作会立即写入当前配置。'),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('取消')),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('删除')),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    final next = List<Map<String, dynamic>>.from(items)..removeAt(index);
    await saveItems(next);
  }

  Future<void> updateItem(Map<String,dynamic> item) async {
    final rev=document?.revision, tag=item['tag'] as String? ?? '';
    if(rev==null || tag.isEmpty || saving || loading || updating.contains(tag)) return;
    setState(()=>updating.add(tag));
    try { await widget.bridge.updateRuleSet(profileId:widget.profileId,revision:rev,tag:tag); await load(); }
    catch(e) { if(mounted) setState(()=>error=e); }
    finally { if(mounted) setState(()=>updating.remove(tag)); }
  }

  @override
  Widget build(BuildContext context) => ListView(padding:const EdgeInsets.all(18),children:[
    Row(children:[TextButton.icon(onPressed:widget.onBack,icon:const Icon(Icons.arrow_back),label:const Text('更多')),const Spacer(),
      IconButton(onPressed:loading||saving?null:load,icon:const Icon(Icons.refresh)),
      FilledButton.icon(onPressed:loading||saving?null:()=>edit(),icon:const Icon(Icons.add),label:const Text('添加'))]),
    if(loading||saving) const LinearProgressIndicator(),
    if(error!=null) Text('操作失败：$error',style:TextStyle(color:Theme.of(context).colorScheme.error)),
    if(!loading&&items.isEmpty) const Padding(padding:EdgeInsets.all(20),child:Text('当前配置没有 Rule Set。')),
    for(var i=0;i<items.length;i++) Card(child:ListTile(
      title:Text(items[i]['tag']?.toString()??''),
      subtitle:Text([items[i]['type'],items[i]['format'],items[i]['url']??items[i]['path'],items[i]['update_interval']].whereType<String>().where((v)=>v.isNotEmpty).join(' · ')),
      isThreeLine:true,
      trailing:updating.contains(items[i]['tag'])
        ? const SizedBox(width:20,height:20,child:CircularProgressIndicator(strokeWidth:2))
        : PopupMenuButton<String>(enabled:!saving&&!loading,onSelected:(action){
          if(action=='edit') unawaited(edit(index:i));
          if(action=='update') unawaited(updateItem(items[i]));
          if(action=='up'&&i>0){final next=List<Map<String,dynamic>>.from(items);final v=next.removeAt(i);next.insert(i-1,v);unawaited(saveItems(next));}
          if(action=='down'&&i<items.length-1){final next=List<Map<String,dynamic>>.from(items);final v=next.removeAt(i);next.insert(i+1,v);unawaited(saveItems(next));}
          if(action=='delete') unawaited(deleteItem(i));
        },itemBuilder:(ctx)=>[
          const PopupMenuItem(value:'edit',child:Text('编辑 JSON')),
          if(items[i]['type']=='remote') const PopupMenuItem(value:'update',child:Text('立即更新')),
          if(i>0) const PopupMenuItem(value:'up',child:Text('上移')),
          if(i<items.length-1) const PopupMenuItem(value:'down',child:Text('下移')),
          const PopupMenuItem(value:'delete',child:Text('删除')),
        ]),
    )),
    if(document!=null) Text('配置写入使用 revision ${document!.revision.substring(0,document!.revision.length>12?12:document!.revision.length)}；远程更新走原生 Rule Set worker，并校验当前运行会话。'),
  ]);
}
