import 'dart:convert';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as m;
import 'package:flutter/widgets.dart';

const dnsConditionTypes = <String>[
  'domain','domain_suffix','domain_keyword','domain_regex','query_type','ip_cidr',
  'source_ip_cidr','port','source_port','inbound','network','protocol','client',
  'ip_version','ip_is_private','source_ip_is_private','package_name','auth_user',
  'clash_mode','network_type','network_is_expensive','wifi_ssid','wifi_bssid',
  'rule_set','logical',
];
const _labels = <String,String>{
  'domain':'域名','domain_suffix':'域名后缀','domain_keyword':'域名关键词',
  'domain_regex':'域名正则','query_type':'DNS 查询类型','ip_cidr':'目标 IP 段',
  'source_ip_cidr':'来源 IP 段','port':'目标端口','source_port':'来源端口',
  'inbound':'入站','network':'网络协议','protocol':'探测协议','client':'客户端',
  'ip_version':'IP 版本','ip_is_private':'目标为私有 IP',
  'source_ip_is_private':'来源为私有 IP','package_name':'应用包名',
  'auth_user':'认证用户','clash_mode':'Clash 模式','network_type':'网络类型',
  'network_is_expensive':'计费网络','wifi_ssid':'Wi-Fi 名称',
  'wifi_bssid':'Wi-Fi BSSID','rule_set':'规则集','logical':'逻辑组合',
};
const _boolKeys = <String>{'ip_is_private','source_ip_is_private','network_is_expensive'};
dynamic _clone(dynamic value) => jsonDecode(jsonEncode(value));

class DnsConditionTreeDialog extends StatefulWidget {
  const DnsConditionTreeDialog({super.key,required this.rule});
  final Map<String,dynamic> rule;
  static Future<Map<String,dynamic>?> show(m.BuildContext context,Map<String,dynamic> rule) =>
    m.showDialog<Map<String,dynamic>>(context:context,barrierDismissible:false,
      builder: (_) => DnsConditionTreeDialog(rule:rule));
  @override State<DnsConditionTreeDialog> createState()=>_DnsConditionTreeDialogState();
}
class _DnsConditionTreeDialogState extends State<DnsConditionTreeDialog> {
  final _form=m.GlobalKey<m.FormState>();
  late Map<String,dynamic> _rule;
  late Map<String,dynamic> _condition;
  @override void initState(){
    super.initState();
    _rule=Map<String,dynamic>.from(_clone(widget.rule) as Map);
    _condition={for(final e in _rule.entries)
      if(dnsConditionTypes.contains(e.key)||const {'type','mode','rules','invert'}.contains(e.key))
        e.key:_clone(e.value)};
  }
  void _save(){
    if(!(_form.currentState?.validate()??false)) return;
    _form.currentState?.save();
    final result=Map<String,dynamic>.from(_rule);
    for(final key in dnsConditionTypes){result.remove(key);}
    for(final key in const ['type','mode','rules','invert']){result.remove(key);}
    result.addAll(_condition);
    Navigator.of(context).pop(result);
  }
  @override Widget build(BuildContext context)=>m.AlertDialog(
    title:const Text('可视化编辑 DNS 条件'),
    content:SizedBox(width:720,child:m.Form(key:_form,child:SingleChildScrollView(
      child:_ConditionNode(node:_condition,depth:0,onChanged:(v)=>setState(
        ()=>_condition=Map<String,dynamic>.from(_clone(v) as Map)))))),
    actions:[m.TextButton(onPressed:()=>Navigator.pop(context),child:const Text('取消')),
      m.FilledButton(onPressed:_save,child:const Text('应用条件'))],
  );
}

