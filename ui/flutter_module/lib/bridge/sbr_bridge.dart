import 'dart:convert';

import 'package:flutter/services.dart';

const int sbrBridgeSchemaVersion = 1;
const String sbrMethodChannelName = 'sbr/host.v1';
const String sbrEventChannelName = 'sbr/events.v1';

typedef WireMap = Map<String, Object?>;

WireMap _wireMap(Object? value, String field) {
  if (value is! Map) {
    throw FormatException('Expected map for $field');
  }
  return value.map((key, value) => MapEntry(key.toString(), value));
}

int _integer(Object? value, String field) {
  if (value is int) return value;
  throw FormatException('Expected integer for $field');
}

String _string(Object? value, String field) {
  if (value is String) return value;
  throw FormatException('Expected string for $field');
}

class SbrProfileSummary {
  const SbrProfileSummary(this.fields);

  final WireMap fields;

  factory SbrProfileSummary.fromWire(Object? value) {
    final fields = _wireMap(value, 'profile');
    _integer(fields['id'], 'profile.id');
    _string(fields['name'], 'profile.name');
    return SbrProfileSummary(Map.unmodifiable(fields));
  }

  int get id => _integer(fields['id'], 'profile.id');
  String get name => _string(fields['name'], 'profile.name');
  bool get isRemote => fields['remote'] == true;
  bool get isDefault => fields['default'] == true;
  bool get autoUpdate => fields['autoUpdate'] == true;
  int get updateInterval => _integer(fields['interval'], 'profile.interval');
  int get updatedAt => fields['updatedAt'] is int ? fields['updatedAt'] as int : 0;
}

class SbrGroupItem {
  const SbrGroupItem({
    required this.tag,
    required this.type,
    required this.displayType,
    required this.urlTestTime,
    required this.urlTestDelay,
  });

  final String tag;
  final String type;
  final String displayType;
  final int urlTestTime;
  final int urlTestDelay;

  factory SbrGroupItem.fromWire(Object? value) {
    final map = _wireMap(value, 'group item');
    return SbrGroupItem(
      tag: _string(map['tag'], 'item.tag'),
      type: _string(map['type'], 'item.type'),
      displayType: _string(map['displayType'], 'item.displayType'),
      urlTestTime: _integer(map['urlTestTime'], 'item.urlTestTime'),
      urlTestDelay: _integer(map['urlTestDelay'], 'item.urlTestDelay'),
    );
  }
}

class SbrProxyGroup {
  const SbrProxyGroup({
    required this.tag,
    required this.type,
    required this.displayType,
    required this.selectable,
    required this.selected,
    required this.isExpand,
    required this.items,
  });

  final String tag;
  final String type;
  final String displayType;
  final bool selectable;
  final String selected;
  final bool isExpand;
  final List<SbrGroupItem> items;

  factory SbrProxyGroup.fromWire(Object? value) {
    final map = _wireMap(value, 'group');
    final rawItems = map['items'];
    if (rawItems is! List) {
      throw const FormatException('Expected list for group.items');
    }
    if (map['selectable'] is! bool || map['isExpand'] is! bool) {
      throw const FormatException('Invalid group boolean fields');
    }
    return SbrProxyGroup(
      tag: _string(map['tag'], 'group.tag'),
      type: _string(map['type'], 'group.type'),
      displayType: _string(map['displayType'], 'group.displayType'),
      selectable: map['selectable'] as bool,
      selected: _string(map['selected'], 'group.selected'),
      isExpand: map['isExpand'] as bool,
      items: List.unmodifiable(rawItems.map(SbrGroupItem.fromWire)),
    );
  }
}

class SbrGroupsSnapshot {
  const SbrGroupsSnapshot({required this.isLoading, required this.groups});

  final bool isLoading;
  final List<SbrProxyGroup> groups;

  factory SbrGroupsSnapshot.fromWire(Object? value) {
    final map = _wireMap(value, 'groups snapshot');
    final rawGroups = map['groups'];
    if (map['isLoading'] is! bool || rawGroups is! List) {
      throw const FormatException('Invalid groups snapshot');
    }
    return SbrGroupsSnapshot(
      isLoading: map['isLoading'] as bool,
      groups: List.unmodifiable(rawGroups.map(SbrProxyGroup.fromWire)),
    );
  }
}

class SbrProfilesSnapshot {
  const SbrProfilesSnapshot({
    required this.selectedProfileId,
    required this.selectionState,
    required this.profiles,
  });

  final int selectedProfileId;
  final String selectionState;
  final List<SbrProfileSummary> profiles;

  factory SbrProfilesSnapshot.fromWire(Object? value) {
    final map = _wireMap(value, 'profiles snapshot');
    final rawProfiles = map['profiles'];
    if (rawProfiles is! List) {
      throw const FormatException('Expected list for profiles');
    }
    final selectionState = _string(map['selectionState'], 'selectionState');
    if (!const {'none', 'valid', 'missing'}.contains(selectionState)) {
      throw FormatException('Unknown selectionState: $selectionState');
    }
    return SbrProfilesSnapshot(
      selectedProfileId: _integer(map['selectedProfileId'], 'selectedProfileId'),
      selectionState: selectionState,
      profiles: List.unmodifiable(rawProfiles.map(SbrProfileSummary.fromWire)),
    );
  }
}

