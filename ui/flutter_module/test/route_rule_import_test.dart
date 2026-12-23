import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/route_rule_import.dart';

void main() {
  test('parses Clash, MATCH, shorthand and JSON rules', () {
    final result = parseRouteRuleLines('''
# comments are ignored
DOMAIN-SUFFIX,example.com,proxy
MATCH,DIRECT
port=443,proxy
{"domain":["api.example.com"],"action":"route","outbound":"proxy"}
''');

    expect(result.errors, isEmpty);
    expect(result.rules, hasLength(4));
    expect(result.rules[0], {
      'domain_suffix': ['example.com'],
      'action': 'route',
      'outbound': 'proxy',
    });
    expect(result.rules[1], {'action': 'route', 'outbound': 'direct'});
    expect(result.rules[2], {
      'port': [443],
      'action': 'route',
      'outbound': 'proxy',
    });
    expect(result.rules[3]['domain'], ['api.example.com']);
  });

  test('normalizes transport protocol and validates supported values', () {
    final result = parseRouteRuleLines('''
PROTOCOL,UDP,direct
NETWORK,TCP,proxy
PROTOCOL,not-a-protocol,proxy
NETWORK,quic,proxy
''');

    expect(result.rules, hasLength(2));
    expect(result.rules[0]['network'], ['udp']);
    expect(result.rules[1]['network'], ['tcp']);
    expect(result.errors, hasLength(2));
    expect(result.errors[0], contains('第 3 行'));
    expect(result.errors[1], contains('第 4 行'));
  });

  test('reports unsupported and malformed lines without discarding valid rules', () {
    final result = parseRouteRuleLines('''
DOMAIN,example.com,proxy
GEOIP,CN,proxy
UNKNOWN,value,proxy
port=abc,proxy
{"not":"a rule"}
''');

    expect(result.rules, hasLength(2));
    expect(result.rules.first['domain'], ['example.com']);
    expect(result.rules.last, {'not': 'a rule'});
    expect(result.errors, hasLength(3));
    expect(result.errors.first, contains('改用规则集'));
    expect(result.errors.last, contains('第 4 行'));
  });

  test('does not silently accept malformed targets or boolean values', () {
    final result = parseRouteRuleLines('''
DOMAIN-SUFFIX,example.com
ip_is_private=yes,proxy
port=443, 
''');

    expect(result.rules, isEmpty);
    expect(result.errors, hasLength(3));
  });
}
