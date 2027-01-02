import 'dart:async';
import 'dart:convert';

import 'package:flutter/foundation.dart' show listEquals;
import 'package:flutter/widgets.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
// Prism UI 0.1.3 still targets the in-SDK Material widget types.
// Keep the alias isolated until Prism publishes its material_ui migration.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart';
// NavigationDock destinations take a Glyph; prism_ui.dart does not
// re-export the icons library in 0.1.3.
import 'package:prism_ui/icons/icons.dart';
import 'package:mobile_scanner/mobile_scanner.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/dns_editor.dart';
import 'package:sbr_flutter_ui/dns_rules_editor.dart';
import 'package:sbr_flutter_ui/inbounds_editor.dart';
import 'package:sbr_flutter_ui/route_rules_editor.dart';
import 'package:sbr_flutter_ui/section_editor.dart';
import 'package:sbr_flutter_ui/providers_page.dart';
import 'package:sbr_flutter_ui/rulesets_page.dart';
import 'package:sbr_flutter_ui/nodes_page.dart';
import 'package:sbr_flutter_ui/groups_page.dart';
import 'package:sbr_flutter_ui/system_settings_page.dart';
import 'package:sbr_flutter_ui/tool_detail_page.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';
import 'package:sbr_flutter_ui/sbr_glass.dart';
import 'package:sbr_flutter_ui/sbr_liquid.dart';
import 'package:liquid_glass_widgets/liquid_glass_widgets.dart' as lgw;

import 'earth.dart';
import 'page_deck.dart';
import 'raster_budget.dart';
import 'theme_settings.dart';

part 'app_shell.dart';
part 'theme_page.dart';
part 'theme_bar.dart';
part 'theme_color.dart';
part 'profile_domain.dart';
part 'dashboard_page.dart';
part 'dashboard_detail.dart';
part 'profiles_page.dart';
part 'proxy_page.dart';
part 'more_page.dart';
part 'general_config_editor.dart';
part 'localizations.dart';

class SbrHomePage extends StatefulWidget {
  const SbrHomePage({super.key});

  @override
  State<SbrHomePage> createState() => _SbrHomePageState();
}

class _SbrHomePageState extends State<SbrHomePage> with WidgetsBindingObserver {
  final SbrBridgeClient _bridge = SbrBridgeClient();
  final SbrSequenceGate _sequenceGate = SbrSequenceGate();
  StreamSubscription<SbrBridgeEvent>? _events;
  SbrHomeSnapshot? _snapshot;
  Object? _error;
  bool _loading = true;
  int _selectedTab = 0;
  bool _providerTab = false;
  bool _foreground = false;
  bool _gpuTrimmed = false;
  final _homeSeconds = ValueNotifier<int>(0);
  final _todayBytes = ValueNotifier<int?>(null);
  Timer? _homeTimer;
  // Keep sampling on the original clock. Publish the latest values once
  // after both drag and ballistic motion, never rebuild the page on a tick.
  bool _homeMoving = false;
  int _deferredSeconds = 0;
  int? _deferredToday;
  _HomeMeter? _deferredMeter;

  bool _onHomeScroll(ScrollNotification notification) {
    if (notification.depth != 0 || notification.metrics.axis != Axis.vertical) {
      return false;
    }
    if (notification is ScrollStartNotification) {
      _homeMoving = true;
    } else if (notification is ScrollEndNotification) {
      _homeMoving = false;
      // Notifications can arrive during layout. A second drag can start
      // before the callback, so check again before committing the sample.
      scheduleMicrotask(() {
        if (mounted && !_homeMoving) _flushHomeSamples();
      });
    }
    return false;
  }

  void _flushHomeSamples() {
    if (_deferredSeconds != 0) _homeSeconds.value += _deferredSeconds;
    if (_deferredToday case final value?) _todayBytes.value = value;
    if (_deferredMeter case final meter?) _meter.value = meter;
    _deferredSeconds = 0;
    _deferredToday = null;
    _deferredMeter = null;
  }

  void _publishMeter(_HomeMeter value) {
    if (_homeMoving) {
      _deferredMeter = value;
    } else {
      _deferredMeter = null;
      _meter.value = value;
    }
  }

  bool _readingTotal = false;
  List<String> _cards = _defaultCards;
  String? _edition, _homeDetail;
  SbrExitInfo? _exit;
  bool _exitLoading = false;
  String? _exitRequestedKey;
  int _exitGeneration = 0;
  bool _modeSwitchBusy = false;
  final _meter = ValueNotifier<_HomeMeter>(const _HomeMeter());
  int? _runningRuleCount;
  bool _sampling = false;
  final _clock = Stopwatch()..start();
  String? _session;

  Future<void> _readLayout() async {
    try {
      final saved = await _bridge.dashboardLayout();
      if (!mounted) return;
      setState(() {
        _cards = parseDashboardLayout(saved['cards']);
        _edition = saved['edition'] as String?;
      });
    } catch (_) {
      // Existing installations without this bridge get the full default order.
    }
  }