class SbrProviderSummary {
  const SbrProviderSummary(this.fields);
  final WireMap fields;
  String get tag => _string(fields['tag'], 'provider.tag');
  String get type => _string(fields['type'], 'provider.type');
  String get name => _string(fields['name'], 'provider.name');
  String get url => _string(fields['url'], 'provider.url');
  String get sourceId => fields['sourceId'] is String ? fields['sourceId'] as String : '';
  bool get autoUpdate => fields['autoUpdate'] == true;
  int get interval => fields['interval'] is int ? fields['interval'] as int : 360;
  bool get canUpdate => fields['canUpdate'] == true;
  bool get running => fields['running'] == true;
  int get nodeCount => fields['nodeCount'] is int ? fields['nodeCount'] as int : -1;
  List<String> get groups => (fields['groups'] as List? ?? const []).whereType<String>().toList(growable: false);
  List<WireMap> get nodes => (fields['nodes'] as List? ?? const [])
      .whereType<Map>().map((item) => _wireMap(item, 'provider.node')).toList(growable: false);
  WireMap get options => fields['options'] is Map
      ? Map<String, Object?>.unmodifiable(_wireMap(fields['options'], 'provider.options'))
      : const {};
  int get updatedAt => fields['updatedAt'] is int ? fields['updatedAt'] as int : 0;
  int get upload => fields['upload'] is int ? fields['upload'] as int : 0;
  int get download => fields['download'] is int ? fields['download'] as int : 0;
  int get total => fields['total'] is int ? fields['total'] as int : 0;
  int get expire => fields['expire'] is int ? fields['expire'] as int : 0;
}

class SbrProvidersSnapshot {
  const SbrProvidersSnapshot({required this.providers, required this.groups, required this.subscriptions});
  final List<SbrProviderSummary> providers;
  final List<WireMap> groups;
  final List<WireMap> subscriptions;

  factory SbrProvidersSnapshot.fromWire(Object? value) {
    final map = _wireMap(value, 'providers response');
    _checkSchema(map);
    final providerData = _wireMap(map['providers'], 'providers');
    final rawProviders = providerData['providers'];
    final rawGroups = providerData['groups'];
    final rawSubscriptions = map['subscriptions'] ?? const [];
    if (rawProviders is! List || rawGroups is! List || rawSubscriptions is! List) {
      throw const FormatException('Invalid providers snapshot');
    }
    return SbrProvidersSnapshot(
      providers: List.unmodifiable(rawProviders.map((item) =>
          SbrProviderSummary(Map<String, Object?>.unmodifiable(_wireMap(item, 'provider'))))),
      groups: List.unmodifiable(rawGroups.map((item) =>
          Map<String, Object?>.unmodifiable(_wireMap(item, 'provider group')))),
      subscriptions: List.unmodifiable(rawSubscriptions.map((item) =>
          Map<String, Object?>.unmodifiable(_wireMap(item, 'subscription')))),
    );
  }
}

class SbrProfileDocument {
  const SbrProfileDocument({
    required this.content,
    required this.formatted,
    required this.revision,
    required this.stats,
  });

  final String content;
  final String formatted;
  final String revision;
  final WireMap stats;

  factory SbrProfileDocument.fromWire(Object? value) {
    final map = _wireMap(value, 'profile document');
    final stats = _wireMap(map['stats'], 'profile stats');
    return SbrProfileDocument(
      content: _string(map['content'], 'profile.content'),
      formatted: _string(map['formatted'], 'profile.formatted'),
      revision: _string(map['revision'], 'profile.revision'),
      stats: Map.unmodifiable(stats),
    );
  }
}

class SbrHomeSnapshot {
  const SbrHomeSnapshot({
    required this.sequence,
    required this.runtimeStatus,
    required this.groups,
    required this.profiles,
    this.startedAtSeconds = 0,
    this.networkType = '',
  });

  final int sequence;
  final String runtimeStatus;
  final SbrGroupsSnapshot groups;
  final SbrProfilesSnapshot profiles;

  /// Unix seconds the service started (0 when not running).
  final int startedAtSeconds;

  /// Underlying transport: wifi / cellular / ethernet / other / none.
  final String networkType;

  SbrHomeSnapshot copyWith({
    int? sequence,
    String? runtimeStatus,
    SbrGroupsSnapshot? groups,
    SbrProfilesSnapshot? profiles,
    int? startedAtSeconds,
    String? networkType,
  }) =>
      SbrHomeSnapshot(
        sequence: sequence ?? this.sequence,
        runtimeStatus: runtimeStatus ?? this.runtimeStatus,
        groups: groups ?? this.groups,
        profiles: profiles ?? this.profiles,
        startedAtSeconds: startedAtSeconds ?? this.startedAtSeconds,
        networkType: networkType ?? this.networkType,
      );

