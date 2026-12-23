import 'dart:convert';

class RouteRuleImportResult {
  const RouteRuleImportResult({required this.rules, required this.errors});
  final List<Map<String, dynamic>> rules;
  final List<String> errors;
}

const _ruleConditionKeys = {
  'inbound', 'ip_version', 'network', 'auth_user', 'protocol', 'client',
  'domain', 'domain_suffix', 'domain_keyword', 'domain_regex',
  'source_ip_cidr', 'source_ip_is_private', 'ip_cidr', 'ip_is_private',
  'source_port', 'source_port_range', 'port', 'port_range',
  'process_name', 'process_path', 'package_name', 'package_name_regex',
  'clash_mode', 'network_type', 'network_is_expensive', 'wifi_ssid',
  'wifi_bssid', 'preferred_by', 'rule_set', 'invert',
};

const _clashRuleTypes = {
  'DOMAIN': 'domain',
  'DOMAIN-SUFFIX': 'domain_suffix',
  'DOMAIN-KEYWORD': 'domain_keyword',
  'DOMAIN-REGEX': 'domain_regex',
  'IP-CIDR': 'ip_cidr',
  'IP-CIDR6': 'ip_cidr',
  'SRC-IP-CIDR': 'source_ip_cidr',
  'DST-PORT': 'port',
  'SRC-PORT': 'source_port',
  'PROCESS-NAME': 'process_name',
  'PACKAGE-NAME': 'package_name',
  'RULE-SET': 'rule_set',
  'NETWORK': 'network',
  'PROTOCOL': 'protocol',
  'INBOUND': 'inbound',
  'CLASH-MODE': 'clash_mode',
  'AUTH-USER': 'auth_user',
};

Object _ruleValue(String key, String value) {
  if (key == 'port' || key == 'source_port') {
    final values = value.split(RegExp(r'[/,]'))
        .map((part) => int.tryParse(part.trim()))
        .whereType<int>().toList();
    if (values.isEmpty) throw const FormatException('端口条件必须包含数字');
    return values;
  }
  if (key == 'ip_version') return int.tryParse(value) ?? 4;
  if (key == 'ip_is_private' || key == 'source_ip_is_private' ||
      key == 'network_is_expensive') {
    if (value.toLowerCase() == 'true') return true;
    if (value.toLowerCase() == 'false') return false;
    throw const FormatException('布尔条件值必须是 true 或 false');
  }
  return [value];
}

Map<String, dynamic> _withTarget(Map<String, dynamic> rule, String target) {
  final normalized = target.trim();
  if (normalized.isEmpty) throw const FormatException('缺少规则目标');
  if (normalized.toUpperCase() == 'DIRECT') {
    return {...rule, 'action': 'route', 'outbound': 'direct'};
  }
  if (normalized.toUpperCase() == 'REJECT' ||
      normalized.toUpperCase() == 'BLOCK') {
    return {...rule, 'action': 'reject'}..remove('outbound');
  }
  return {...rule, 'action': 'route', 'outbound': normalized};
}

/// Parse newline-separated JSON, Clash-style, and key=value,target rules.
/// Unrecognized lines are reported with their original 1-based line number;
/// valid lines remain importable without silently dropping the errors.
RouteRuleImportResult parseRouteRuleLines(String input) {
  final rules = <Map<String, dynamic>>[];
  final errors = <String>[];
  final lines = input.split(RegExp(r'\r?\n'));
  for (var index = 0; index < lines.length; index++) {
    final line = lines[index].trim();
    if (line.isEmpty || line.startsWith('#') || line.startsWith('//')) continue;
    try {
      if (line.startsWith('{')) {
        final value = jsonDecode(line);
        if (value is! Map<String, dynamic>) {
          throw const FormatException('JSON 规则必须是对象');
        }
        rules.add(value);
        continue;
      }
      if (line.toUpperCase().startsWith('MATCH')) {
        final target = line.contains(',') ? line.substring(line.indexOf(',') + 1).trim() : '';
        rules.add(_withTarget({}, target));
        continue;
      }
      if (line.contains('=') && !line.substringBeforeEquals().contains(',')) {
        final key = line.substring(0, line.indexOf('=')).trim();
        final rest = line.substring(line.indexOf('=') + 1);
        final comma = rest.lastIndexOf(',');
        if (comma < 0) throw const FormatException('格式应为 条件=值,目标');
        final value = rest.substring(0, comma).trim();
        final target = rest.substring(comma + 1).trim();
        if (!_ruleConditionKeys.contains(key) || value.isEmpty) {
          throw const FormatException('未知条件或条件值为空');
        }
        rules.add(_withTarget({key: _ruleValue(key, value)}, target));
        continue;
      }
      final comma = line.indexOf(',');
      if (comma < 0) throw const FormatException('格式应为 类型,值,目标');
      final type = line.substring(0, comma).trim().toUpperCase();
      final key = _clashRuleTypes[type];
      if (key == null) {
        throw FormatException(type == 'GEOIP' || type == 'GEOSITE' || type == 'SRC-GEOIP'
            ? '$type 不支持，请改用规则集'
            : '未知规则类型 $type');
      }
      final rest = line.substring(comma + 1);
      final lastComma = rest.lastIndexOf(',');
      if (lastComma < 0) throw const FormatException('格式应为 类型,值,目标');
      final value = rest.substring(0, lastComma).trim();
      final target = rest.substring(lastComma + 1).trim();
      if (value.isEmpty) throw const FormatException('条件值不能为空');
      var conditionKey = key;
      var normalized = value;
      if (type == 'PROTOCOL') {
        final lowered = value.toLowerCase();
        if ({'tcp', 'udp', 'icmp'}.contains(lowered)) {
          conditionKey = 'network';
        } else if (!{
          'tls', 'http', 'quic', 'dns', 'stun', 'bittorrent',
          'dtls', 'ssh', 'rdp', 'ntp',
        }.contains(lowered)) {
          throw FormatException('PROTOCOL 的值「$value」无效');
        }
        normalized = lowered;
      }
      if (type == 'NETWORK') {
        normalized = value.toLowerCase();
        if (!{'tcp', 'udp', 'icmp'}.contains(normalized)) {
          throw FormatException('NETWORK 的值「$value」无效');
        }
      }
      rules.add(_withTarget({conditionKey: _ruleValue(conditionKey, normalized)}, target));
    } catch (error) {
      errors.add('第 ${index + 1} 行：${error.toString().replaceFirst('FormatException: ', '')}');
    }
  }
  return RouteRuleImportResult(
    rules: List.unmodifiable(rules),
    errors: List.unmodifiable(errors),
  );
}

extension on String {
  String substringBeforeEquals() => substring(0, indexOf('='));
}