class _ConditionNode extends StatefulWidget {
  const _ConditionNode({super.key,required this.node,required this.depth,required this.onChanged,this.onRemove});
  final Map<String,dynamic> node; final int depth;
  final ValueChanged<Map<String,dynamic>> onChanged; final VoidCallback? onRemove;
  @override State<_ConditionNode> createState()=>_ConditionNodeState();
}
class _ConditionNodeState extends State<_ConditionNode>{
  late Map<String,dynamic> n;
  bool get logical=>n['type']=='logical';
  @override void initState(){super.initState();n=Map<String,dynamic>.from(_clone(widget.node) as Map);}
  @override void didUpdateWidget(covariant _ConditionNode old){super.didUpdateWidget(old);
    if(!identical(old.node,widget.node))n=Map<String,dynamic>.from(_clone(widget.node) as Map);}
  void commit()=>widget.onChanged(Map<String,dynamic>.from(_clone(n) as Map));
  void add(String key){
    if(key=='logical'){
      final children=List<dynamic>.from(n['rules'] is List?n['rules'] as List:const [])
        ..add({'type':'logical','mode':'and','rules':<dynamic>[]});
      n['type']='logical'; n['mode']??='and'; n['rules']=children;
    }else{n[key]=_boolKeys.contains(key)?true:<dynamic>[];}
    commit();
  }
  void childChanged(int i,Map<String,dynamic> value){
    final a=List<dynamic>.from(n['rules'] as List)..[i]=value;n['rules']=a;commit();
  }
  void childRemoved(int i){
    final a=List<dynamic>.from(n['rules'] as List)..removeAt(i);n['rules']=a;commit();
  }
  @override Widget build(BuildContext context){
    final keys=n.keys.where(dnsConditionTypes.contains).toList();
    final children=n['rules'] is List?List<dynamic>.from(n['rules'] as List):<dynamic>[];
    return m.Card(margin:EdgeInsets.only(left:widget.depth==0?0:14,bottom:10),
      child:Padding(padding:const EdgeInsets.all(12),child:Column(
        crossAxisAlignment:CrossAxisAlignment.start,children:[
          if(widget.onRemove!=null) Align(alignment:Alignment.centerRight,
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
              if(children[i] is Map)
                _ConditionNode(key:ValueKey('child-'+i.toString()),
                  node:Map<String,dynamic>.from(children[i] as Map),depth:widget.depth+1,
                  onChanged:(v)=>childChanged(i,v),onRemove:()=>childRemoved(i))
              else m.ListTile(dense:true,title:Text('保留的非对象条件 #'+(i+1).toString()),
                subtitle:Text(jsonEncode(children[i]),maxLines:2,overflow:TextOverflow.ellipsis)),
            _AddCondition(onAdd:add),
          ]else...[
            if(keys.isEmpty)const Text('无可识别条件字段；添加条件不会删除未知字段。'),
            for(final key in keys)_ConditionValue(key:ValueKey(key),keyName:key,value:n[key],
              onKey:(next){final v=n.remove(key);n[next]=v;commit();},
              onValue:(v){n[key]=v;commit();},
              onRemove:(){n.remove(key);commit();}),
            m.SwitchListTile(contentPadding:EdgeInsets.zero,title:const Text('反转此条件'),
              value:n['invert']==true,onChanged:(v){if(v){n['invert']=true;}else{n.remove('invert');}commit();}),
            _AddCondition(onAdd:add),
          ],
        ])));
  }
}
class _AddCondition extends StatefulWidget{
  const _AddCondition({required this.onAdd});final ValueChanged<String> onAdd;
  @override State<_AddCondition> createState()=>_AddConditionState();
}
class _AddConditionState extends State<_AddCondition>{
  String selected='domain_suffix';
  @override Widget build(BuildContext context)=>Row(children:[
    Expanded(child:m.DropdownButtonFormField<String>(initialValue:selected,isExpanded:true,
      decoration:const m.InputDecoration(labelText:'条件类型',isDense:true),
      items:[for(final key in dnsConditionTypes)
        m.DropdownMenuItem(value:key,child:Text(_labels[key]??key))],
      onChanged:(v){if(v!=null)setState(()=>selected=v);})),
    const SizedBox(width:8),
    m.OutlinedButton.icon(onPressed:()=>widget.onAdd(selected),
      icon:const Icon(m.Icons.add,size:18),label:const Text('添加')),
  ]);
}
class _ConditionValue extends StatelessWidget{
  const _ConditionValue({super.key,required this.keyName,required this.value,
    required this.onKey,required this.onValue,required this.onRemove});
  final String keyName;final dynamic value;final ValueChanged<String> onKey;
  final ValueChanged<dynamic> onValue;final VoidCallback onRemove;
  @override Widget build(BuildContext context){
    final isBool=_boolKeys.contains(keyName);
    return Padding(padding:const EdgeInsets.only(bottom:8),child:Column(
      crossAxisAlignment:CrossAxisAlignment.start,children:[
        Row(children:[Expanded(child:m.DropdownButtonFormField<String>(
          initialValue:keyName,isExpanded:true,
          decoration:const m.InputDecoration(labelText:'条件字段',isDense:true),
          items:[for(final key in dnsConditionTypes.where((v)=>v!='logical'))
            m.DropdownMenuItem(value:key,child:Text(_labels[key]??key))],
          onChanged:(v){if(v!=null&&v!=keyName)onKey(v);})),
          m.IconButton(onPressed:onRemove,icon:const Icon(m.Icons.delete_outline))]),
        if(isBool)m.SwitchListTile(contentPadding:EdgeInsets.zero,title:const Text('匹配为真'),
          value:value==true,onChanged:onValue)
        else m.TextFormField(
          key:ValueKey('value-'+keyName+'-'+jsonEncode(value)),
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