  factory SbrHomeSnapshot.fromWire(Object? value) {
    final map = _wireMap(value, 'home snapshot');
    _checkSchema(map);
    final status = _string(map['runtimeStatus'], 'runtimeStatus');
    if (!const {'Stopped', 'Starting', 'Started', 'Stopping'}.contains(status)) {
      throw FormatException('Unknown runtime status: $status');
    }
    return SbrHomeSnapshot(
      sequence: _integer(map['sequence'], 'sequence'),
      runtimeStatus: status,
      groups: SbrGroupsSnapshot.fromWire(map['groups']),
      profiles: SbrProfilesSnapshot.fromWire(map['profiles']),
      startedAtSeconds: map['startedAtSeconds'] is int
          ? map['startedAtSeconds'] as int
          : 0,
      networkType: map['networkType'] is String
          ? map['networkType'] as String
          : '',
    );
  }
}

class SbrTrafficSnapshot {
  const SbrTrafficSnapshot({
    required this.period,
    required this.available,
    required this.stats,
  });

  final String period;
  final bool available;
  final WireMap? stats;

  int get totalUp => _trafficInteger(stats?['totalUp'], 'totalUp');
  int get totalDown => _trafficInteger(stats?['totalDown'], 'totalDown');
  int get proxyUp => _trafficInteger(stats?['proxyUp'], 'proxyUp');
  int get proxyDown => _trafficInteger(stats?['proxyDown'], 'proxyDown');
  int get directUp => _trafficInteger(stats?['directUp'], 'directUp');
  int get directDown => _trafficInteger(stats?['directDown'], 'directDown');

  List<SbrTrafficBucket> get buckets {
    final raw = stats?['buckets'];
    if (raw == null) return const [];
    if (raw is! List) throw const FormatException('Invalid traffic buckets');
    return List.unmodifiable(raw.map(SbrTrafficBucket.fromWire));
  }

  List<SbrTrafficRankRow> ranking(String category) {
    final raw = stats?['rankings'];
    if (raw == null) return const [];
    if (raw is! Map) throw const FormatException('Invalid traffic rankings');
    final rows = raw[category];
    if (rows == null) return const [];
    if (rows is! List) throw FormatException('Invalid traffic ranking: $category');
    return List.unmodifiable(rows.map(SbrTrafficRankRow.fromWire));
  }

  factory SbrTrafficSnapshot.fromWire(Object? value, String expectedPeriod) {
    final map = _wireMap(value, 'traffic snapshot');
    _checkSchema(map);
    final period = _string(map['period'], 'traffic.period');
    if (period != expectedPeriod) {
      throw FormatException('Unexpected traffic period: $period');
    }
    if (map['available'] is! bool) {
      throw const FormatException('Invalid traffic availability');
    }
    final available = map['available'] as bool;
    final rawStats = map['stats'];
    if (available && rawStats is! Map) {
      throw const FormatException('Expected traffic stats when available');
    }
    if (!available && rawStats != null) {
      throw const FormatException('Unavailable traffic snapshot must not contain stats');
    }
    return SbrTrafficSnapshot(
      period: period,
      available: available,
      stats: available ? Map<String, Object?>.unmodifiable(_wireMap(rawStats, 'traffic.stats')) : null,
    );
  }
}

class SbrTrafficBucket {
  const SbrTrafficBucket({required this.label, required this.proxy, required this.direct});
  final String label;
  final int proxy;
  final int direct;
  factory SbrTrafficBucket.fromWire(Object? value) {
    final map = _wireMap(value, 'traffic bucket');
    return SbrTrafficBucket(
      label: _string(map['label'], 'traffic.bucket.label'),
      proxy: _trafficInteger(map['proxy'], 'bucket.proxy'),
      direct: _trafficInteger(map['direct'], 'bucket.direct'),
    );
  }
}

class SbrTrafficRankRow {
  const SbrTrafficRankRow({required this.name, required this.up, required this.down, required this.requests});
  final String name;
  final int up;
  final int down;
  final int requests;
  factory SbrTrafficRankRow.fromWire(Object? value) {
    final map = _wireMap(value, 'traffic ranking');
    return SbrTrafficRankRow(
      name: _string(map['name'], 'traffic.ranking.name'),
      up: _trafficInteger(map['up'], 'ranking.up'),
      down: _trafficInteger(map['down'], 'ranking.down'),
      requests: _trafficInteger(map['requests'], 'ranking.requests'),
    );
  }
}

int _trafficInteger(Object? value, String field) {
  if (value is int) return value;
  if (value is num && value >= 0 && value <= 0x7fffffffffffffff) {
    return value.toInt();
  }
  if (value == null) return 0;
  throw FormatException('Expected non-negative integer for traffic.$field');
}

class SbrConnectionSummary {
  const SbrConnectionSummary({
    required this.id,
    required this.displayDestination,
    required this.destination,
    required this.network,
    required this.outbound,
    required this.rule,
    required this.chain,
    required this.createdAt,
    required this.uploadTotal,
    required this.downloadTotal,
    required this.packageName,
  });

  final String id;
  final String displayDestination;
  final String destination;
  final String network;
  final String outbound;
  final String rule;
  final List<String> chain;
  final int createdAt;
  final int uploadTotal;
  final int downloadTotal;
  final String packageName;

