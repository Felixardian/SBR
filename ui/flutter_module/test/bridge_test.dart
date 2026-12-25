import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('service controls call the native BoxHost actions', () async {
    const channel = MethodChannel(sbrMethodChannelName);
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      return true;
    });
    try {
      final bridge = SbrBridgeClient(methods: channel);
      await bridge.startService();
      await bridge.stopService();
      expect(calls.map((call) => call.method), ['service.start', 'service.stop']);
    } finally {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    }
  });

  test('theme settings read and update are delegated to the native host', () async {
    const channel = MethodChannel(sbrMethodChannelName);
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      if (call.method == 'theme.snapshot') {
        return {'mode': 'system', 'accentIndex': 0, 'monet': false,
          'pureBlack': true, 'haptic': 1, 'blurEnabled': true,
          'topBarStyle': 'liquid', 'bottomBarStyle': 'liquid',
          'switchStyle': 'liquid'};
      }
      return null;
    });
    try {
      final bridge = SbrBridgeClient(methods: channel);
      final settings = await bridge.getThemeSettings();
      expect(settings['mode'], 'system');
      await bridge.updateThemeSettings({'mode': 'dark', 'accentIndex': 1});
      expect(calls.map((call) => call.method), ['theme.snapshot', 'theme.update']);
      expect(calls.last.arguments, {'values': {'mode': 'dark', 'accentIndex': 1}});
    } finally {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    }
  });

  test('selectOutbound sends the groups.select command to the host', () async {
    const channel = MethodChannel(sbrMethodChannelName);
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      return true;
    });
    try {
      await SbrBridgeClient(methods: channel).selectOutbound('proxy', 'node-b');
      expect(calls, hasLength(1));
      expect(calls.single.method, 'groups.select');
      expect(calls.single.arguments, {'group': 'proxy', 'outbound': 'node-b'});
    } finally {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    }
  });
  test('shared QR and node imports are delegated through versioned host methods', () async {
    const channel = MethodChannel(sbrMethodChannelName);
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(
      channel, (call) async {
        calls.add(call);
        if (call.method == 'profiles.importSharedText') {
          return {'kind': 'nodes', 'text': 'vless://example',
            'nodes': [{'tag': 'node-a', 'type': 'vless'}], 'skipped': 0};
        }
        return {'schemaVersion': 1, 'profiles': {
          'selectedProfileId': 4, 'selectionState': 'valid',
          'profiles': [{'id': 4, 'name': 'Default', 'remote': false,
            'default': true, 'autoUpdate': false, 'interval': 360}],
        }};
      },
    );
    try {
      final bridge = SbrBridgeClient(methods: channel);
      final parsed = await bridge.importSharedText('vless://example');
      expect(parsed['kind'], 'nodes');
      final profiles = await bridge.importNodeLinks(
        profileId: 4, revision: 'rev-1', text: 'vless://example',
      );
      expect(profiles.selectedProfileId, 4);
      expect(calls.map((call) => call.method),
        ['profiles.importSharedText', 'profiles.importNodeLinks']);
      expect(calls.last.arguments, {
        'profileId': 4, 'revision': 'rev-1', 'text': 'vless://example',
      });
    } finally {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    }
  });

  group('SbrHomeSnapshot', () {
    test('parses the native v1 wire shape without losing profile/group data', () {
      final snapshot = SbrHomeSnapshot.fromWire({
        'schemaVersion': 1,
        'sequence': 12,
        'runtimeStatus': 'Started',
        'groups': {
          'isLoading': false,
          'groups': [
            {
              'tag': 'proxy',
              'type': 'selector',
              'displayType': 'Selector',
              'selectable': true,
              'selected': 'node-a',
              'isExpand': true,
              'items': [
                {
                  'tag': 'node-a',
                  'type': 'shadowsocks',
                  'displayType': 'Shadowsocks',
                  'urlTestTime': 1234,
                  'urlTestDelay': 87,
                },
                {
                  'tag': 'node-b',
                  'type': 'trojan',
                  'displayType': 'Trojan',
                  'urlTestTime': 1234,
                  'urlTestDelay': 0,
                }
              ],
            }
          ],
        },
        'profiles': {
          'selectedProfileId': 8,
          'selectionState': 'valid',
          'profiles': [
            {
              'id': 8,
              'name': 'Remote',
              'remote': true,
              'default': false,
              'url': 'https://example.com/profile',
              'autoUpdate': true,
              'interval': 180,
              'subscriptions': [],
            }
          ],
        },
      });

      expect(snapshot.sequence, 12);
      expect(snapshot.runtimeStatus, 'Started');
      expect(snapshot.groups.groups.single.items, hasLength(2));
      expect(snapshot.groups.groups.single.items.first.urlTestDelay, 87);
      expect(snapshot.groups.groups.single.items.last.tag, 'node-b');
      expect(snapshot.groups.groups.single.items.last.displayType, 'Trojan');
      expect(snapshot.profiles.selectedProfileId, 8);
      expect(snapshot.profiles.profiles.single.name, 'Remote');
      expect(snapshot.profiles.profiles.single.isRemote, isTrue);
      expect(snapshot.profiles.profiles.single.isDefault, isFalse);
      expect(snapshot.profiles.profiles.single.autoUpdate, isTrue);
      expect(snapshot.profiles.profiles.single.updateInterval, 180);
      expect(snapshot.profiles.profiles.single.fields['subscriptions'], isEmpty);
    });

    test('rejects an unknown schema version instead of guessing', () {
      expect(
        () => SbrHomeSnapshot.fromWire({
          'schemaVersion': 2,
          'sequence': 1,
          'runtimeStatus': 'Started',
          'groups': {'isLoading': false, 'groups': []},
          'profiles': {
            'selectedProfileId': -1,
            'selectionState': 'none',
            'profiles': [],
          },
        }),
        throwsFormatException,
      );
    });

    test('rejects unknown runtime states', () {
      expect(
        () => SbrHomeSnapshot.fromWire({
          'schemaVersion': 1,
          'sequence': 1,
          'runtimeStatus': 'RunningMaybe',
          'groups': {'isLoading': false, 'groups': []},
          'profiles': {
            'selectedProfileId': -1,
            'selectionState': 'none',
            'profiles': [],
          },
        }),
        throwsFormatException,
      );
    });
  });

  group('SbrProfileDocument', () {
    test('parses raw content, revision and native config statistics', () {
      final document = SbrProfileDocument.fromWire({
        'content': '{"log":{"level":"info"}}',
        'formatted': '{\n  "log": {\n    "level": "info"\n  }\n}',
        'revision': 'rev-123',
        'stats': {
          'groups': 2,
          'outbounds': 8,
          'rules': 12,
          'ruleSets': 3,
          'dnsServers': 2,
          'endpoints': 0,
          'logLevel': 'info',
          'providers': 1,
          'inbounds': 2,
          'dnsRules': 4,
        },
      });

      expect(document.content, contains('"log"'));
      expect(document.revision, 'rev-123');
      expect(document.stats['groups'], 2);
      expect(document.stats['rules'], 12);
      expect(document.stats['providers'], 1);
    });

    test('rejects a document missing its concurrency revision', () {
      expect(
        () => SbrProfileDocument.fromWire({
          'content': '{}',
          'formatted': '{}',
          'stats': {},
        }),
        throwsFormatException,
      );
    });
  });

  group('SbrTrafficSnapshot', () {
    test('parses an available traffic overview', () {
      final snapshot = SbrTrafficSnapshot.fromWire({
        'schemaVersion': 1,
        'period': 'today',
        'available': true,
        'stats': {
          'totalUp': 1024,
          'totalDown': 2048,
          'proxyUp': 512,
          'proxyDown': 1024,
          'directUp': 512,
          'directDown': 1024,
          'buckets': [
            {'label': '00', 'proxy': 100, 'direct': 50},
            {'label': '01', 'proxy': 200, 'direct': 75},
          ],
          'rankings': {
            'APP': [{'name': 'com.example.app', 'up': 10, 'down': 20, 'requests': 2}],
            'HOST': [{'name': 'example.com', 'up': 30, 'down': 40, 'requests': 3}],
            'POLICY': [{'name': 'proxy-a', 'up': 50, 'down': 60, 'requests': 4}],
          },
        },
      }, 'today');

      expect(snapshot.available, isTrue);
      expect(snapshot.totalUp, 1024);
      expect(snapshot.totalDown, 2048);
      expect(snapshot.proxyUp + snapshot.proxyDown, 1536);
      expect(snapshot.directUp + snapshot.directDown, 1536);
      expect(snapshot.buckets.length, 2);
      expect(snapshot.buckets.first.proxy, 100);
      expect(snapshot.ranking('APP').single.name, 'com.example.app');
      expect(snapshot.ranking('HOST').single.requests, 3);
      expect(snapshot.ranking('POLICY').single.down, 60);
    });

    test('represents a missing traffic database without fabricated totals', () {
      final snapshot = SbrTrafficSnapshot.fromWire({
        'schemaVersion': 1,
        'period': 'week',
        'available': false,
        'stats': null,
      }, 'week');

      expect(snapshot.available, isFalse);
      expect(snapshot.stats, isNull);
      expect(snapshot.totalUp, 0);
      expect(snapshot.totalDown, 0);
    });

    test('rejects mismatched periods and malformed availability', () {
      expect(
        () => SbrTrafficSnapshot.fromWire({
          'schemaVersion': 1,
          'period': 'month',
          'available': false,
          'stats': null,
        }, 'today'),
        throwsFormatException,
      );
      expect(
        () => SbrTrafficSnapshot.fromWire({
          'schemaVersion': 1,
          'period': 'today',
          'available': true,
          'stats': null,
        }, 'today'),
        throwsFormatException,
      );
    });
  });

  group('SbrConnectionsSnapshot', () {
    test('parses active connection details and rejects malformed data', () {
      final snapshot = SbrConnectionsSnapshot.fromWire({
        'isLoading': false,
        'connections': [{
          'id': 'conn-1',
          'displayDestination': 'example.com:443',
          'destination': '203.0.113.1:443',
          'network': 'tcp',
          'outbound': 'proxy',
          'rule': 'domain_suffix(example.com)',
          'chain': ['proxy', 'node-a'],
          'createdAt': 123,
          'uploadTotal': 1024,
          'downloadTotal': 2048,
          'packageName': 'com.example.app',
        }],
      });
      expect(snapshot.connections.single.displayDestination, 'example.com:443');
      expect(snapshot.connections.single.chain, ['proxy', 'node-a']);
      expect(snapshot.connections.single.downloadTotal, 2048);
      expect(
        () => SbrConnectionsSnapshot.fromWire({'isLoading': false, 'connections': [{}]}),
        throwsFormatException,
      );
    });
  });

  group('SbrLogsSnapshot', () {
    test('parses bounded log records and optional configured level', () {
      final snapshot = SbrLogsSnapshot.fromWire({
        'defaultLevel': 'Info',
        'logs': [{
          'id': 7,
          'level': 'Warning',
          'message': 'upstream timeout',
          'receivedAt': 456,
        }],
      });
      expect(snapshot.defaultLevel, 'Info');
      expect(snapshot.logs.single.message, 'upstream timeout');
      expect(snapshot.logs.single.receivedAt, 456);
      expect(
        () => SbrLogsSnapshot.fromWire({'defaultLevel': 3, 'logs': []}),
        throwsFormatException,
      );
    });
  });

  group('SbrSequenceGate', () {
    test('discards duplicate and stale events after snapshot', () {
      final gate = SbrSequenceGate()..reset(10);
      final event = SbrBridgeEvent(
        sequence: 10,
        name: 'runtime.status',
        payload: const {},
      );

      expect(gate.accept(event), isFalse);
      expect(
        gate.accept(SbrBridgeEvent(
          sequence: 11,
          name: 'runtime.status',
          payload: const {},
        )),
        isTrue,
      );
      expect(
        gate.accept(SbrBridgeEvent(
          sequence: 9,
          name: 'groups.snapshot',
          payload: const {},
        )),
        isFalse,
      );
      expect(gate.lastSequence, 11);
    });
  });

  group('SbrProvidersSnapshot', () {
    test('parses provider identity, runtime nodes, options and groups', () {
      final snapshot = SbrProvidersSnapshot.fromWire({
        'schemaVersion': 1,
        'providers': {
          'providers': [{
            'tag': 'remote-a', 'type': 'remote', 'name': 'Remote A',
            'url': 'https://example.com/sub', 'sourceId': 'source-1',
            'autoUpdate': true, 'interval': 360, 'canUpdate': true,
            'running': true, 'nodeCount': 2, 'updatedAt': 1234,
            'groups': ['proxy'], 'nodes': [{'tag': 'node-a', 'type': 'vless'}],
            'options': {'prefix': 'remote-a', 'path': 'providers/a.json'},
          }],
          'groups': [{'tag': 'proxy', 'type': 'selector', 'providers': ['remote-a']}],
        },
        'subscriptions': [{'id': 'source-1', 'name': 'Remote A'}],
      });
      expect(snapshot.providers.single.tag, 'remote-a');
      expect(snapshot.providers.single.nodeCount, 2);
      expect(snapshot.providers.single.nodes.single['tag'], 'node-a');
      expect(snapshot.providers.single.options['path'], 'providers/a.json');
      expect(snapshot.groups.single['tag'], 'proxy');
      expect(snapshot.subscriptions.single['id'], 'source-1');
    });

    test('rejects malformed provider payloads', () {
      expect(
        () => SbrProvidersSnapshot.fromWire({'schemaVersion': 1, 'providers': []}),
        throwsFormatException,
      );
    });
  });

  test('provider, rule-set and file-import methods use narrow host operations', () async {
    const channel = MethodChannel(sbrMethodChannelName);
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      if (call.method == 'providers.update') {
        return {
          'schemaVersion': 1,
          'providers': {'providers': [], 'groups': []},
        };
      }
      return {
        'schemaVersion': 1,
        'imported': false,
        'profiles': {
          'selectedProfileId': 4,
          'selectionState': 'valid',
          'profiles': [{
            'id': 4, 'name': 'Default', 'remote': false,
            'default': true, 'autoUpdate': false, 'interval': 360,
          }],
        },
      };
    });
    try {
      final bridge = SbrBridgeClient(methods: channel);
      await bridge.importProvider({
        'profileId': 4, 'revision': 'rev', 'name': 'Remote',
        'url': 'https://example.com/sub', 'nodesOnly': true,
      });
      await bridge.deleteProvider(profileId: 4, revision: 'rev', tag: 'remote-a');
      final updated = await bridge.updateProvider(profileId: 4, tag: 'remote-a');
      await bridge.updateRuleSet(profileId: 4, revision: 'rev', tag: 'geoip');
      final fileImport = await bridge.importProfileFile();
      expect(fileImport['imported'], isFalse);
      expect(updated.providers, isEmpty);
      expect(calls.map((call) => call.method), [
        'providers.import', 'providers.delete', 'providers.update',
        'rulesets.update', 'profiles.importFile',
      ]);
      expect(calls[0].arguments['revision'], 'rev');
      expect(calls[1].arguments, {
        'profileId': 4, 'revision': 'rev', 'tag': 'remote-a',
      });
      expect(calls[2].arguments, {'profileId': 4, 'tag': 'remote-a'});
      expect(calls[3].arguments['tag'], 'geoip');
    } finally {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    }
  });

  test('logs clear uses the explicit host action', () async {
    const channel = MethodChannel(sbrMethodChannelName);
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      return true;
    });
    try {
      await SbrBridgeClient(methods: channel).clearLogs();
      expect(calls.map((call) => call.method), ['logs.clear']);
    } finally {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    }
  });

  test('rule metadata and local rule actions use explicit bridge methods', () async {
    const channel=MethodChannel(sbrMethodChannelName);
    final calls=<MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel,(call) async {
      calls.add(call);
      switch(call.method) {
        case 'rules.metadata':
          return {'schemaVersion':1,'kind':'route','active':[{'rawIndex':0,'remark':'main'}],
            'disabled':[{'disabledIndex':0,'rawIndex':2,'remark':'off','ruleJson':'{"action":"reject"}'}]};
        case 'rules.setEnabled':
          return {'schemaVersion':1,'profiles':{
            'selectedProfileId':4,'selectionState':'valid',
            'profiles':[{'id':4,'name':'Default','remote':false,'default':true,'autoUpdate':false,'interval':360}],
          },'metadata':{'kind':'route','active':[],'disabled':[]}};
        case 'rules.saveRemark':
          return true;
        case 'rules.deleteDisabled':
          return {'kind':'route','disabled':[]};
        default:
          throw MissingPluginException(call.method);
      }
    });
    try {
      final bridge=SbrBridgeClient(methods:channel);
      final metadata=await bridge.getRuleMetadata(id:4,kind:'route');
      expect((metadata['active'] as List).single['remark'],'main');
      await bridge.setRuleEnabled(
        id:4,revision:'rev-1',kind:'route',enabled:false,
        rawIndex:0,ruleJson:'{"action":"route","outbound":"direct"}',remark:'disabled',
      );
      await bridge.saveRuleRemark(kind:'route',ruleJson:'{"action":"route"}',remark:'local note');
      await bridge.deleteDisabledRule(
        kind:'route',disabledIndex:0,ruleJson:'{"action":"reject"}',
      );
      expect(calls.map((call)=>call.method),[
        'rules.metadata','rules.setEnabled','rules.saveRemark','rules.deleteDisabled',
      ]);
      expect(calls[1].arguments['revision'],'rev-1');
      expect(calls[1].arguments['rawIndex'],0);
      expect(calls[1].arguments['enabled'],false);
      expect(calls[2].arguments['remark'],'local note');
      expect(calls[3].arguments['disabledIndex'],0);
    } finally {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel,null);
    }
  });


  test('remaining utility actions use the versioned native host methods', () async {
    const channel = MethodChannel(sbrMethodChannelName);
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'profiles.exportFile':
          return {'schemaVersion': 1, 'exported': true};
        case 'remote.snapshot':
        case 'remote.save':
        case 'remote.delete':
        case 'remote.restore':
        case 'remote.connect':
        case 'remote.disconnect':
          return {
            'schemaVersion': 1, 'servers': [], 'activeId': 0,
            'connected': false, 'startedAt': 0,
          };
        case 'remote.start':
        case 'remote.stop':
        case 'tailscale.stop':
        case 'tailscale.openAuthUrl':
          return true;
        case 'stun.snapshot':
        case 'stun.update':
        case 'stun.start':
        case 'stun.cancel':
          return {
            'schemaVersion': 1, 'phase': -1, 'externalAddr': '',
            'latencyMs': 0, 'natMapping': 0, 'natFiltering': 0,
            'natTypeSupported': false, 'isRunning': false,
            'server': 'stun.example:3478', 'selectedOutbound': '',
            'natMappingText': '-', 'natFilteringText': '-',
          };
        case 'diagnostics.execute':
          return 'diagnostic output';
        case 'tailscale.snapshot':
        case 'tailscale.update':
          return {
            'schemaVersion': 1, 'profileId': 4, 'revision': 'rev-2',
            'enabled': false, 'endpointJson': null, 'hasAuthKey': false,
            'extraEndpointCount': 0,
          };
        case 'tailscale.start':
          return {'schemaVersion': 1, 'isSubscribed': true, 'hasUpdate': false,
            'supportsReauthenticate': false, 'endpoints': []};
        case 'warp.snapshot':
          return {'schemaVersion': 1, 'pending': null};
        case 'warp.register':
          return {'schemaVersion': 1, 'registration': {'tag': 'warp-a'}};
        case 'about.snapshot':
          return {'schemaVersion': 1, 'appVersion': '1.0', 'coreVersion': 'sing-box',
            'ui': 'Flutter + Prism UI', 'repository': 'https://github.com/Felixardian/SBR'};
        default:
          throw MissingPluginException(call.method);
      }
    });
    try {
      final bridge = SbrBridgeClient(methods: channel);
      final exported = await bridge.exportProfileFile(profileId: 4, fileName: 'profile.json');
      expect(exported['exported'], isTrue);

      final remote = await bridge.getRemoteSnapshot();
      expect(remote['connected'], isFalse);
      await bridge.startRemote();
      await bridge.saveRemoteServer({'name': 'Home', 'url': '127.0.0.1:9090', 'secret': 'secret'});
      await bridge.connectRemoteServer(7);
      await bridge.disconnectRemoteServer();
      final deleted = await bridge.deleteRemoteServer(7);
      expect(deleted['connected'], isFalse);
      await bridge.restoreRemoteServer('undo-token');
      await bridge.stopRemote();

      final stun = await bridge.getStunSnapshot();
      expect(stun['server'], 'stun.example:3478');
      await bridge.updateStun(server: 'stun.example:3478', outbound: 'proxy');
      await bridge.startStunTest();
      await bridge.cancelStunTest();
      expect(await bridge.executeDiagnostic('routeMatch', target: 'example.com'), 'diagnostic output');

      final tailscale = await bridge.getTailscaleConfig(4);
      expect(tailscale['profileId'], 4);
      final updated = await bridge.updateTailscaleConfig(
        profileId: 4, revision: 'rev-1', enabled: true,
      );
      expect(updated['revision'], 'rev-2');
      expect((await bridge.startTailscaleStatus())['isSubscribed'], isTrue);
      await bridge.stopTailscaleStatus();
      await bridge.openTailscaleAuthUrl('https://login.tailscale.com/a/123');

      expect((await bridge.getWarpSnapshot())['pending'], isNull);
      final registration = await bridge.registerWarp(
        profileId: 4, revision: 'rev-1', name: 'warp-a', transport: 'http2',
      );
      expect((registration['registration'] as Map)['tag'], 'warp-a');
      expect((await bridge.getAboutSnapshot())['ui'], 'Flutter + Prism UI');

      expect(calls.map((call) => call.method), [
        'profiles.exportFile',
        'remote.snapshot', 'remote.start', 'remote.save', 'remote.connect',
        'remote.disconnect', 'remote.delete', 'remote.restore', 'remote.stop',
        'stun.snapshot', 'stun.update', 'stun.start', 'stun.cancel', 'diagnostics.execute',
        'tailscale.snapshot', 'tailscale.update', 'tailscale.start', 'tailscale.stop', 'tailscale.openAuthUrl',
        'warp.snapshot', 'warp.register', 'about.snapshot',
      ]);
      expect(calls.first.arguments, {'profileId': 4, 'fileName': 'profile.json'});
      expect(calls[3].arguments, {'name': 'Home', 'url': '127.0.0.1:9090', 'secret': 'secret'});
      expect(calls[14].arguments, {'profileId': 4});
      expect(calls[15].arguments, {
        'profileId': 4, 'revision': 'rev-1', 'enabled': true,
      });
      expect(calls[18].arguments['url'], 'https://login.tailscale.com/a/123');
      expect(calls[20].arguments['transport'], 'http2');
    } finally {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    }
  });

  test('utility bridge rejects unsupported WARP transports and malformed event names', () {
    const channel = MethodChannel(sbrMethodChannelName);
    final bridge = SbrBridgeClient(methods: channel);
    expect(
      () => bridge.registerWarp(profileId: 4, revision: 'rev', name: 'warp', transport: 'udp'),
      throwsArgumentError,
    );
    expect(
      () => SbrBridgeEvent.fromWire({
        'schemaVersion': 1, 'sequence': 1, 'event': 'unknown.utility',
        'payload': <String, Object?>{},
      }),
      throwsFormatException,
    );
    for (final name in ['remote.snapshot', 'stun.snapshot', 'tailscale.snapshot', 'global.error']) {
      final event = SbrBridgeEvent.fromWire({
        'schemaVersion': 1, 'sequence': 2, 'event': name,
        'payload': <String, Object?>{'schemaVersion': 1},
      });
      expect(event.name, name);
    }
  });

}
