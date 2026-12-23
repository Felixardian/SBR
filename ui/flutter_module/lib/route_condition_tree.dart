import 'dart:convert';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as m;
import 'package:flutter/widgets.dart';

const routeConditionTypes = <String>[
  'domain','domain_suffix','domain_keyword','domain_regex','geosite',
  'ip_cidr','ip_is_private','source_ip_cidr','source_ip_is_private',
  'port','port_range','source_port','source_port_range','inbound',
  'network','protocol','process_name','process_path','package_name',
  'user','user_id','auth_user','clash_mode','network_type',
  'network_is_expensive','wifi_ssid','wifi_bssid','rule_set','logical',
];
const _routeLabels = <String,String>{
  'domain':'域名','domain_suffix':'域名后缀','domain_keyword':'域名关键词',
  'domain_regex':'域名正则','geosite':'GeoSite','ip_cidr':'目标 IP 段',
  'ip_is_private':'目标为私有 IP','source_ip_cidr':'来源 IP 段',
  'source_ip_is_private':'来源为私有 IP','port':'目标端口','port_range':'目标端口范围',
  'source_port':'来源端口','source_port_range':'来源端口范围','inbound':'入站',
  'network':'网络协议','protocol':'探测协议','process_name':'进程名称',
  'process_path':'进程路径','package_name':'应用包名','user':'用户',
  'user_id':'用户 ID','auth_user':'认证用户','clash_mode':'Clash 模式',
  'network_type':'网络类型','network_is_expensive':'计费网络',
  'wifi_ssid':'Wi-Fi 名称','wifi_bssid':'Wi-Fi BSSID','rule_set':'规则集',
  'logical':'逻辑组合',
};
const _routeBoolKeys = <String>{'ip_is_private','source_ip_is_private','network_is_expensive'};
dynamic _copy(dynamic value)=>jsonDecode(jsonEncode(value));