  factory SbrConnectionSummary.fromWire(Object? value) {
    final map = _wireMap(value, 'connection');
    final rawChain = map['chain'];
    if (rawChain is! List || rawChain.any((item) => item is! String)) {
      throw const FormatException('Invalid connection chain');
    }
    return SbrConnectionSummary(
      id: _string(map['id'], 'connection.id'),
      displayDestination: _string(map['displayDestination'], 'connection.displayDestination'),
      destination: _string(map['destination'], 'connection.destination'),
      network: _string(map['network'], 'connection.network'),
      outbound: _string(map['outbound'], 'connection.outbound'),
      rule: _string(map['rule'], 'connection.rule'),
      chain: List.unmodifiable(rawChain.cast<String>()),
      createdAt: _integer(map['createdAt'], 'connection.createdAt'),
      uploadTotal: _integer(map['uploadTotal'], 'connection.uploadTotal'),
      downloadTotal: _integer(map['downloadTotal'], 'connection.downloadTotal'),
      packageName: _string(map['packageName'], 'connection.packageName'),
    );
  }
}

class SbrConnectionsSnapshot {
  const SbrConnectionsSnapshot({required this.isLoading, required this.connections});

  final bool isLoading;
  final List<SbrConnectionSummary> connections;

  factory SbrConnectionsSnapshot.fromWire(Object? value) {
    final map = _wireMap(value, 'connections snapshot');
    final raw = map['connections'];
    if (map['isLoading'] is! bool || raw is! List) {
      throw const FormatException('Invalid connections snapshot');
    }
    return SbrConnectionsSnapshot(
      isLoading: map['isLoading'] as bool,
      connections: List.unmodifiable(raw.map(SbrConnectionSummary.fromWire)),
    );
  }
}

class SbrLogSummary {
  const SbrLogSummary({
    required this.id,
    required this.level,
    required this.message,
    required this.receivedAt,
  });

  final int id;
  final String level;
  final String message;
  final int receivedAt;

  factory SbrLogSummary.fromWire(Object? value) {
    final map = _wireMap(value, 'log');
    return SbrLogSummary(
      id: _integer(map['id'], 'log.id'),
      level: _string(map['level'], 'log.level'),
      message: _string(map['message'], 'log.message'),
      receivedAt: _integer(map['receivedAt'], 'log.receivedAt'),
    );
  }
}

class SbrLogsSnapshot {
  const SbrLogsSnapshot({required this.defaultLevel, required this.logs});

  final String? defaultLevel;
  final List<SbrLogSummary> logs;

  factory SbrLogsSnapshot.fromWire(Object? value) {
    final map = _wireMap(value, 'logs snapshot');
    final raw = map['logs'];
    final level = map['defaultLevel'];
    if (raw is! List || (level != null && level is! String)) {
      throw const FormatException('Invalid logs snapshot');
    }
    return SbrLogsSnapshot(
      defaultLevel: level as String?,
      logs: List.unmodifiable(raw.map(SbrLogSummary.fromWire)),
    );
  }
}

/// One exit-IP row (domestic or foreign, resolved by routing rules on
/// the host). A null row in [SbrExitSnapshot] means every endpoint for
/// that side failed; the UI shows 查询失败 and offers tap-to-retry.
class SbrExitInfo {
  const SbrExitInfo({
    required this.ip,
    required this.country,
    required this.city,
    required this.org,
    required this.flagEmoji,
    required this.typeLabel,
    required this.qualityLabel,
    this.latitude,
    this.longitude,
  });

  final String ip;
  final String country;
  final String city;
  final String org;
  final String flagEmoji;
  final String typeLabel;
  final String qualityLabel;
  final double? latitude, longitude;

  factory SbrExitInfo.fromWire(Object? value) {
    final map = _wireMap(value, 'exit info');
    return SbrExitInfo(
      ip: _string(map['ip'], 'exit.ip'),
      country: _string(map['country'], 'exit.country'),
      city: _string(map['city'], 'exit.city'),
      org: _string(map['org'], 'exit.org'),
      flagEmoji: _string(map['flagEmoji'], 'exit.flagEmoji'),
      typeLabel: _string(map['typeLabel'], 'exit.typeLabel'),
      qualityLabel: _string(map['qualityLabel'], 'exit.qualityLabel'),
      latitude: (map['latitude'] as num?)?.toDouble(),
      longitude: (map['longitude'] as num?)?.toDouble(),
    );
  }
}

class SbrExitSnapshot {
  const SbrExitSnapshot({required this.domestic, required this.foreign});

  final SbrExitInfo? domestic;
  final SbrExitInfo? foreign;

  factory SbrExitSnapshot.fromWire(Object? value) {
    final map = _wireMap(value, 'exit snapshot');
    _checkSchema(map);
    return SbrExitSnapshot(
      domestic: map['domestic'] == null
          ? null
          : SbrExitInfo.fromWire(map['domestic']),
      foreign: map['foreign'] == null
          ? null
          : SbrExitInfo.fromWire(map['foreign']),
    );
  }
}

class SbrBridgeEvent {
  const SbrBridgeEvent({
    required this.sequence,
    required this.name,
    required this.payload,
  });

  final int sequence;
  final String name;
  final WireMap payload;

  factory SbrBridgeEvent.fromWire(Object? value) {
    final map = _wireMap(value, 'event');
    _checkSchema(map);
    final name = _string(map['event'], 'event');
    if (!const {'runtime.status', 'groups.snapshot', 'profile.selection', 'connections.snapshot', 'logs.snapshot', 'remote.snapshot', 'stun.snapshot', 'tailscale.snapshot', 'external.import', 'global.error'}
        .contains(name)) {
      throw FormatException('Unknown bridge event: $name');
    }
    return SbrBridgeEvent(
      sequence: _integer(map['sequence'], 'sequence'),
      name: name,
      payload: Map<String, Object?>.unmodifiable(_wireMap(map['payload'], 'event.payload')),
    );
  }
}