  void _syncHomeTimer() {
    final session = _snapshot?.runtimeStatus == 'Started'
        ? '${_snapshot?.profiles.selectedProfileId}/${_snapshot?.startedAtSeconds}'
        : null;
    if (session != _session) {
      _session = session;
      _homeTimer?.cancel();
      _homeTimer = null;
      _deferredMeter = null;
      _deferredSeconds = 0;
      _deferredToday = null;
      _meter.value = const _HomeMeter();
      _runningRuleCount = null;
      _exitGeneration++;
      _exitRequestedKey = null;
      _exit = null;
      _exitLoading = false;
    }
    final active =
        _foreground &&
        _selectedTab == 0 &&
        _editingProfile == null &&
        _homeDetail == null &&
        _snapshot?.runtimeStatus == 'Started';
    if (!active) {
      _homeMoving = false;
      _flushHomeSamples();
      _homeTimer?.cancel();
      _homeTimer = null;
      return;
    }
    if (_homeTimer != null) return;
    var tick = 0;
    _homeTimer = Timer.periodic(const Duration(seconds: 1), (timer) {
      tick++;
      if (_cards.contains('connection')) {
        if (_homeMoving) {
          _deferredSeconds++;
        } else {
          _homeSeconds.value++;
        }
      }
      // Today total is a slow-moving aggregate; 10 s cadence keeps the
      // per-second IPC to the metrics sample the waveform needs.
      if (tick % 10 == 1 && !_readingTotal && _cards.contains('traffic')) {
        unawaited(_readTodayBytes(timer));
      }
      unawaited(_readMetrics(timer));
    });
    final owner = _homeTimer!;
    scheduleMicrotask(() {
      if (!mounted || owner != _homeTimer) return;
      unawaited(_readMetrics(owner));
      if (_cards.contains('insights')) unawaited(_countRules(owner));
    });
  }

  Future<void> _countRules(Timer owner) async {
    try {
      final page = await _bridge.dashboardRead('rules', limit: 0);
      if (mounted && owner == _homeTimer) {
        setState(() => _runningRuleCount = page['total'] as int?);
      }
    } catch (_) {
      // Do not substitute counts from a different, selected profile.
    }
  }

  Future<void> _readMetrics(Timer owner) async {
    if (_sampling ||
        !_cards.any(
          (id) => id == 'network' || id == 'insights' || id == 'connection',
        ))
      return;
    _sampling = true;
    try {
      final values = await _bridge.dashboardRead('metrics');
      if (!mounted || owner != _homeTimer) return;
      final prev = _deferredMeter ?? _meter.value;
      final next = prev.next(values, _clock.elapsedMilliseconds);
      // Idle session: identical totals and DNS state need no repaint of
      // the waveform, network or DNS cards every second.
      final idle =
          prev.up != null &&
          prev.up == next.up &&
          prev.down == next.down &&
          prev.cache == next.cache &&
          prev.ms == next.ms &&
          prev.failed == next.failed &&
          (prev.upHistory.isEmpty || prev.upHistory.last == 0) &&
          (prev.downHistory.isEmpty || prev.downHistory.last == 0);
      if (!idle) _publishMeter(next);
    } catch (_) {
      if (mounted && owner == _homeTimer) _publishMeter(const _HomeMeter());
    } finally {
      _sampling = false;
    }
  }

  Future<void> _readTodayBytes(Timer owner) async {
    _readingTotal = true;
    try {
      final value = await _bridge.getTodayBytes();
      if (mounted && owner == _homeTimer && value != null) {
        if (_homeMoving) {
          _deferredToday = value;
        } else {
          _deferredToday = null;
          _todayBytes.value = value;
        }
      }
    } catch (_) {
      // An older host may lack this lightweight method. Keep the last total.
    } finally {
      _readingTotal = false;
    }
  }

  final Set<String> _expandedGroups = <String>{};
  String _trafficPeriod = 'today';
  SbrTrafficSnapshot? _traffic;
  Object? _trafficError;
  bool _trafficLoading = true;
  String? _moreRoute;
  String? _activeStream;
  int _streamGeneration = 0;
  int _streamDeliveries = 0;

  // MethodChannel preserves send order. Issue stop immediately, even if the
  // last start/snapshot is still awaiting a reply. Never replay an old result.
  void _syncRuntimeStream() {
    final target =
        _foreground &&
            _selectedTab == 3 &&
            (_moreRoute == 'connections' ||
                (_moreRoute == 'logs' && !_logsPaused))
        ? _moreRoute
        : null;
    if (target == _activeStream) return;
    final previous = _activeStream;
    _activeStream = target;
    final generation = ++_streamGeneration;
    if (previous != null) unawaited(_stopStream(previous));
    if (target != null) unawaited(_startStream(target, generation));
  }

  Future<void> _stopStream(String route) async {
    try {
      if (route == 'connections') {
        await _bridge.stopConnections();
      } else {
        await _bridge.stopLogs();
      }
    } catch (_) {
      // Event-channel cancellation also detaches the native collectors.
    }
  }