class RouteConditionTreeDialog extends StatefulWidget {
  const RouteConditionTreeDialog({super.key,required this.rule});
  final Map<String,dynamic> rule;
  static Future<Map<String,dynamic>?> show(BuildContext context,Map<String,dynamic> rule)=>
    m.showDialog<Map<String,dynamic>>(context:context,barrierDismissible:false,
      builder:(_)=>RouteConditionTreeDialog(rule:rule));
  @override State<RouteConditionTreeDialog> createState()=>_RouteConditionTreeDialogState();
}
class _RouteConditionTreeDialogState extends State<RouteConditionTreeDialog>{
  final _form=m.GlobalKey<m.FormState>();
  late Map<String,dynamic> _rule;
  late Map<String,dynamic> _condition;
  @override void initState(){
    super.initState();
    _rule=Map<String,dynamic>.from(_copy(widget.rule) as Map);
    _condition={for(final e in _rule.entries)
      if(routeConditionTypes.contains(e.key)||const {'type','mode','rules','invert'}.contains(e.key))
        e.key:_copy(e.value)};
  }
  void _save(){
    if(!(_form.currentState?.validate()??false)) return;
    _form.currentState?.save();
    final result=Map<String,dynamic>.from(_rule);
    for(final key in routeConditionTypes){result.remove(key);}
    for(final key in const ['type','mode','rules','invert']){result.remove(key);}
    result.addAll(_condition);
    Navigator.of(context).pop(result);
  }
  @override Widget build(BuildContext context)=>m.AlertDialog(
    title:const Text('可视化编辑路由条件'),
    content:SizedBox(width:720,child:m.Form(key:_form,child:SingleChildScrollView(
      child:_RouteConditionNode(node:_condition,depth:0,
        onChanged:(v)=>setState(()=>_condition=Map<String,dynamic>.from(_copy(v) as Map))))),),
    actions:[m.TextButton(onPressed:()=>Navigator.pop(context),child:const Text('取消')),
      m.FilledButton(onPressed:_save,child:const Text('应用条件'))],
  );
}
class _RouteConditionNode extends StatefulWidget{
  const _RouteConditionNode({super.key,required this.node,required this.depth,required this.onChanged,this.onRemove});
  final Map<String,dynamic> node;final int depth;
  final ValueChanged<Map<String,dynamic>> onChanged;final VoidCallback? onRemove;
  @override State<_RouteConditionNode> createState()=>_RouteConditionNodeState();
}
class _RouteConditionNodeState extends State<_RouteConditionNode>{
  late Map<String,dynamic> n;
  bool get logical=>n['type']=='logical';
  @override void initState(){super.initState();n=Map<String,dynamic>.from(_copy(widget.node) as Map);}
  @override void didUpdateWidget(covariant _RouteConditionNode old){
    super.didUpdateWidget(old);if(!identical(old.node,widget.node))n=Map<String,dynamic>.from(_copy(widget.node) as Map);
  }
  void commit()=>widget.onChanged(Map<String,dynamic>.from(_copy(n) as Map));
  void add(String key){
    if(key=='logical'){
      final children=List<dynamic>.from(n['rules'] is List?n['rules'] as List:const [])
        ..add({'type':'logical','mode':'and','rules':<dynamic>[]});
      n['type']='logical';n['mode']??='and';n['rules']=children;
    }else{n[key]=_routeBoolKeys.contains(key)?true:<dynamic>[];}
    commit();
  }
  void childChanged(int i,Map<String,dynamic> value){
    final a=List<dynamic>.from(n['rules'] as List)..[i]=value;n['rules']=a;commit();
  }
  void childRemoved(int i){
    final a=List<dynamic>.from(n['rules'] as List)..removeAt(i);n['rules']=a;commit();
  }
  @override Widget build(BuildContext context){
    final keys=n.keys.where(routeConditionTypes.contains).toList();
    final children=n['rules'] is List?List<dynamic>.from(n['rules'] as List):<dynamic>[];
    return m.Card(margin:EdgeInsets.only(left:widget.depth==0?0:12,bottom:10),
      child:Padding(padding:const EdgeInsets.all(12),child:Column(
        crossAxisAlignment:CrossAxisAlignment.start,children:[
          if(widget.onRemove!=null)Align(alignment:Alignment.centerRight,
            child:m.IconButton(onPressed:widget.onRemove,icon:const Icon(m.Icons.close))),
          if(logical)...[
            Row(children:[const Expanded(child:Text('逻辑组合')),SizedBox(width:150,
              child:m.DropdownButtonFormField<String>(
                initialValue:n['mode']=='or'?'or':'and',
                decoration:const m.InputDecoration(labelText:'匹配模式',isDense:true),
                items:const [m.DropdownMenuItem(value:'and',child:Text('全部满足 AND')),
                  m.DropdownMenuItem(value:'or',child:Text('任一满足 OR'))],
                onChanged:(v){if(v!=null){n['mode']=v;commit();}}))]),
            m.SwitchListTile(contentPadding:EdgeInsets.zero,title:const Text('反转此逻辑组'),
              value:n['invert']==true,onChanged:(v){if(v){n['invert']=true;}else{n.remove('invert');}commit();}),
            for(var i=0;i<children.length;i++)
              if(children[i] is Map)_RouteConditionNode(key:ValueKey('route-child-$i'),
                node:Map<String,dynamic>.from(children[i] as Map),depth:widget.depth+1,
                onChanged:(v)=>childChanged(i,v),onRemove:()=>childRemoved(i))
              else m.ListTile(dense:true,title:Text('保留的非对象条件 #${i+1}'),
                subtitle:Text(jsonEncode(children[i]),maxLines:2,overflow:TextOverflow.ellipsis)),
            _AddRouteCondition(onAdd:add),
          ]else...[
            if(keys.isEmpty)const Text('无可识别条件字段；未知字段会原样保留。'),
            for(final key in keys)_RouteConditionValue(key:ValueKey(key),keyName:key,value:n[key],
              onKey:(next){final v=n.remove(key);n[next]=v;commit();},
              onValue:(v){n[key]=v;commit();},onRemove:(){n.remove(key);commit();}),
            m.SwitchListTile(contentPadding:EdgeInsets.zero,title:const Text('反转此条件'),
              value:n['invert']==true,onChanged:(v){if(v){n['invert']=true;}else{n.remove('invert');}commit();}),
            _AddRouteCondition(onAdd:add),
          ],
        ])));
  }
}
class _AddRouteCondition extends StatefulWidget{
  const _AddRouteCondition({required this.onAdd});final ValueChanged<String> onAdd;
  @override State<_AddRouteCondition> createState()=>_AddRouteConditionState();
}
class _AddRouteConditionState extends State<_AddRouteCondition>{
  String selected='domain_suffix';
  @override Widget build(BuildContext context)=>Row(children:[
    Expanded(child:m.DropdownButtonFormField<String>(initialValue:selected,isExpanded:true,
      decoration:const m.InputDecoration(labelText:'条件类型',isDense:true),
      items:[for(final key in routeConditionTypes)
        m.DropdownMenuItem(value:key,child:Text(_routeLabels[key]??key))],
      onChanged:(v){if(v!=null)setState(()=>selected=v);})),
    const SizedBox(width:8),
    m.OutlinedButton.icon(onPressed:()=>widget.onAdd(selected),
      icon:const Icon(m.Icons.add,size:18),label:const Text('添加')),
  ]);
}
class _RouteConditionValue extends StatelessWidget{
  const _RouteConditionValue({super.key,required this.keyName,required this.value,
    required this.onKey,required this.onValue,required this.onRemove});
  final String keyName;final dynamic value;final ValueChanged<String> onKey;
  final ValueChanged<dynamic> onValue;final VoidCallback onRemove;
  @override Widget build(BuildContext context){
    final isBool=_routeBoolKeys.contains(keyName);
    return Padding(padding:const EdgeInsets.only(bottom:8),child:Column(
      crossAxisAlignment:CrossAxisAlignment.start,children:[
        Row(children:[Expanded(child:m.DropdownButtonFormField<String>(
          initialValue:keyName,isExpanded:true,
          decoration:const m.InputDecoration(labelText:'条件字段',isDense:true),
          items:[for(final key in routeConditionTypes.where((v)=>v!='logical'))
            m.DropdownMenuItem(value:key,child:Text(_routeLabels[key]??key))],
          onChanged:(v){if(v!=null&&v!=keyName)onKey(v);})),
          m.IconButton(onPressed:onRemove,icon:const Icon(m.Icons.delete_outline))]),
        if(isBool)m.SwitchListTile(contentPadding:EdgeInsets.zero,title:const Text('匹配为真'),
          value:value==true,onChanged:onValue)
        else m.TextFormField(
          key:ValueKey('route-value-$keyName-${jsonEncode(value)}'),
          initialValue:const JsonEncoder.withIndent('  ').convert(value),
          minLines:1,maxLines:4,
          decoration:const m.InputDecoration(labelText:'值（JSON 字面量）',
            helperText:'字符串请带双引号；数组、数字和字符串按原 JSON 类型保存。',
            border:m.OutlineInputBorder()),
          validator:(v){try{jsonDecode(v??'');return null;}catch(_){return '请输入有效 JSON 值';}},
          onSaved:(v){try{onValue(jsonDecode(v??'null'));}catch(_){}},
        ),
      ]));
  }
}