void _checkSchema(WireMap map) {
  if (_integer(map['schemaVersion'], 'schemaVersion') !=
      sbrBridgeSchemaVersion) {
    throw FormatException(
      'Unsupported bridge schema version: ${map['schemaVersion']}',
    );
  }
}

/// Tracks the last applied sequence so stale events cannot overwrite a newer
/// snapshot after an engine or route is recreated.
class SbrSequenceGate {
  int _lastSequence = -1;

  int get lastSequence => _lastSequence;

  void reset(int snapshotSequence) {
    if (snapshotSequence < 0) {
      throw ArgumentError.value(snapshotSequence, 'snapshotSequence');
    }
    _lastSequence = snapshotSequence;
  }

  bool accept(SbrBridgeEvent event) {
    if (event.sequence <= _lastSequence) return false;
    _lastSequence = event.sequence;
    return true;
  }
}

class SbrBridgeClient {
  SbrBridgeClient({
    MethodChannel? methods,
    EventChannel? events,
  })  : _methods = methods ?? const MethodChannel(sbrMethodChannelName),
        _events = events ?? const EventChannel(sbrEventChannelName);

  final MethodChannel _methods;
  final EventChannel _events;

  Future<WireMap> getCapabilities() async {
    final result = await _methods.invokeMapMethod<String, Object?>(
      'capabilities.get',
    );
    final map = _wireMap(result, 'capabilities');
    _checkSchema(map);
    return Map.unmodifiable(map);
  }

  Future<SbrHomeSnapshot> getHomeSnapshot() async {
    final result = await _methods.invokeMapMethod<String, Object?>(
      'home.snapshot',
    );
    return SbrHomeSnapshot.fromWire(result);
  }

  Future<SbrProfilesSnapshot> getProfilesSnapshot() async {
    final result = await _methods.invokeMapMethod<String, Object?>(
      'profiles.snapshot',
    );
    final map = _wireMap(result, 'profiles response');
    _checkSchema(map);
    return SbrProfilesSnapshot.fromWire(map['profiles']);
  }

  Future<SbrProvidersSnapshot> getProvidersSnapshot(int profileId) async {
    final result = await _methods.invokeMapMethod<String, Object?>(
      'providers.snapshot', {'profileId': profileId},
    );
    return SbrProvidersSnapshot.fromWire(result);
  }

  Future<SbrProfilesSnapshot> saveProvider(WireMap fields) =>
      _profileAction('providers.save', fields);

  Future<SbrProfilesSnapshot> importProvider(WireMap fields) =>
      _profileAction('providers.import', fields);

  Future<SbrProfilesSnapshot> deleteProvider({
    required int profileId, required String revision, String? sourceId, String? tag,
  }) {
    if ((sourceId == null || sourceId.isEmpty) && (tag == null || tag.isEmpty)) {
      throw ArgumentError('Provider source ID or tag is required');
    }
    return _profileAction('providers.delete', {
      'profileId': profileId, 'revision': revision,
      if (sourceId != null && sourceId.isNotEmpty) 'sourceId': sourceId,
      if (tag != null && tag.isNotEmpty) 'tag': tag,
    });
  }

  Future<SbrProvidersSnapshot> updateProvider({
    required int profileId, required String tag,
  }) async {
    final result = await _methods.invokeMapMethod<String, Object?>(
      'providers.update', {'profileId': profileId, 'tag': tag},
    );
    return SbrProvidersSnapshot.fromWire(result);
  }

  Future<SbrProfilesSnapshot> updateRuleSet({
    required int profileId, required String revision, required String tag,
  }) => _profileAction('rulesets.update', {
    'profileId': profileId, 'revision': revision, 'tag': tag,
  });

  Future<WireMap> getProfileOverview(int id) async {
    final result = await _methods.invokeMapMethod<String, Object?>(
      'profiles.overview',
      {'id': id},
    );
    return _wireMap(result, 'profile overview');
  }

  Future<SbrProfileDocument> getProfileDocument(int id) async {
    final result = await _methods.invokeMapMethod<String, Object?>(
      'profiles.detail',
      {'id': id},
    );
    final map = _wireMap(result, 'profile detail response');
    _checkSchema(map);
    return SbrProfileDocument.fromWire(map['document']);
  }

  Future<SbrProfilesSnapshot> saveGeneralOptions({
    required int id,
    required String revision,
    required WireMap fields,
  }) =>
      _profileAction('profiles.saveGeneral', {
        'id': id,
        'revision': revision,
        'fields': fields,
      });

  Future<SbrProfilesSnapshot> saveDnsOptions({
    required int id,
    required String revision,
    required WireMap fields,
  }) => _profileAction('dns.saveOptions', {'id': id, 'revision': revision, 'fields': fields});

  Future<SbrProfilesSnapshot> saveDnsServer({
    required int id,
    required String revision,
    required int? index,
    required String type,
    required WireMap fields,
  }) => _profileAction('dns.saveServer', {
    'id': id, 'revision': revision, 'index': index, 'type': type, 'fields': fields,
  });