  Future<void> _startStream(String route, int generation) async {
    final deliveries = _streamDeliveries;
    bool current() =>
        mounted && generation == _streamGeneration && route == _activeStream;
    try {
      if (route == 'connections') {
        await _bridge.startConnections();
        if (!current()) return;
        final value = await _bridge.getConnectionsSnapshot();
        if (current() && deliveries == _streamDeliveries) {
          setState(() => _connections = value);
        }
      } else {
        await _bridge.startLogs();
        if (!current()) return;
        final value = await _bridge.getLogsSnapshot();
        if (current() && deliveries == _streamDeliveries) {
          setState(() => _logs = value);
        }
      }
    } catch (error) {
      if (current()) setState(() => _error = error);
    }
  }

  // Sub-pages opened from home/profiles/proxy (traffic, editor,
  // nodes) return there on back instead of landing on tools.
  int _moreReturnTab = 3;
  String? _moreReturnRoute;
  SbrConnectionsSnapshot? _connections;
  WireMap? _remoteSnapshot;
  WireMap? _stunSnapshot;
  WireMap? _tailscaleRuntime;
  SbrLogsSnapshot? _logs;
  String _connectionQuery = '';
  String _connectionNetwork = 'all';
  bool _connectionSortDesc = true;
  // App launcher icons by package, fetched once from the host.
  final Map<String, Future<(Uint8List?, String)>> _appIcons = {};
  // Per-connection byte totals at the previous snapshot, for B/s rates.
  final Map<String, (int, DateTime)> _connectionPrevTotals = {};
  final Map<String, double> _connectionRates = {};
  String _logQuery = '';
  String _logLevel = 'all';
  int _trafficRankTab = 0;
  bool _logsPaused = false;
  final _memorySample = ValueNotifier<WireMap?>(null);
  WireMap? get _memoryInfo => _memorySample.value;
  final List<int> _memoryHistory = [];
  Timer? _memoryTimer;
  Future<void>? _memoryFlight;
  int _memoryView = 0;
  final _memoryCleaning = ValueNotifier(false);
  String? _memoryCleanResult;
  bool _profileActionBusy = false;
  bool _serviceActionBusy = false;
  String? _selectingNode;
  int? _modeProfileId;
  int _overviewGeneration = 0;
  List<String> _modes = const ['Rule'];
  String _currentMode = 'Rule';
  Map<String, int> _homeStats = const {};
  List<WireMap> _configGroups = const [];
  String? _configDocumentRevision;
  int _editorGeneration = 0;
  SbrProfileSummary? _editingProfile;
  bool _generalEditorMode = false;
  bool _dnsEditorMode = false;
  bool _dnsRulesEditorMode = false;
  bool _inboundsEditorMode = false;
  bool _routeRulesEditorMode = false;
  String? _sectionEditorMode;
  SbrProfileDocument? _profileDocument;
  TextEditingController? _profileEditorController;
  bool _profileDocumentLoading = false;
  bool _profileDocumentSaving = false;
  Object? _profileDocumentError;
  WireMap? _routeRuleMetadata;
  WireMap? _dnsRuleMetadata;
  List<SbrLogSummary> get _visibleLogs => _logs?.logs ?? const [];

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    // A cached engine can mount this page after the pause notification.
    final lifecycle = WidgetsBinding.instance.lifecycleState;
    _foreground = lifecycle == null || lifecycle == AppLifecycleState.resumed;
    unawaited(_connect());
    unawaited(_readLayout());
    unawaited(_loadTraffic(_trafficPeriod));
    unawaited(_loadMemory());
  }

  Future<void> _connect() async {
    if (mounted) {
      setState(() {
        _loading = true;
        _error = null;
      });
    }
    await _events?.cancel();
    try {
      // The native StateFlows replay their latest values to a new listener.
      // Fetching the snapshot first and subscribing second therefore closes
      // the gap without allowing an older snapshot to overwrite newer events.
      final snapshot = await _bridge.getHomeSnapshot();
      if (!mounted) return;
      _sequenceGate.reset(snapshot.sequence);
      setState(() {
        _snapshot = snapshot;
        _loading = false;
      });
      _events = _bridge.events().listen(
        _applyEvent,
        onError: (Object error, StackTrace stack) {
          if (!mounted) return;
          setState(() => _error = error);
        },
      );
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _error = error;
      });
    }
  }

  Future<void> _toggleService() async {
    final status = _snapshot?.runtimeStatus;
    if (_serviceActionBusy ||
        status == null ||
        status == 'Starting' ||
        status == 'Stopping') {
      return;
    }
    setState(() => _serviceActionBusy = true);
    try {
      if (status == 'Started') {
        await _bridge.stopService();
      } else {
        await _bridge.startService();
      }
    } catch (error) {
      if (mounted) setState(() => _error = error);
    } finally {
      if (mounted) setState(() => _serviceActionBusy = false);
    }
  }

  Future<void> _loadTraffic(String period) async {
    setState(() {
      _trafficLoading = true;
      _trafficError = null;
    });
    try {
      final snapshot = await _bridge.getTrafficSnapshot(period);
      if (!mounted || _trafficPeriod != period) return;
      setState(() {
        _traffic = snapshot;
        if (period == 'today' && snapshot.available) {
          _todayBytes.value = snapshot.totalUp + snapshot.totalDown;
        }
        _trafficLoading = false;
      });
    } catch (error) {
      if (!mounted || _trafficPeriod != period) return;
      setState(() {
        _trafficError = error;
        _trafficLoading = false;
      });
    }
  }

  String _formatBytes(int bytes) {
    const units = ['B', 'KB', 'MB', 'GB', 'TB'];
    var value = bytes.toDouble();
    var unit = 0;
    while (value >= 1024 && unit < units.length - 1) {
      value /= 1024;
      unit++;
    }
    return unit == 0
        ? '${value.toStringAsFixed(0)} ${units[unit]}'
        : '${value.toStringAsFixed(1)} ${units[unit]}';
  }

  // Bounded LRU (was unbounded): each entry holds the icon PNG
  // bytes; 64 entries match the image-cache cap and stay a few MB.
  Future<(Uint8List?, String)> _appIcon(String packageName) {
    final hit = _appIcons.remove(packageName);
    if (hit != null) {
      _appIcons[packageName] = hit;
      return hit;
    }
    final future = _bridge.getAppInfo(packageName);
    _appIcons[packageName] = future;
    while (_appIcons.length > 64) {
      _appIcons.remove(_appIcons.keys.first);
    }
    return future;
  }

  Future<void> _loadMemory({bool fresh = false}) async {
    if (!mounted || !_foreground) return;
    final view = _memoryView;
    final pending = _memoryFlight;
    if (pending != null) {
      await pending;
      if (!fresh || !mounted || view != _memoryView) return;
      if (_memoryFlight != null) return _memoryFlight!;
    }
    final operation = _readMemory(view);
    _memoryFlight = operation;
    try {
      await operation;
    } finally {
      if (identical(_memoryFlight, operation)) _memoryFlight = null;
    }
  }

  Future<void> _readMemory(int view) async {
    try {
      final info = await _bridge.getAppMemory();
      if (!mounted || !_foreground || view != _memoryView) return;
      final pss = _adjustedPss(info);
      if (pss != null) {
        _memoryHistory.add(pss);
        if (_memoryHistory.length > 60) _memoryHistory.removeAt(0);
      }
      // Publish once, after the curve and headline agree. No page setState.
      _memorySample.value = info;
    } catch (_) {
      // Old host build without app.memory: card shows placeholder.
    }
  }

  // Sample UI PSS excluding Graphics every 2s while the memory page is open so the
  // red curve is real; stops when leaving the page.
  void _syncMemoryTimer() {
    final open = _foreground && _selectedTab == 3 && _moreRoute == 'memory';
    if (open && _memoryTimer == null) {
      _memoryTimer = Timer.periodic(
        const Duration(seconds: 2),
        (_) => unawaited(_loadMemory()),
      );
    } else if (!open && _memoryTimer != null) {
      _memoryView++;
      _memoryCleaning.value = false;
      _memoryTimer?.cancel();
      _memoryTimer = null;
    }
  }

  Future<void> _cleanMemory() async {
    if (_memoryCleaning.value || !_foreground) return;
    final view = _memoryView;
    bool current() => mounted && _foreground && view == _memoryView;
    final beforePss = _uiPssLabel;
    final beforeGraphics = _memoryLabel('graphics');
    setState(() {
      _memoryCleaning.value = true;
      _memoryCleanResult = null;
    });
    // Dart side: decoded bitmaps + icon bytes.
    _releaseUiCaches(clearConnectionRates: true);
    try {
      await _bridge.clearMemoryCaches();
    } catch (_) {
      // Old host: Dart-side cleanup above still happened.
    }
    if (!current()) return;
    await Future<void>.delayed(const Duration(milliseconds: 600));
    if (!current()) return;
    await _loadMemory(fresh: true);
    if (!current()) return;
    setState(() {
      _memoryCleaning.value = false;
      _memoryCleanResult =
          'PSS − 图形 $beforePss → $_uiPssLabel'
          ' · Graphics $beforeGraphics → ${_memoryLabel('graphics')}';
    });
  }

  // Keep raw TOTAL PSS intact. Swap and the breakdown overlap these
  // counters. Never subtract them or mix :core into the UI history.
  int? _adjustedPss(WireMap? sample) {
    final total = sample?['pss'];
    final graphics = sample?['graphics'];
    if (total is! int || graphics is! int || graphics < 0 || graphics > total) {
      return null;
    }
    return total - graphics;
  }

  String? get _uiPssMb {
    final bytes = _adjustedPss(_memoryInfo);
    return bytes == null ? null : (bytes / (1 << 20)).toStringAsFixed(1);
  }

  String get _uiPssLabel {
    final mb = _uiPssMb;
    return mb == null ? '—' : '$mb MB';
  }

  String _memoryLabel(String key) {
    final bytes = _memoryInfo?[key];
    return bytes is int && bytes >= 0 ? _formatBytes(bytes) : '—';
  }

  void _releaseUiCaches({bool clearConnectionRates = false}) {
    EarthAtlas.release();
    PaintingBinding.instance.imageCache.clear();
    PaintingBinding.instance.imageCache.clearLiveImages();
    _appIcons.clear();
    if (clearConnectionRates) {
      _connectionPrevTotals.clear();
      _connectionRates.clear();
    }
  }

  String _formatRate(double bytesPerSecond) =>
      '${_formatBytes(bytesPerSecond.round())}/s';

  /// Fig2-style app tile: rounded icon with a green active dot, letter
  /// fallback when the host has no icon for the package.
  Widget _appIconTile(
    dynamic colors,
    String packageName, {
    String fallbackLetter = 'C',
    double size = 44,
    bool activeDot = true,
  }) {
    Widget letter() => Text(
      fallbackLetter,
      style: TextStyle(
        color: colors.onSurfaceVariant,
        fontSize: size * 0.42,
        fontWeight: FontWeight.w700,
      ),
    );
    final tile = Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        color: colors.surfaceContainerHighest,
        borderRadius: BorderRadius.circular(size * 0.28),
      ),
      alignment: Alignment.center,
      clipBehavior: Clip.antiAlias,
      child: packageName.isEmpty
          ? letter()
          : FutureBuilder<(Uint8List?, String)>(
              future: _appIcon(packageName),
              builder: (context, snapshot) {
                final bytes = snapshot.data?.$1;
                if (bytes == null || bytes.isEmpty) return letter();
                return Image.memory(
                  bytes,
                  width: size,
                  height: size,
                  // Decode at tile resolution, not source size:
                  // full-size decodes were retained by ImageCache.
                  cacheWidth: 96,
                  cacheHeight: 96,
                  fit: BoxFit.cover,
                  gaplessPlayback: true,
                  // A bad icon must fall back to the letter tile, never
                  // take the whole page down via ErrorWidget.
                  errorBuilder: (context, error, stackTrace) => letter(),
                );
              },
            ),
    );
    if (!activeDot) return tile;
    return Stack(
      clipBehavior: Clip.none,
      children: [
        tile,
        Positioned(
          right: -2,
          bottom: -2,
          child: Container(
            width: 13,
            height: 13,
            decoration: BoxDecoration(
              color: SbrSemantic.green,
              shape: BoxShape.circle,
              border: Border.all(color: colors.surfaceBright, width: 2),
            ),
          ),
        ),
      ],
    );
  }

  /// Small pill label under a row title (outbound / duration / network).
  Widget _metaChip(dynamic colors, String text, {bool accent = false}) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: accent
            ? colors.primary.withValues(alpha: .14)
            : colors.surfaceContainerHighest.withValues(alpha: .65),
        borderRadius: BorderRadius.circular(999),
      ),
      child: Text(
        text,
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
        style: TextStyle(
          color: accent ? colors.primary : colors.onSurfaceVariant,
          fontSize: 12,
          fontWeight: FontWeight.w600,
        ),
      ),
    );
  }

  void _applyEvent(SbrBridgeEvent event) {
    if (!_sequenceGate.accept(event) || !mounted) return;
    // Backend errors (STUN/Tailscale/remote via GlobalEventBus)
    // must show even before the first home snapshot lands.
    if (event.name == 'global.error') {
      final message = event.payload['message'];
      if (message is String && message.trim().isNotEmpty) {
        material.ScaffoldMessenger.of(
          context,
        ).showSnackBar(material.SnackBar(content: Text(message.trim())));
      }
      return;
    }
    final current = _snapshot;
    if (current == null) return;
    try {
      switch (event.name) {
        case 'runtime.status':
          final status = event.payload['status'];
          if (status is! String ||
              !const {
                'Stopped',
                'Starting',
                'Started',
                'Stopping',
              }.contains(status)) {
            throw FormatException('Invalid runtime.status event payload');
          }
          setState(
            () => _snapshot = current.copyWith(
              runtimeStatus: status,
              startedAtSeconds: event.payload['startedAtSeconds'] is int
                  ? event.payload['startedAtSeconds'] as int
                  : current.startedAtSeconds,
              networkType: event.payload['networkType'] is String
                  ? event.payload['networkType'] as String
                  : current.networkType,
            ),
          );
          break;
        case 'groups.snapshot':
          final groups = SbrGroupsSnapshot.fromWire(event.payload);
          // Only a changed selection/order affects the Home exit lookup.
          // Keep the latest snapshot for navigation without dirtying Home
          // for loading, latency or expansion updates.
          final previous = current.groups.groups;
          final next = groups.groups;
          final home =
              _selectedTab == 0 &&
              _homeDetail == null &&
              _editingProfile == null;
          if (home &&
              previous.length == next.length &&
              !previous.asMap().keys.any(
                (i) =>
                    previous[i].tag != next[i].tag ||
                    previous[i].selected != next[i].selected,
              )) {
            _snapshot = current.copyWith(groups: groups);
          } else {
            setState(() => _snapshot = current.copyWith(groups: groups));
          }
          break;
        case 'profile.selection':
          unawaited(_SbrProfileDomain(this)._refreshProfiles());
          break;
        case 'connections.snapshot':
          if (_activeStream != 'connections') return;
          _streamDeliveries++;
          final snapshot = SbrConnectionsSnapshot.fromWire(event.payload);
          final now = DateTime.now();
          final seen = <String>{};
          for (final item in snapshot.connections) {
            seen.add(item.id);
            final total = item.uploadTotal + item.downloadTotal;
            final prev = _connectionPrevTotals[item.id];
            if (prev != null) {
              final seconds = now.difference(prev.$2).inMilliseconds / 1000.0;
              if (seconds > 0.2 && total >= prev.$1) {
                _connectionRates[item.id] = (total - prev.$1) / seconds;
              }
            }
            _connectionPrevTotals[item.id] = (total, now);
          }
          _connectionPrevTotals.removeWhere((id, _) => !seen.contains(id));
          _connectionRates.removeWhere((id, _) => !seen.contains(id));
          setState(() => _connections = snapshot);
          break;
        case 'logs.snapshot':
          if (_activeStream != 'logs') return;
          _streamDeliveries++;
          final logs = SbrLogsSnapshot.fromWire(event.payload);
          setState(() => _logs = logs);
          break;
        case 'remote.snapshot':
          setState(() => _remoteSnapshot = event.payload);
          break;
        case 'stun.snapshot':
          setState(() => _stunSnapshot = event.payload);
          break;
        case 'tailscale.snapshot':
          setState(() => _tailscaleRuntime = event.payload);
          break;
        case 'external.import':
          final text = event.payload['text'];
          final nameHint = event.payload['nameHint'];
          if (text is! String || (nameHint != null && nameHint is! String)) {
            throw const FormatException('Invalid external import payload');
          }
          unawaited(
            _SbrProfileDomain(
              this,
            )._handleSharedText(text, nameHint: nameHint as String?),
          );
          break;
      }
    } catch (error) {
      setState(() => _error = error);
    }
  }

  // System memory pressure / backgrounding: drop decoded icon
  // bitmaps and cached icon bytes; they refetch on demand.
  // Graphics buffers were the dominant PSS share on device.
  @override
  void didHaveMemoryPressure() {
    _releaseUiCaches(clearConnectionRates: true);
    if (_activeStream != 'connections') _connections = null;
    if (_moreRoute != 'logs') _logs = null;
    if (_moreRoute != 'memory') {
      _memoryHistory.clear();
      _memoryCleanResult = null;
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    _foreground = state == AppLifecycleState.resumed;
    if (_foreground && _gpuTrimmed) {
      _gpuTrimmed = false;
      SbrGpuResources.setLimit(SbrGpuResources.foregroundBytes);
    }
    _syncHomeTimer();
    _syncMemoryTimer();
    _syncRuntimeStream();
    if (state == AppLifecycleState.paused ||
        state == AppLifecycleState.hidden ||
        state == AppLifecycleState.detached) {
      if (!_gpuTrimmed) {
        _gpuTrimmed = true;
        SbrGpuResources.setLimit(0);
      }
      // Background: release decoded bitmaps incl. live images and
      // cached icon bytes; all refetch on return.
      _releaseUiCaches();
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _foreground = false;
    _syncRuntimeStream();
    _memoryView++;
    _memoryTimer?.cancel();
    _homeTimer?.cancel();
    _homeTimer = null;
    _meter.dispose();
    _homeSeconds.dispose();
    _todayBytes.dispose();
    _memorySample.dispose();
    _memoryCleaning.dispose();
    unawaited(_events?.cancel());
    _profileEditorController?.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    _syncHomeTimer();
    _syncMemoryTimer();
    _syncRuntimeStream();
    final colors = context.colorScheme;
    final snapshot = _snapshot;
    final selectedProfile = snapshot == null
        ? null
        : snapshot.profiles.profiles
              .where(
                (profile) => profile.id == snapshot.profiles.selectedProfileId,
              )
              .firstOrNull;
    // prism NavigationDock metrics are built in (62 high, 21 edge
    // margin, 28 icon, 10 label); destinations only carry glyph+label.
    // prism_ui ships no home/document/swap glyph, so those are drawn
    // on the same 24 grid: body shapes fill when selected, details
    // become cutouts, lines gain weight.
    // rust-core dock: 首页/代理/工具 only (设置 lives inside 工具).
    // Internal tabs: 0 home, 1 profiles, 2 proxy, 3 more; profiles
    // is reached from the home config capsule.
    const destinations = [
      NavigationDockDestination(
        label: '首页',
        glyph: Glyph([
          GlyphPolyline([
            GlyphVertex(12, 4, 1),
            GlyphVertex(19, 10.5, 1),
            GlyphVertex(19, 20, 1.5),
            GlyphVertex(5, 20, 1.5),
            GlyphVertex(5, 10.5, 1),
          ], closed: true),
          GlyphPolyline([
            GlyphVertex(10, 20),
            GlyphVertex(10, 14.5, 1),
            GlyphVertex(14, 14.5, 1),
            GlyphVertex(14, 20),
          ], role: GlyphRole.detail),
        ]),
      ),
      NavigationDockDestination(
        label: '代理',
        glyph: Glyph([
          GlyphPolyline([
            GlyphVertex(4, 8),
            GlyphVertex(17, 8),
          ], role: GlyphRole.line),
          GlyphPolyline([
            GlyphVertex(14, 5),
            GlyphVertex(17.5, 8, 0.4),
            GlyphVertex(14, 11),
          ], role: GlyphRole.line),
          GlyphPolyline([
            GlyphVertex(20, 16),
            GlyphVertex(7, 16),
          ], role: GlyphRole.line),
          GlyphPolyline([
            GlyphVertex(10, 13),
            GlyphVertex(6.5, 16, 0.4),
            GlyphVertex(10, 19),
          ], role: GlyphRole.line),
        ]),
      ),
      NavigationDockDestination(
        label: '工具',
        glyph: Glyph([
          GlyphBox(4, 4, 10.5, 10.5, 2),
          GlyphBox(13.5, 4, 20, 10.5, 2),
          GlyphBox(4, 13.5, 10.5, 20, 2),
          GlyphBox(13.5, 13.5, 20, 20, 2),
        ]),
      ),
    ];
    final dockIndex = switch (_selectedTab) {
      0 || 1 => 0,
      2 => 1,
      _ => 2,
    };
    // The memory detail is a diagnostic surface. A solid page avoids
    // replaying a full-screen gradient behind every scroll composition while
    // leaving the home and other routes unchanged.
    final memoryDetail = _selectedTab == 3 && _moreRoute == 'memory';
    final pageDecoration = memoryDetail
        ? BoxDecoration(color: SurfaceLevel.page.colorOf(colors))
        : sbrPageDecoration(colors);

    return PopScope<Object?>(
      // Keep the embedded Flutter route alive. Android back is forwarded by
      // FlutterPreviewPage; this scope first unwinds Flutter's own route state.
      canPop: false,
      onPopInvokedWithResult: (didPop, result) {
        if (!didPop) _handleSystemBack();
      },
      child: Surface(
        // FlClash page level: surfaceContainer (tone 94) under
        // surfaceBright cards (98); colors.surface equals the card
        // colour in seeded schemes, so cards vanished (.43).
        color: SurfaceLevel.page.colorOf(colors),
        child: Stack(
          children: [
            Positioned.fill(
              child: SbrGlassBackground(
                decoration: pageDecoration,
                glow: memoryDetail ? null : sbrGradientGlowColor(colors),
              ),
            ),
            SafeArea(
              child: Column(
                children: [
                  // Home/proxy/profiles/tools carry their own rust-core
                  // top rows; only sub-pages and editors get this header.
                  // Every tab-3 sub-page carries its own back row/title.
                  if (_editingProfile != null)
                    Padding(
                      padding: EdgeInsets.fromLTRB(
                        16,
                        (_sectionEditorMode == null &&
                                !_routeRulesEditorMode &&
                                !_inboundsEditorMode &&
                                !_dnsRulesEditorMode &&
                                !_dnsEditorMode &&
                                !_generalEditorMode)
                            ? 6
                            : 14,
                        16,
                        4,
                      ),
                      child: Row(
                        crossAxisAlignment: CrossAxisAlignment.center,
                        children: [
                          SbrGlassButton(
                            child: IconButton(
                              tooltip: '返回',
                              onPressed: _profileDocumentSaving
                                  ? null
                                  : _SbrProfileDomain(this)._closeProfileEditor,
                              icon: Icon(
                                material.Icons.chevron_left_rounded,
                                size: 22,
                                color: colors.onSurface,
                              ),
                            ),
                          ),
                          const SizedBox(width: 12),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  (_sectionEditorMode != null
                                          ? _SbrProfileDomain(
                                              this,
                                            )._sectionTitle(_sectionEditorMode!)
                                          : (_routeRulesEditorMode
                                                ? '路由规则'
                                                : (_dnsRulesEditorMode
                                                      ? 'DNS 规则'
                                                      : (_dnsEditorMode
                                                            ? 'DNS'
                                                            : (_generalEditorMode
                                                                  ? '通用设置'
                                                                  : _editingProfile
                                                                        ?.name))))) ??
                                      switch (_moreRoute) {
                                        'connections' => '连接管理',
                                        'logs' => '运行日志',
                                        'providers' => '节点订阅',
                                        'rulesets' => '规则集',
                                        'groups' => '策略组管理',
                                        'nodes' => '本地节点',
                                        'settings' => '设置',
                                        'traffic' => '流量统计',
                                        'memory' => '内存信息',
                                        'editor' => '可视化编辑器',
                                        _ => '工具',
                                      },
                                  style: TextStyle(
                                    fontSize:
                                        (_sectionEditorMode == null &&
                                            !_routeRulesEditorMode &&
                                            !_inboundsEditorMode &&
                                            !_dnsRulesEditorMode &&
                                            !_dnsEditorMode &&
                                            !_generalEditorMode)
                                        ? 17
                                        : 24,
                                    fontWeight: FontWeight.w700,
                                  ),
                                ),
                                if (!(_sectionEditorMode == null &&
                                    !_routeRulesEditorMode &&
                                    !_inboundsEditorMode &&
                                    !_dnsRulesEditorMode &&
                                    !_dnsEditorMode &&
                                    !_generalEditorMode)) ...[
                                  const SizedBox(height: 3),
                                  Text(
                                    'RsBox  ·  网络代理',
                                    style: TextStyle(
                                      color: colors.onSurfaceVariant,
                                      fontSize: 12,
                                    ),
                                  ),
                                ],
                              ],
                            ),
                          ),
                        ],
                      ),
                    ),
                  Expanded(
                    child: EdgeSwipeBack(
                      // Back is the Android system gesture only
                      // (left-edge left-to-right); it reaches
                      // _handleSystemBack via the root PopScope.
                      onBack: null,
                      child: PageDeck(
                        index: dockIndex,
                        reduced: MediaQuery.disableAnimationsOf(context),
                        fade: sbrTheme.fade,
                        child: KeyedSubtree(
                          key: ValueKey(
                            '$_selectedTab:$_moreRoute:$_homeDetail',
                          ),
                          child: _editingProfile != null
                              ? (_sectionEditorMode != null
                                    ? _SbrProfileDomain(
                                        this,
                                      )._buildSectionEditor(colors)
                                    : (_routeRulesEditorMode
                                          ? _SbrProfileDomain(
                                              this,
                                            )._buildRouteRulesEditor(colors)
                                          : (_inboundsEditorMode
                                                ? _SbrProfileDomain(
                                                    this,
                                                  )._buildInboundsEditor(colors)
                                                : (_dnsRulesEditorMode
                                                      ? _SbrProfileDomain(
                                                          this,
                                                        )._buildDnsRulesEditor(
                                                          colors,
                                                        )
                                                      : (_dnsEditorMode
                                                            ? _SbrProfileDomain(
                                                                this,
                                                              )._buildDnsEditor(
                                                                colors,
                                                              )
                                                            : (_generalEditorMode
                                                                  ? _SbrProfileDomain(
                                                                      this,
                                                                    )._buildGeneralEditor(
                                                                      colors,
                                                                    )
                                                                  : _SbrProfileDomain(
                                                                      this,
                                                                    )._buildProfileEditor(
                                                                      colors,
                                                                    )))))))
                              : _homeDetail != null
                              ? _detailPage()
                              : _selectedTab == 0
                              ? MediaQuery.withClampedTextScaling(
                                  // Compact dashboard labels share a common scale limit.
                                  maxScaleFactor: 1.3,
                                  child: _SbrDashboardPage(this)._buildHome(
                                    colors,
                                    snapshot,
                                    selectedProfile,
                                  ),
                                )
                              : _selectedTab == 1
                              ? _SbrProfilesPage(
                                  this,
                                )._buildProfiles(colors, snapshot)
                              : _selectedTab == 2
                              ? _SbrProxyPage(
                                  this,
                                )._buildProxyGroups(colors, snapshot)
                              : _SbrMorePage(this)._buildMore(colors),
                        ),
                      ),
                    ),
                  ),
                  if (_editingProfile == null &&
                      _homeDetail == null &&
                      _moreRoute != 'theme')
                    _BottomNavigation(
                      destinations: destinations,
                      selectedIndex: dockIndex,
                      onSelected: (i) {
                        if (_moreRoute != null) {
                          unawaited(
                            _SbrMorePage(this)._stopMoreRoute(_moreRoute!),
                          );
                          _moreRoute = null;
                        }
                        setState(() {
                          _selectedTab = switch (i) {
                            0 => 0,
                            1 => 2,
                            _ => 3,
                          };
                        });
                      },
                    ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  void _handleSystemBack() {
    // Sole back entry point (system gesture/button via PopScope):
    // unwind exactly one level; exit only at the home root.
    if (_profileDocumentSaving) return;
    if (_editingProfile != null) {
      _SbrProfileDomain(this)._closeProfileEditor();
      return;
    }
    if (_homeDetail != null) {
      setState(() => _homeDetail = null);
      return;
    }
    if (_selectedTab == 3 && _moreRoute != null) {
      final route = _moreRoute!;
      setState(() {
        _moreRoute = _moreReturnRoute;
        _moreReturnRoute = null;
        if (_moreRoute == null) {
          _selectedTab = _moreReturnTab;
          _moreReturnTab = 3;
        }
      });
      _syncMemoryTimer();
      unawaited(_SbrMorePage(this)._stopMoreRoute(route));
      return;
    }
    if (_selectedTab != 0) {
      setState(() => _selectedTab = 0);
      return;
    }
    // Home root: leave to the launcher. SystemNavigator.pop is a
    // no-op under the cached-engine FlutterFragment host, so ask
    // native to move the task back (VPN service keeps running).
    unawaited(_moveTaskToBack());
  }

  Future<void> _moveTaskToBack() async {
    try {
      await const MethodChannel(
        'sbr/navigation',
      ).invokeMethod<bool>('moveToBack');
    } on MissingPluginException {
      await SystemNavigator.pop();
    }
  }
}