  Future<SbrProfilesSnapshot> deleteDnsServer({
    required int id,
    required String revision,
    required int index,
  }) => _profileAction('dns.deleteServer', {'id': id, 'revision': revision, 'index': index});

  Future<WireMap> getRuleMetadata({required int id, required String kind}) async {
    final result=await _methods.invokeMapMethod<String,Object?>(
      'rules.metadata',{'id':id,'kind':kind},
    );
    return _wireMap(result,'rule metadata');
  }

  Future<WireMap> setRuleEnabled({
    required int id,
    required String revision,
    required String kind,
    required bool enabled,
    required String ruleJson,
    required String remark,
    int? rawIndex,
    int? disabledIndex,
  }) async {
    final result=await _methods.invokeMapMethod<String,Object?>(
      'rules.setEnabled',{
        'id':id,'revision':revision,'kind':kind,'enabled':enabled,
        'ruleJson':ruleJson,'remark':remark,'rawIndex':rawIndex,
        'disabledIndex':disabledIndex,
      },
    );
    return _wireMap(result,'rule state mutation');
  }

  Future<void> saveRuleRemark({
    required String kind,required String ruleJson,required String remark,
  }) async {
    await _methods.invokeMethod<bool>('rules.saveRemark',{
      'kind':kind,'ruleJson':ruleJson,'remark':remark,
    });
  }

  Future<WireMap> deleteDisabledRule({
    required String kind,required int disabledIndex,required String ruleJson,
  }) async {
    final result=await _methods.invokeMapMethod<String,Object?>(
      'rules.deleteDisabled',{
        'kind':kind,'disabledIndex':disabledIndex,'ruleJson':ruleJson,
      },
    );
    return _wireMap(result,'disabled rule deletion');
  }

  Future<SbrProfilesSnapshot> saveProfileContent({
    required int id,
    required String content,
    required String revision,
  }) =>
      _profileAction('profiles.saveContent', {
        'id': id,
        'content': content,
        'revision': revision,
      });

  Future<SbrProfilesSnapshot> _profileAction(
    String method, [
    WireMap arguments = const {},
  ]) async {
    final result = await _methods.invokeMapMethod<String, Object?>(
      method,
      arguments,
    );
    final map = _wireMap(result, 'profile operation response');
    _checkSchema(map);
    return SbrProfilesSnapshot.fromWire(map['profiles']);
  }

  Future<SbrProfilesSnapshot> selectProfile(int id) =>
      _profileAction('profiles.select', {'id': id});

  Future<SbrProfilesSnapshot> renameProfile(int id, String name) =>
      _profileAction('profiles.rename', {'id': id, 'name': name});

  Future<SbrProfilesSnapshot> deleteProfile(int id) =>
      _profileAction('profiles.delete', {'id': id});

  Future<SbrProfilesSnapshot> updateProfile(int id) =>
      _profileAction('profiles.update', {'id': id});

  Future<WireMap> importProfileFile() async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('profiles.importFile'), 'profile file import');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> exportProfileFile({required int profileId, required String fileName}) async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('profiles.exportFile', {
      'profileId': profileId, 'fileName': fileName,
    }), 'profile export');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> getRemoteSnapshot() async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.snapshot'), 'remote snapshot');
    _checkSchema(map);
    return map;
  }

  Future<void> startRemote() async => _methods.invokeMethod<void>('remote.start');
  Future<void> stopRemote() async => _methods.invokeMethod<void>('remote.stop');

  Future<WireMap> saveRemoteServer(WireMap values) async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.save', values), 'remote server save');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> deleteRemoteServer(int id) async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.delete', {'id': id}), 'remote server deletion');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> restoreRemoteServer(String undoToken) async {
    final token = undoToken.trim();
    if (token.isEmpty) throw ArgumentError.value(undoToken, 'undoToken');
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.restore', {
      'undoToken': token,
    }), 'remote server restore');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> connectRemoteServer(int id) async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.connect', {'id': id}), 'remote connection');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> disconnectRemoteServer() async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.disconnect'), 'remote disconnection');
    _checkSchema(map);
    return map;
  }

  /// Poll the connected remote instance's fresh snapshot. When not
  /// connected this returns the plain server-list snapshot.
  Future<WireMap> refreshRemoteSnapshot() async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.refreshSnapshot'), 'remote refresh');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> selectRemoteOutbound(String group, String outbound) async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.select', {
      'group': group,
      'outbound': outbound,
    }), 'remote outbound selection');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> urlTestRemoteGroup(String group) async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.urltest', {
      'group': group,
    }), 'remote URL test');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> setRemoteMode(String mode) async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.setMode', {
      'mode': mode,
    }), 'remote mode change');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> closeRemoteConnection(String id) async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.closeConnection', {
      'id': id,
    }), 'remote connection close');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> closeAllRemoteConnections() async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.closeAllConnections'), 'remote connections close');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> clearRemoteLogs() async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('remote.clearLogs'), 'remote log clear');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> getStunSnapshot() async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('stun.snapshot'), 'STUN snapshot');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> updateStun({String? server, String? outbound}) async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('stun.update', {
      if (server != null) 'server': server,
      if (outbound != null) 'outbound': outbound,
    }), 'STUN update');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> startStunTest() async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('stun.start'), 'STUN start');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> cancelStunTest() async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('stun.cancel'), 'STUN cancellation');
    _checkSchema(map);
    return map;
  }

  Future<String> executeDiagnostic(String operation, {String? target, String? domain}) async {
    final value = await _methods.invokeMethod<Object?>('diagnostics.execute', {
      'operation': operation,
      if (target != null) 'target': target,
      if (domain != null) 'domain': domain,
    });
    if (value is! String) throw const FormatException('Invalid diagnostic response');
    return value;
  }

  Future<WireMap> getTailscaleConfig(int profileId) async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('tailscale.snapshot', {
      'profileId': profileId,
    }), 'Tailscale configuration');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> updateTailscaleConfig({
    required int profileId,
    required String revision,
    bool? enabled,
    String? field,
    Object? value,
  }) async {
    if ((enabled == null) == (field == null)) {
      throw ArgumentError('Specify either enabled or one Tailscale field');
    }
    final map = _wireMap(await _methods.invokeMethod<Object?>('tailscale.update', {
      'profileId': profileId,
      'revision': revision,
      if (enabled != null) 'enabled': enabled,
      if (field != null) 'field': field,
      if (field != null) 'value': value,
    }), 'Tailscale update');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> startTailscaleStatus() async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('tailscale.start'), 'Tailscale runtime');
    _checkSchema(map);
    return map;
  }

  Future<void> stopTailscaleStatus() async => _methods.invokeMethod<void>('tailscale.stop');

  Future<void> openTailscaleAuthUrl(String url) async {
    final uri = Uri.tryParse(url);
    if (uri == null || (uri.scheme != 'https' && uri.scheme != 'http') || uri.host.isEmpty) {
      throw ArgumentError.value(url, 'url', 'Expected an HTTP(S) authorization URL');
    }
    await _methods.invokeMethod<bool>('tailscale.openAuthUrl', {'url': uri.toString()});
  }

  Future<WireMap> getWarpSnapshot() async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('warp.snapshot'), 'WARP snapshot');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> registerWarp({
    required int profileId,
    required String revision,
    required String name,
    required String transport,
  }) async {
    if (!const {'wireguard', 'http2', 'http3'}.contains(transport)) {
      throw ArgumentError.value(transport, 'transport');
    }
    final map = _wireMap(await _methods.invokeMethod<Object?>('warp.register', {
      'profileId': profileId, 'revision': revision, 'name': name, 'transport': transport,
    }), 'WARP registration');
    _checkSchema(map);
    return map;
  }

  Future<WireMap> getAboutSnapshot() async {
    final map = _wireMap(await _methods.invokeMethod<Object?>('about.snapshot'), 'about snapshot');
    _checkSchema(map);
    return map;
  }

  Future<Map<String, Object?>> importSharedText(String text, {String? nameHint}) async {
    final result = await _methods.invokeMapMethod<String, Object?>(
      'profiles.importSharedText', {'text': text, if (nameHint != null) 'nameHint': nameHint},
    );
    return _wireMap(result, 'shared import response');
  }

  Future<SbrProfilesSnapshot> importNodeLinks({
    required int profileId,
    required String revision,
    required String text,
  }) => _profileAction('profiles.importNodeLinks', {
    'profileId': profileId, 'revision': revision, 'text': text,
  });

  Future<SbrProfilesSnapshot> createProfile(String name) =>
      _profileAction('profiles.create', {'name': name});

  Future<SbrProfilesSnapshot> importProfileUrl({
    required String name,
    required String url,
    int interval = 360,
    bool autoUpdate = false,
  }) =>
      _profileAction('profiles.importUrl', {
        'name': name,
        'url': url,
        'interval': interval,
        'autoUpdate': autoUpdate,
      });

  Future<SbrProfilesSnapshot> copyProfile(int id, String name) =>
      _profileAction('profiles.copy', {'id': id, 'name': name});

  Future<WireMap> getThemeSettings() async {
    return _wireMap(await _methods.invokeMethod<Object?>('theme.snapshot'), 'theme settings');
  }

  Future<void> updateThemeSettings(WireMap values) async {
    await _methods.invokeMethod<void>('theme.update', {'values': values});
  }

  Future<WireMap> getSystemSettings() async =>
      _wireMap(await _methods.invokeMethod<Object?>('settings.snapshot'), 'system settings');

  Future<WireMap> updateSystemSettings(WireMap values) async =>
      _wireMap(await _methods.invokeMethod<Object?>('settings.update', {'values': values}), 'updated system settings');

  Future<void> selectOutbound(String group, String outbound) async {
    if (group.trim().isEmpty || outbound.trim().isEmpty) {
      throw ArgumentError('Proxy group and outbound must not be empty');
    }
    await _methods.invokeMethod<bool>(
      'groups.select',
      {'group': group, 'outbound': outbound},
    );
  }
  /// Runs the kernel URL test for one proxy group. Completes only when
  /// the probes finish; per-node delays arrive via the groups snapshot.
  Future<void> urlTestGroup(String group) async {
    if (group.trim().isEmpty) {
      throw ArgumentError('Proxy group must not be empty');
    }
    await _methods.invokeMethod<bool>('groups.urlTest', {'group': group});
  }

  /// Dual exit IPs by actual routing rules (domestic/foreign). Only
  /// meaningful while the service is running.
  Future<WireMap> dashboardLayout() async => _wireMap(
    await _methods.invokeMethod<Object?>('dashboard.layout'), 'dashboard layout');

  Future<void> saveDashboard(List<String> ids) =>
      _methods.invokeMethod<void>('dashboard.saveLayout', {'cards': ids.join(',')});


  Future<WireMap> dashboardRead(String name, {int offset = 0, int limit = 128}) async {
    final data = await _methods.invokeMethod<String>('dashboard.$name',
      {'offset': offset, 'limit': limit});
    if (data == null) throw const FormatException('Dashboard unavailable');
    return _wireMap(jsonDecode(data), 'dashboard.$name');
  }

  Future<SbrExitSnapshot> getExitInfo() async {
    final result = await _methods.invokeMapMethod<String, Object?>(
      'dashboard.exitInfo',
    );
    return SbrExitSnapshot.fromWire(result);
  }

  /// Switches the running kernel's clash mode (service.setClashMode).
  Future<void> setMode(String mode) async {
    if (mode.trim().isEmpty) {
      throw ArgumentError('Mode must not be empty');
    }
    await _methods.invokeMethod<bool>('mode.set', {'mode': mode});
  }

  Future<void> startService() async {
    await _methods.invokeMethod<bool>('service.start');
  }

  Future<void> stopService() async {
    await _methods.invokeMethod<bool>('service.stop');
  }

  Future<void> startConnections() async {
    await _methods.invokeMethod<bool>('connections.start');
  }

  Future<void> stopConnections() async {
    await _methods.invokeMethod<bool>('connections.stop');
  }

  Future<SbrConnectionsSnapshot> getConnectionsSnapshot() async {
    return SbrConnectionsSnapshot.fromWire(
      await _methods.invokeMapMethod<String, Object?>('connections.snapshot'),
    );
  }

  /// Launcher icon PNG + display label for [packageName]; both empty when
  /// the host has none (unknown package, kernel-owned, old host build).
  Future<(Uint8List?, String)> getAppInfo(String packageName) async {
    try {
      final map = await _methods.invokeMapMethod<String, Object?>('app.info', {
        'packageName': packageName,
      });
      final icon = map?['icon'];
      final label = map?['label'];
      return (icon is Uint8List ? icon : null, label is String ? label : '');
    } on MissingPluginException {
      return (null, '');
    } on PlatformException {
      return (null, '');
    }
  }

  /// Whole-process memory in bytes: rss/rssAnon/rssFile/rssShmem/pss/heaps.
  Future<WireMap> getAppMemory() async {
    final map = await _methods.invokeMapMethod<String, Object?>('app.memory');
    return map ?? const {};
  }

  /// Clear releasable caches (host icons, kernel caches, logs).
  Future<WireMap> clearMemoryCaches() async {
    final map =
        await _methods.invokeMapMethod<String, Object?>('app.memoryClear');
    return map ?? const {};
  }

  Future<bool> batteryOptimizationIgnored() async =>
      await _methods.invokeMethod<bool>('app.batteryStatus') ?? false;

  Future<bool> requestBatteryOptimizationExemption() async =>
      await _methods.invokeMethod<bool>('app.batteryRequest') ?? false;

  Future<void> startLogs() async {
    await _methods.invokeMethod<bool>('logs.start');
  }

  Future<void> stopLogs() async {
    await _methods.invokeMethod<bool>('logs.stop');
  }

  Future<SbrLogsSnapshot> getLogsSnapshot() async {
    return SbrLogsSnapshot.fromWire(
      await _methods.invokeMapMethod<String, Object?>('logs.snapshot'),
    );
  }

  Future<List<Map<String, String>>> crashReports() async {
    final raw = await _methods.invokeListMethod<Object?>('logs.crashReports');
    return [
      for (final item in raw ?? const [])
        if (item is Map)
          {
            'name': '${item['name'] ?? ''}',
            'text': '${item['text'] ?? ''}',
          },
    ];
  }

  /// Marks all archived crash reports read. Call only after the
  /// user has viewed them: this clears the boot auto-start gate.
  /// Returns false when an unread marker could not be written.
  Future<String> cpuSample() async =>
      await _methods.invokeMethod<String>('logs.cpuSample') ?? '';

  Future<bool> markCrashReportsRead() async =>
      await _methods.invokeMethod<bool>('logs.markCrashReportsRead') ?? false;

  Future<void> clearLogs() async {
    await _methods.invokeMethod<bool>('logs.clear');
  }

  Future<int?> getTodayBytes() => _methods.invokeMethod<int>('traffic.todayBytes');

  Future<SbrTrafficSnapshot> getTrafficSnapshot(String period) async {
    if (!const {'today', 'week', 'month'}.contains(period)) {
      throw ArgumentError.value(period, 'period');
    }
    final result = await _methods.invokeMapMethod<String, Object?>(
      'traffic.snapshot',
      {'period': period},
    );
    return SbrTrafficSnapshot.fromWire(result, period);
  }

  Stream<SbrBridgeEvent> events() => _events
      .receiveBroadcastStream()
      .map(SbrBridgeEvent.fromWire);
}
