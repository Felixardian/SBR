import 'dart:async';
import 'dart:convert';

import 'package:flutter/widgets.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
// Prism UI 0.1.3 still targets the in-SDK Material widget types.
// Keep the alias isolated until Prism publishes its material_ui migration.
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart';
import 'package:mobile_scanner/mobile_scanner.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/dns_editor.dart';
import 'package:sbr_flutter_ui/dns_rules_editor.dart';
import 'package:sbr_flutter_ui/inbounds_editor.dart';
import 'package:sbr_flutter_ui/route_rules_editor.dart';
import 'package:sbr_flutter_ui/providers_page.dart';
import 'package:sbr_flutter_ui/rulesets_page.dart';
import 'package:sbr_flutter_ui/nodes_page.dart';
import 'package:sbr_flutter_ui/groups_page.dart';
import 'package:sbr_flutter_ui/system_settings_page.dart';
import 'package:sbr_flutter_ui/legacy_tools_page.dart';

class _QrScannerPage extends material.StatefulWidget {
  const _QrScannerPage();
  @override
  material.State<_QrScannerPage> createState() => _QrScannerPageState();
}

class _QrScannerPageState extends material.State<_QrScannerPage> {
  late final MobileScannerController _controller = MobileScannerController(
    detectionSpeed: DetectionSpeed.noDuplicates,
    formats: const [BarcodeFormat.qrCode],
  );
  bool _delivered = false;

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  void _onDetect(BarcodeCapture capture) {
    if (_delivered) return;
    final value = capture.barcodes.map((item) => item.rawValue)
        .whereType<String>().map((item) => item.trim())
        .firstWhere((item) => item.isNotEmpty, orElse: () => '');
    if (value.isEmpty) return;
    _delivered = true;
    material.Navigator.of(context).pop(value);
  }

  @override
  material.Widget build(material.BuildContext context) => material.Scaffold(
    appBar: material.AppBar(
      title: const Text('扫码导入'),
      leading: material.IconButton(
        tooltip: '取消', icon: const Icon(material.Icons.close),
        onPressed: () => material.Navigator.of(context).pop(),
      ),
    ),
    body: Stack(fit: StackFit.expand, children: [
      MobileScanner(controller: _controller, onDetect: _onDetect),
      IgnorePointer(child: Center(child: Container(
        width: 260, height: 260,
        decoration: BoxDecoration(
          border: Border.all(color: material.Colors.white, width: 3),
          borderRadius: BorderRadius.circular(24),
        ),
      ))),
      const Positioned(left: 24, right: 24, bottom: 32, child: SafeArea(
        child: Text('将二维码放入取景框内，识别后会自动处理配置或节点链接。',
          textAlign: TextAlign.center,
          style: TextStyle(color: material.Colors.white, fontSize: 14,
            shadows: [Shadow(blurRadius: 8, color: material.Colors.black)]),
        ),
      )),
    ]),
  );
}

void main() => runApp(const SbrPreviewApp());

class SbrPreviewApp extends StatelessWidget {
  const SbrPreviewApp({super.key});

  @override
  Widget build(BuildContext context) {
    final theme = ThemeData(
      colorScheme: ColorScheme.fromSeed(
        seedColor: const Color(0xFF007AFF),
        style: ColorStyle.soft,
      ),
    );

    return PrismApp(
      title: 'Singbox R',
      theme: theme,
      darkTheme: theme,
      // ignore: deprecated_member_use
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN'), Locale('en', 'US')],
      debugShowCheckedModeBanner: false,
      builder: (context, child) {
        final size = MediaQuery.sizeOf(context);
        return ViewScope(
          size: size,
          isMobile: size.width < 600,
          child: child!,
        );
      },
      home: const SbrHomePreview(),
    );
  }
}

class SbrHomePreview extends StatefulWidget {
  const SbrHomePreview({super.key});

  @override
  State<SbrHomePreview> createState() => _SbrHomePreviewState();
}

class _SbrHomePreviewState extends State<SbrHomePreview> {
  final SbrBridgeClient _bridge = SbrBridgeClient();
  final SbrSequenceGate _sequenceGate = SbrSequenceGate();
  StreamSubscription<SbrBridgeEvent>? _events;
  SbrHomeSnapshot? _snapshot;
  Object? _error;
  bool _loading = true;
  int _selectedTab = 0;
  final Set<String> _expandedGroups = <String>{};
  String _trafficPeriod = 'today';
  SbrTrafficSnapshot? _traffic;
  Object? _trafficError;
  bool _trafficLoading = true;
  String? _moreRoute;
  SbrConnectionsSnapshot? _connections;
  WireMap? _remoteSnapshot;
  WireMap? _stunSnapshot;
  WireMap? _tailscaleRuntime;
  SbrLogsSnapshot? _logs;
  String _connectionQuery = '';
  String _connectionNetwork = 'all';
  String _logQuery = '';
  String _logLevel = 'all';
  int _trafficRankTab = 0;
  bool _logsPaused = false;
  bool _profileActionBusy = false;
  bool _serviceActionBusy = false;
  String? _selectingNode;
  SbrProfileSummary? _editingProfile;
  bool _generalEditorMode = false;
  bool _dnsEditorMode = false;
  bool _dnsRulesEditorMode = false;
  bool _inboundsEditorMode = false;
  bool _routeRulesEditorMode = false;
  SbrProfileDocument? _profileDocument;
  TextEditingController? _profileEditorController;
  bool _profileDocumentLoading = false;
  bool _profileDocumentSaving = false;
  Object? _profileDocumentError;
  WireMap? _routeRuleMetadata;
  WireMap? _themeSettings;
  WireMap? _dnsRuleMetadata;
  List<SbrLogSummary> _visibleLogs = const [];

  @override
  void initState() {
    super.initState();
    unawaited(_connect());
    unawaited(_loadTraffic(_trafficPeriod));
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
    if (_serviceActionBusy || status == null || status == 'Starting' || status == 'Stopping') {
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
    return unit == 0 ? '${value.toStringAsFixed(0)} ${units[unit]}'
        : '${value.toStringAsFixed(1)} ${units[unit]}';
  }

  void _applyEvent(SbrBridgeEvent event) {
    if (!_sequenceGate.accept(event) || !mounted) return;
    final current = _snapshot;
    if (current == null) return;
    try {
      switch (event.name) {
        case 'runtime.status':
          final status = event.payload['status'];
          if (status is! String ||
              !const {'Stopped', 'Starting', 'Started', 'Stopping'}
                  .contains(status)) {
            throw FormatException('Invalid runtime.status event payload');
          }
          setState(() => _snapshot = current.copyWith(runtimeStatus: status));
          break;
        case 'groups.snapshot':
          final groups = SbrGroupsSnapshot.fromWire(event.payload);
          setState(() => _snapshot = current.copyWith(groups: groups));
          break;
        case 'profile.selection':
          unawaited(_refreshProfiles());
          break;
        case 'connections.snapshot':
          setState(() => _connections = SbrConnectionsSnapshot.fromWire(event.payload));
          break;
        case 'logs.snapshot':
          final logs = SbrLogsSnapshot.fromWire(event.payload);
          setState(() { _logs = logs; if (!_logsPaused) _visibleLogs = logs.logs; });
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
          unawaited(_handleSharedText(text, nameHint: nameHint as String?));
          break;
      }
    } catch (error) {
      setState(() => _error = error);
    }
  }

  Future<String?> _askProfileText(String title, String initial) async {
    final controller = TextEditingController(text: initial);
    try {
      return await material.showDialog<String>(
        context: context,
        builder: (dialogContext) => material.AlertDialog(
          title: Text(title),
          content: material.TextField(
            controller: controller,
            autofocus: true,
            decoration: const material.InputDecoration(border: material.OutlineInputBorder()),
          ),
          actions: [
            material.TextButton(
              onPressed: () => Navigator.pop(dialogContext),
              child: const Text('取消'),
            ),
            material.TextButton(
              onPressed: () => Navigator.pop(dialogContext, controller.text.trim()),
              child: const Text('确定'),
            ),
          ],
        ),
      );
    } finally {
      controller.dispose();
    }
  }

  Future<void> _runProfileAction(
    Future<SbrProfilesSnapshot> Function() action,
  ) async {
    if (_profileActionBusy) return;
    setState(() => _profileActionBusy = true);
    try {
      final profiles = await action();
      if (!mounted || _snapshot == null) return;
      setState(() => _snapshot = _snapshot!.copyWith(profiles: profiles));
    } catch (error) {
      if (mounted) setState(() => _error = error);
    } finally {
      if (mounted) setState(() => _profileActionBusy = false);
    }
  }

  Future<void> _createProfile() async {
    final name = await _askProfileText('新建本地配置', '新配置');
    if (name == null || name.isEmpty) return;
    await _runProfileAction(() => _bridge.createProfile(name));
  }

  Future<void> _importProfileFile() async {
    if (_profileActionBusy) return;
    setState(() => _profileActionBusy = true);
    try {
      final result = await _bridge.importProfileFile();
      if (!mounted || result['imported'] != true || _snapshot == null) return;
      final profiles = SbrProfilesSnapshot.fromWire(result['profiles']);
      setState(() => _snapshot = _snapshot!.copyWith(profiles: profiles));
    } catch (error) {
      if (mounted) setState(() => _error = error);
    } finally {
      if (mounted) setState(() => _profileActionBusy = false);
    }
  }

  Future<void> _scanAndImportProfile() async {
    if (_profileActionBusy) return;
    final text = await material.Navigator.of(context).push<String>(
      material.MaterialPageRoute<String>(builder: (_) => const _QrScannerPage()),
    );
    if (text == null || text.trim().isEmpty || !mounted) return;
    await _handleSharedText(text);
  }

  Future<void> _handleSharedText(String text, {String? nameHint}) async {
    if (_profileActionBusy || text.trim().isEmpty) return;
    setState(() => _profileActionBusy = true);
    try {
      final imported = await _bridge.importSharedText(text, nameHint: nameHint);
      if (!mounted) return;
      if (imported['kind'] == 'profiles') {
        final profiles = SbrProfilesSnapshot.fromWire(imported['profiles']);
        setState(() => _snapshot = _snapshot?.copyWith(profiles: profiles));
        return;
      }
      if (imported['kind'] != 'nodes') throw const FormatException('未知的扫码导入结果');
      final nodes = (imported['nodes'] as List? ?? const [])
          .whereType<Map>().map((node) => Map<String, Object?>.from(node)).toList();
      final confirmed = await material.showDialog<bool>(
        context: context,
        builder: (dialogContext) => material.AlertDialog(
          title: Text('识别到 ${nodes.length} 个节点'),
          content: SizedBox(
            width: double.maxFinite, height: 280,
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              if ((imported['skipped'] as int? ?? 0) > 0)
                Text('另有 ${imported['skipped']} 项无法识别，将跳过。'),
              const SizedBox(height: 8),
              Expanded(child: ListView.builder(
                itemCount: nodes.length,
                itemBuilder: (_, index) => material.ListTile(
                  dense: true,
                  title: Text(nodes[index]['tag']?.toString() ?? '未命名节点'),
                  subtitle: Text(nodes[index]['type']?.toString() ?? '未知类型'),
                ),
              )),
            ]),
          ),
          actions: [
            material.TextButton(
              onPressed: () => material.Navigator.pop(dialogContext, false),
              child: const Text('取消'),
            ),
            material.FilledButton(
              onPressed: () => material.Navigator.pop(dialogContext, true),
              child: const Text('导入到当前配置'),
            ),
          ],
        ),
      );
      if (confirmed != true || !mounted) return;
      final id = _snapshot?.profiles.selectedProfileId;
      if (id == null || id < 0) throw StateError('请先创建或选择一个配置');
      final document = await _bridge.getProfileDocument(id);
      final profiles = await _bridge.importNodeLinks(
        profileId: id, revision: document.revision, text: text,
      );
      if (mounted && _snapshot != null) setState(() => _snapshot = _snapshot!.copyWith(profiles: profiles));
    } catch (error) {
      if (mounted) setState(() => _error = error);
    } finally {
      if (mounted) setState(() => _profileActionBusy = false);
    }
  }



  Future<void> _importProfileUrl() async {
    final url = await _askProfileText('导入远程配置 URL', 'https://');
    if (url == null || url.isEmpty) return;
    final uri = Uri.tryParse(url);
    if (uri == null || !{'http', 'https'}.contains(uri.scheme) || uri.host.isEmpty) {
      if (mounted) setState(() => _error = const FormatException('请输入有效的 HTTP(S) URL'));
      return;
    }
    await _runProfileAction(() => _bridge.importProfileUrl(
      name: uri.host,
      url: url,
    ));
  }

  Future<void> _renameProfile(SbrProfileSummary profile) async {
    final name = await _askProfileText('重命名配置', profile.name);
    if (name == null || name.isEmpty || name == profile.name) return;
    await _runProfileAction(() => _bridge.renameProfile(profile.id, name));
  }

  Future<void> _copyProfile(SbrProfileSummary profile) async {
    final name = await _askProfileText('复制配置', '${profile.name} 副本');
    if (name == null || name.isEmpty) return;
    await _runProfileAction(() => _bridge.copyProfile(profile.id, name));
  }

  Future<void> _deleteProfile(SbrProfileSummary profile) async {
    final confirmed = await material.showDialog<bool>(
      context: context,
      builder: (dialogContext) => material.AlertDialog(
        title: const Text('删除配置'),
        content: Text('确定删除“${profile.name}”？此操作不可撤销。'),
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
    if (confirmed == true) {
      await _runProfileAction(() => _bridge.deleteProfile(profile.id));
    }
  }

  Future<void> _openGeneralEditor(SbrProfileSummary profile) async {
    _profileEditorController?.dispose();
    setState(() {
      _editingProfile = profile;
      _generalEditorMode = true;
      _profileDocument = null;
      _profileEditorController = null;
      _profileDocumentLoading = true;
      _profileDocumentSaving = false;
      _profileDocumentError = null;
    });
    try {
      final document = await _bridge.getProfileDocument(profile.id);
      if (!mounted || _editingProfile?.id != profile.id) return;
      setState(() {
        _profileDocument = document;
        _profileDocumentLoading = false;
      });
    } catch (error) {
      if (!mounted || _editingProfile?.id != profile.id) return;
      setState(() {
        _profileDocumentError = error;
        _profileDocumentLoading = false;
      });
    }
  }

  Future<void> _saveGeneralOptions(WireMap fields) async {
    final profile = _editingProfile;
    final document = _profileDocument;
    if (profile == null || document == null || _profileDocumentSaving || fields.isEmpty) return;
    setState(() {
      _profileDocumentSaving = true;
      _profileDocumentError = null;
    });
    try {
      final profiles = await _bridge.saveGeneralOptions(
        id: profile.id,
        revision: document.revision,
        fields: fields,
      );
      if (!mounted) return;
      if (_snapshot != null) {
        setState(() => _snapshot = _snapshot!.copyWith(profiles: profiles));
      }
      _closeProfileEditor();
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _profileDocumentError = error;
        _profileDocumentSaving = false;
      });
    }
  }

  Future<void> _openDnsEditor() async {
    final snapshot = _snapshot;
    final profiles = snapshot?.profiles.profiles ?? const <SbrProfileSummary>[];
    final profile = profiles.where((item) => item.id == snapshot?.profiles.selectedProfileId).firstOrNull;
    if (profile == null) {
      setState(() => _error = StateError('请先选择一个配置'));
      return;
    }
    _profileEditorController?.dispose();
    setState(() {
      _editingProfile = profile;
      _generalEditorMode = false;
      _dnsEditorMode = true;
      _profileDocument = null;
      _profileEditorController = null;
      _profileDocumentLoading = true;
      _profileDocumentSaving = false;
      _profileDocumentError = null;
    });
    await _reloadDnsDocument(profile);
  }


  Future<void> _openRouteRulesEditor() async {
    final snapshot = _snapshot;
    final profiles = snapshot?.profiles.profiles ?? const <SbrProfileSummary>[];
    final profile = profiles.where((item) => item.id == snapshot?.profiles.selectedProfileId).firstOrNull;
    if (profile == null) { setState(() => _error = StateError('请先选择一个配置')); return; }
    _profileEditorController?.dispose();
    setState(() {
      _editingProfile = profile; _generalEditorMode = false; _dnsEditorMode = false;
      _dnsRulesEditorMode = false; _inboundsEditorMode = false; _routeRulesEditorMode = true;
      _profileDocument = null; _profileEditorController = null; _profileDocumentLoading = true;
      _profileDocumentSaving = false; _profileDocumentError = null;
      _routeRuleMetadata = null;
    });
    try {
      final document = await _bridge.getProfileDocument(profile.id);
      final metadata = await _bridge.getRuleMetadata(id: profile.id, kind: 'route');
      if (!mounted || _editingProfile?.id != profile.id || !_routeRulesEditorMode) return;
      setState(() { _profileDocument = document; _routeRuleMetadata = metadata; _profileDocumentLoading = false; });
    } catch (error) {
      if (!mounted || _editingProfile?.id != profile.id || !_routeRulesEditorMode) return;
      setState(() { _profileDocumentError = error; _profileDocumentLoading = false; });
    }
  }

  Future<void> _saveRouteRulesContent(String content) async {
    final profile = _editingProfile; final document = _profileDocument;
    if (profile == null || document == null || _profileDocumentSaving) return;
    try {
      final decoded = jsonDecode(content);
      if (decoded is! Map<String, dynamic> || decoded['route'] is! Map || decoded['route']['rules'] is! List) {
        throw const FormatException('route.rules 必须是数组');
      }
    } catch (error) { if (mounted) setState(() => _profileDocumentError = error); return; }
    setState(() { _profileDocumentSaving = true; _profileDocumentError = null; });
    try {
      final profiles = await _bridge.saveProfileContent(id: profile.id, content: content, revision: document.revision);
      if (!mounted) return;
      if (_snapshot != null) setState(() => _snapshot = _snapshot!.copyWith(profiles: profiles));
      final refreshed = await _bridge.getProfileDocument(profile.id);
      final metadata = await _bridge.getRuleMetadata(id: profile.id, kind: 'route');
      if (!mounted || _editingProfile?.id != profile.id || !_routeRulesEditorMode) return;
      setState(() { _profileDocument = refreshed; _routeRuleMetadata = metadata; _profileDocumentSaving = false; });
    } catch (error) {
      if (!mounted) return;
      setState(() { _profileDocumentError = error; _profileDocumentSaving = false; });
    }
  }

  Future<void> _openInboundsEditor() async {
    final snapshot = _snapshot;
    final profiles = snapshot?.profiles.profiles ?? const <SbrProfileSummary>[];
    final profile = profiles.where((item) => item.id == snapshot?.profiles.selectedProfileId).firstOrNull;
    if (profile == null) {
      setState(() => _error = StateError('请先选择一个配置'));
      return;
    }
    _profileEditorController?.dispose();
    setState(() {
      _editingProfile = profile;
      _generalEditorMode = false;
      _dnsEditorMode = false;
      _dnsRulesEditorMode = false;
      _inboundsEditorMode = true;
      _profileDocument = null;
      _profileEditorController = null;
      _profileDocumentLoading = true;
      _profileDocumentSaving = false;
      _profileDocumentError = null;
    });
    try {
      final document = await _bridge.getProfileDocument(profile.id);
      if (!mounted || _editingProfile?.id != profile.id || !_inboundsEditorMode) return;
      setState(() { _profileDocument = document; _profileDocumentLoading = false; });
    } catch (error) {
      if (!mounted || _editingProfile?.id != profile.id) return;
      setState(() { _profileDocumentError = error; _profileDocumentLoading = false; });
    }
  }

  Future<void> _saveInboundsContent(String content) async {
    final profile = _editingProfile;
    final document = _profileDocument;
    if (profile == null || document == null || _profileDocumentSaving) return;
    try {
      final decoded = jsonDecode(content);
      if (decoded is! Map<String, dynamic> || decoded['inbounds'] is! List) {
        throw const FormatException('inbounds 必须是数组');
      }
    } catch (error) {
      setState(() => _profileDocumentError = error);
      return;
    }
    setState(() { _profileDocumentSaving = true; _profileDocumentError = null; });
    try {
      final profiles = await _bridge.saveProfileContent(
        id: profile.id, content: content, revision: document.revision,
      );
      if (!mounted) return;
      if (_snapshot != null) setState(() => _snapshot = _snapshot!.copyWith(profiles: profiles));
      final refreshed = await _bridge.getProfileDocument(profile.id);
      if (!mounted || _editingProfile?.id != profile.id || !_inboundsEditorMode) return;
      setState(() { _profileDocument = refreshed; _profileDocumentSaving = false; });
    } catch (error) {
      if (!mounted) return;
      setState(() { _profileDocumentError = error; _profileDocumentSaving = false; });
    }
  }

  Future<void> _openDnsRulesEditor() async {
    final snapshot = _snapshot;
    final profiles = snapshot?.profiles.profiles ?? const <SbrProfileSummary>[];
    final profile = profiles.where((item) => item.id == snapshot?.profiles.selectedProfileId).firstOrNull;
    if (profile == null) {
      setState(() => _error = StateError('请先选择一个配置'));
      return;
    }
    _profileEditorController?.dispose();
    setState(() {
      _editingProfile = profile;
      _generalEditorMode = false;
      _dnsEditorMode = false;
      _dnsRulesEditorMode = true;
      _profileDocument = null;
      _profileEditorController = null;
      _profileDocumentLoading = true;
      _profileDocumentSaving = false;
      _profileDocumentError = null;
      _dnsRuleMetadata = null;
    });
    try {
      final document = await _bridge.getProfileDocument(profile.id);
      final metadata = await _bridge.getRuleMetadata(id: profile.id, kind: 'dns');
      if (!mounted || _editingProfile?.id != profile.id || !_dnsRulesEditorMode) return;
      setState(() {
        _profileDocument = document;
        _dnsRuleMetadata = metadata;
        _profileDocumentLoading = false;
      });
    } catch (error) {
      if (!mounted || _editingProfile?.id != profile.id) return;
      setState(() {
        _profileDocumentError = error;
        _profileDocumentLoading = false;
      });
    }
  }

  Future<void> _saveDnsRulesContent(String content) async {
    final profile = _editingProfile;
    final document = _profileDocument;
    if (profile == null || document == null || _profileDocumentSaving) return;
    try {
      final decoded = jsonDecode(content);
      if (decoded is! Map<String, dynamic>) throw const FormatException('配置根节点必须是 JSON 对象');
      final dns = decoded['dns'];
      if (dns is! Map || dns['rules'] is! List) throw const FormatException('DNS rules 必须是数组');
    } catch (error) {
      setState(() => _profileDocumentError = error);
      return;
    }
    setState(() {
      _profileDocumentSaving = true;
      _profileDocumentError = null;
    });
    try {
      final profiles = await _bridge.saveProfileContent(
        id: profile.id, content: content, revision: document.revision,
      );
      if (!mounted) return;
      if (_snapshot != null) setState(() => _snapshot = _snapshot!.copyWith(profiles: profiles));
      final refreshed = await _bridge.getProfileDocument(profile.id);
      final metadata = await _bridge.getRuleMetadata(id: profile.id, kind: 'dns');
      if (!mounted || _editingProfile?.id != profile.id || !_dnsRulesEditorMode) return;
      setState(() {
        _profileDocument = refreshed;
        _dnsRuleMetadata = metadata;
        _profileDocumentSaving = false;
      });
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _profileDocumentError = error;
        _profileDocumentSaving = false;
      });
    }
  }

  Future<void> _saveDnsDocumentContent(String content) async {
    final profile=_editingProfile;
    final document=_profileDocument;
    if(profile==null||document==null||_profileDocumentSaving)return;
    try {
      final decoded=jsonDecode(content);
      if(decoded is! Map<String,dynamic>)throw const FormatException('配置根节点必须是 JSON 对象');
    } catch(error) {
      if(mounted)setState(()=>_profileDocumentError=error);
      return;
    }
    setState((){_profileDocumentSaving=true;_profileDocumentError=null;});
    try {
      final profiles=await _bridge.saveProfileContent(
        id:profile.id,content:content,revision:document.revision,
      );
      if(!mounted)return;
      if(_snapshot!=null)setState(()=>_snapshot=_snapshot!.copyWith(profiles:profiles));
      final refreshed=await _bridge.getProfileDocument(profile.id);
      if(!mounted)return;
      setState((){
        if(_editingProfile?.id==profile.id&&_dnsEditorMode)_profileDocument=refreshed;
        _profileDocumentSaving=false;
      });
    } catch(error) {
      if(mounted)setState((){_profileDocumentError=error;_profileDocumentSaving=false;});
    }
  }

  Future<void> _reloadDnsDocument(SbrProfileSummary profile) async {
    try {
      final document = await _bridge.getProfileDocument(profile.id);
      if (!mounted || _editingProfile?.id != profile.id || !_dnsEditorMode) return;
      setState(() {
        _profileDocument = document;
        _profileDocumentLoading = false;
        _profileDocumentSaving = false;
      });
    } catch (error) {
      if (!mounted || _editingProfile?.id != profile.id) return;
      setState(() {
        _profileDocumentError = error;
        _profileDocumentLoading = false;
        _profileDocumentSaving = false;
      });
    }
  }

  Future<void> _finishDnsMutation(Future<SbrProfilesSnapshot> Function() action) async {
    final profile = _editingProfile;
    final document = _profileDocument;
    if (profile == null || document == null || _profileDocumentSaving) return;
    setState(() {
      _profileDocumentSaving = true;
      _profileDocumentError = null;
    });
    try {
      final profiles = await action();
      if (!mounted) return;
      if (_snapshot != null) setState(() => _snapshot = _snapshot!.copyWith(profiles: profiles));
      await _reloadDnsDocument(profile);
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _profileDocumentError = error;
        _profileDocumentSaving = false;
      });
    }
  }

  Future<void> _saveDnsOptions(WireMap fields) async {
    final profile = _editingProfile;
    final document = _profileDocument;
    if (profile == null || document == null || fields.isEmpty) return;
    await _finishDnsMutation(() => _bridge.saveDnsOptions(
      id: profile.id, revision: document.revision, fields: fields));
  }

  Future<void> _saveDnsServer(int? index, String type, WireMap fields) async {
    final profile = _editingProfile;
    final document = _profileDocument;
    if (profile == null || document == null) return;
    await _finishDnsMutation(() => _bridge.saveDnsServer(
      id: profile.id, revision: document.revision, index: index, type: type, fields: fields));
  }

  Future<void> _deleteDnsServer(int index) async {
    final profile = _editingProfile;
    final document = _profileDocument;
    if (profile == null || document == null) return;
    await _finishDnsMutation(() => _bridge.deleteDnsServer(
      id: profile.id, revision: document.revision, index: index));
  }

  Future<void> _toggleRuleEnabled(
    String kind,int? rawIndex,int? disabledIndex,bool enabled,
    String ruleJson,String remark,
  ) async {
    final profile=_editingProfile,document=_profileDocument;
    if(profile==null||document==null||_profileDocumentSaving)return;
    setState(()=>_profileDocumentSaving=true);
    try {
      final result=await _bridge.setRuleEnabled(
        id:profile.id,revision:document.revision,kind:kind,enabled:enabled,
        rawIndex:rawIndex,disabledIndex:disabledIndex,ruleJson:ruleJson,remark:remark,
      );
      final profiles=SbrProfilesSnapshot.fromWire(result['profiles']);
      final refreshed=await _bridge.getProfileDocument(profile.id);
      final metadata=await _bridge.getRuleMetadata(id:profile.id,kind:kind);
      if(!mounted)return;
      setState((){
        if(_snapshot!=null)_snapshot=_snapshot!.copyWith(profiles:profiles);
        _profileDocument=refreshed;
        if(kind=='route')_routeRuleMetadata=metadata;else _dnsRuleMetadata=metadata;
        _profileDocumentSaving=false;
      });
    } catch(error) {
      if(mounted)setState(()=>_profileDocumentSaving=false);
      if(mounted)setState(()=>_profileDocumentError=error);
    }
  }

  Future<void> _saveRuleRemark(String kind,String ruleJson,String remark) async {
    final profile=_editingProfile;
    if(profile==null)return;
    try {
      await _bridge.saveRuleRemark(kind:kind,ruleJson:ruleJson,remark:remark);
      final metadata=await _bridge.getRuleMetadata(id:profile.id,kind:kind);
      if(!mounted)return;
      setState(() {
        if(kind=='route') _routeRuleMetadata=metadata; else _dnsRuleMetadata=metadata;
      });
    } catch(error) {
      if(mounted)setState(()=>_profileDocumentError=error);
    }
  }

  Future<void> _deleteDisabledRule(String kind,int disabledIndex,String ruleJson) async {
    final profile=_editingProfile;
    if(profile==null)return;
    try {
      await _bridge.deleteDisabledRule(kind:kind,disabledIndex:disabledIndex,ruleJson:ruleJson);
      final metadata=await _bridge.getRuleMetadata(id:profile.id,kind:kind);
      if(!mounted)return;
      setState(()=>kind=='route'?_routeRuleMetadata=metadata:_dnsRuleMetadata=metadata);
    } catch(error) {
      if(mounted)setState(()=>_profileDocumentError=error);
    }
  }

  Future<void> _openProfileEditor(SbrProfileSummary profile) async {
    _profileEditorController?.dispose();
    setState(() {
      _editingProfile = profile;
      _profileDocument = null;
      _profileEditorController = null;
      _profileDocumentLoading = true;
      _profileDocumentSaving = false;
      _profileDocumentError = null;
    });
    try {
      final document = await _bridge.getProfileDocument(profile.id);
      if (!mounted || _editingProfile?.id != profile.id) return;
      setState(() {
        _profileDocument = document;
        _profileEditorController = TextEditingController(text: document.content);
        _profileDocumentLoading = false;
      });
    } catch (error) {
      if (!mounted || _editingProfile?.id != profile.id) return;
      setState(() {
        _profileDocumentError = error;
        _profileDocumentLoading = false;
      });
    }
  }

  void _closeProfileEditor() {
    _profileEditorController?.dispose();
    setState(() {
      _editingProfile = null;
      _generalEditorMode = false;
      _dnsEditorMode = false;
      _dnsRulesEditorMode = false;
      _inboundsEditorMode = false;
      _routeRulesEditorMode = false;
      _profileDocument = null;
      _profileEditorController = null;
      _profileDocumentError = null;
      _profileDocumentLoading = false;
      _profileDocumentSaving = false;
    });
  }

  Future<void> _reloadProfileDocument() async {
    final profile = _editingProfile;
    if (profile != null) await _openProfileEditor(profile);
  }

  Future<void> _saveProfileDocument() async {
    final profile = _editingProfile;
    final document = _profileDocument;
    final controller = _profileEditorController;
    if (profile == null || document == null || controller == null || _profileDocumentSaving) return;
    final content = controller.text;
    try {
      final decoded = jsonDecode(content);
      if (decoded is! Map<String, dynamic>) {
        throw const FormatException('配置根节点必须是 JSON 对象');
      }
    } catch (error) {
      setState(() => _profileDocumentError = error);
      return;
    }
    setState(() {
      _profileDocumentSaving = true;
      _profileDocumentError = null;
    });
    try {
      final profiles = await _bridge.saveProfileContent(
        id: profile.id,
        content: content,
        revision: document.revision,
      );
      if (!mounted) return;
      if (_snapshot != null) {
        setState(() => _snapshot = _snapshot!.copyWith(profiles: profiles));
      }
      _closeProfileEditor();
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _profileDocumentError = error;
        _profileDocumentSaving = false;
      });
    }
  }

  Widget _buildGeneralEditor(dynamic colors) {
    final document = _profileDocument;
    if (_profileDocumentLoading) return _emptyPanel('正在读取配置文件…', colors);
    if (document == null) return _emptyPanel('无法读取配置文件', colors);
    return GeneralConfigEditor(
      key: ValueKey('general-' + (_editingProfile?.id.toString() ?? '')),
      content: document.formatted,
      saving: _profileDocumentSaving,
      onSave: _saveGeneralOptions,
    );
  }


  Widget _buildRouteRulesEditor(dynamic colors) {
    final document = _profileDocument;
    if (_profileDocumentLoading) return _emptyPanel('正在读取路由规则…', colors);
    if (document == null) return _emptyPanel('无法读取配置文件', colors);
    return RouteRulesEditor(key: ValueKey('route-rules-' + (_editingProfile?.id.toString() ?? '') + '-' + document.revision), content: document.formatted, saving: _profileDocumentSaving, metadata: _routeRuleMetadata ?? const {}, onSave: _saveRouteRulesContent, onToggleEnabled: (rawIndex, disabledIndex, enabled, ruleJson, remark) => _toggleRuleEnabled('route', rawIndex, disabledIndex, enabled, ruleJson, remark), onSaveRemark: (ruleJson, remark) => _saveRuleRemark('route', ruleJson, remark), onDeleteDisabled: (disabledIndex, ruleJson) => _deleteDisabledRule('route', disabledIndex, ruleJson));
  }

  Widget _buildInboundsEditor(dynamic colors) {
    final document = _profileDocument;
    if (_profileDocumentLoading) return _emptyPanel('正在读取入站配置…', colors);
    if (document == null) return _emptyPanel('无法读取配置文件', colors);
    return InboundsEditor(
      key: ValueKey('inbounds-' + (_editingProfile?.id.toString() ?? '') + '-' + document.revision),
      content: document.formatted,
      saving: _profileDocumentSaving,
      onSave: _saveInboundsContent,
    );
  }

  Widget _buildDnsRulesEditor(dynamic colors) {
    final document = _profileDocument;
    if (_profileDocumentLoading) return _emptyPanel('正在读取 DNS 规则…', colors);
    if (document == null) return _emptyPanel('无法读取配置文件', colors);
    return DnsRulesEditor(
      key: ValueKey('dns-rules-' + (_editingProfile?.id.toString() ?? '') + '-' + document.revision),
      content: document.formatted,
      saving: _profileDocumentSaving,
      metadata: _dnsRuleMetadata ?? const {},
      onSave: _saveDnsRulesContent,
      onToggleEnabled: (rawIndex, disabledIndex, enabled, ruleJson, remark) => _toggleRuleEnabled('dns', rawIndex, disabledIndex, enabled, ruleJson, remark),
      onSaveRemark: (ruleJson, remark) => _saveRuleRemark('dns', ruleJson, remark),
      onDeleteDisabled: (disabledIndex, ruleJson) => _deleteDisabledRule('dns', disabledIndex, ruleJson),
    );
  }

  Widget _buildDnsEditor(dynamic colors) {
    final document = _profileDocument;
    if (_profileDocumentLoading) return _emptyPanel('正在读取 DNS 配置…', colors);
    if (document == null) return _emptyPanel('无法读取配置文件', colors);
    return DnsConfigEditor(
      key: ValueKey('dns-' + (_editingProfile?.id.toString() ?? '') + '-' + document.revision),
      content: document.formatted,
      saving: _profileDocumentSaving,
      onSaveOptions: _saveDnsOptions,
      onSaveServer: _saveDnsServer,
      onDeleteServer: _deleteDnsServer,
      onSaveContent: _saveDnsDocumentContent,
    );
  }

  Widget _buildProfileEditor(dynamic colors) {
    final profile = _editingProfile;
    final document = _profileDocument;
    final controller = _profileEditorController;
    return ListView(
      key: const PageStorageKey('profile-json-editor'),
      padding: const EdgeInsets.fromLTRB(18, 4, 18, 28),
      children: [
        Row(
          children: [
            Expanded(
              child: Text(profile?.name ?? '配置编辑',
                  style: const TextStyle(fontSize: 17, fontWeight: FontWeight.w600)),
            ),
            material.TextButton(
              onPressed: _profileDocumentLoading || _profileDocumentSaving
                  ? null
                  : _reloadProfileDocument,
              child: const Text('重新载入'),
            ),
            const SizedBox(width: 4),
            material.FilledButton(
              onPressed: document == null || _profileDocumentSaving
                  ? null
                  : _saveProfileDocument,
              child: _profileDocumentSaving
                  ? const SizedBox(width: 16, height: 16,
                      child: material.CircularProgressIndicator(strokeWidth: 2))
                  : const Text('保存'),
            ),
          ],
        ),
        const SizedBox(height: 8),
        if (_profileDocumentLoading)
          _emptyPanel('正在读取配置文件…', colors)
        else if (controller == null || document == null)
          _emptyPanel('无法读取配置文件', colors)
        else ...[
          Text(
            '原始 JSON · revision ${document.revision.substring(0, document.revision.length > 12 ? 12 : document.revision.length)}',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 11),
          ),
          const SizedBox(height: 10),
          Surface(
            color: colors.surfaceContainer,
            child: Padding(
              padding: const EdgeInsets.all(10),
              child: material.TextField(
                controller: controller,
                minLines: 18,
                maxLines: null,
                keyboardType: TextInputType.multiline,
                autocorrect: false,
                enableSuggestions: false,
                style: const TextStyle(
                  fontFamily: 'monospace',
                  fontSize: 12,
                  height: 1.45,
                ),
                decoration: const material.InputDecoration(
                  border: material.InputBorder.none,
                  hintText: '配置 JSON',
                  isDense: true,
                ),
              ),
            ),
          ),
          const SizedBox(height: 12),
          Text(
            '保存会校验 JSON，并使用读取时的 revision 做并发保护；如果配置在编辑期间被其他操作修改，保存会被拒绝，不会覆盖新内容。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
          ),
        ],
        if (_profileDocumentError != null) ...[
          const SizedBox(height: 12),
          Text('配置操作失败：$_profileDocumentError',
              style: TextStyle(color: colors.error, fontSize: 12)),
        ],
      ],
    );
  }

  Future<void> _refreshProfiles() async {
    try {
      final profiles = await _bridge.getProfilesSnapshot();
      if (!mounted || _snapshot == null) return;
      setState(() => _snapshot = _snapshot!.copyWith(profiles: profiles));
    } catch (error) {
      if (mounted) setState(() => _error = error);
    }
  }

  @override
  void dispose() {
    unawaited(_events?.cancel());
    _profileEditorController?.dispose();
    super.dispose();
  }

  String _statusLabel(String status) => switch (status) {
        'Started' => '运行中',
        'Starting' => '正在启动',
        'Stopping' => '正在停止',
        _ => '未运行',
      };

  @override
  Widget build(BuildContext context) {
    final colors = context.colorScheme;
    final snapshot = _snapshot;
    final selectedProfile = snapshot == null
        ? null
        : snapshot.profiles.profiles
            .where((profile) => profile.id == snapshot.profiles.selectedProfileId)
            .firstOrNull;
    const destinations = [
      ('首页', '⌂'),
      ('配置', '▤'),
      ('代理', '⇄'),
      ('更多', '•••'),
    ];

    return PopScope<Object?>(
      // Keep the embedded Flutter route alive. Android back is forwarded by
      // FlutterPreviewPage; this scope first unwinds Flutter's own route state.
      canPop: false,
      onPopInvokedWithResult: (didPop, result) {
        if (!didPop) _handleSystemBack();
      },
      child: Surface(
      color: colors.surface,
      child: SafeArea(
        child: Column(
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(22, 18, 22, 14),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.center,
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          (_routeRulesEditorMode ? '路由规则' : (_dnsRulesEditorMode ? 'DNS 规则' : (_dnsEditorMode ? 'DNS' : (_generalEditorMode ? '通用设置' : _editingProfile?.name)))) ??
                              (_selectedTab == 3 && _moreRoute != null
                                  ? (_moreRoute == 'connections' ? '连接管理' : (_moreRoute == 'logs' ? '运行日志' : (_moreRoute == 'providers' ? '节点订阅' : '规则集')))
                                  : destinations[_selectedTab].$1),
                          style: const TextStyle(
                            fontSize: 30,
                            fontWeight: FontWeight.w700,
                            letterSpacing: -0.8,
                          ),
                        ),
                        const SizedBox(height: 3),
                        Text(
                          'Singbox R  ·  网络代理',
                          style: TextStyle(
                            color: colors.onSurfaceVariant,
                            fontSize: 12,
                          ),
                        ),
                      ],
                    ),
                  ),
                  if (_editingProfile != null)
                    material.IconButton(
                      tooltip: '返回配置列表',
                      onPressed: _profileDocumentSaving ? null : _closeProfileEditor,
                      icon: const Icon(material.Icons.arrow_back),
                    )
                  else if (_selectedTab == 0)
                    GestureDetector(
                      onTap: _connect,
                      child: Padding(
                        padding: const EdgeInsets.all(8),
                        child: Text('刷新',
                            style: TextStyle(color: colors.primary)),
                      ),
                    ),
                ],
              ),
            ),
            Expanded(
              child: AnimatedSwitcher(
                duration: const Duration(milliseconds: 220),
                child: KeyedSubtree(
                  key: ValueKey('$_selectedTab:$_moreRoute'),
                  child: _editingProfile != null
                      ? (_routeRulesEditorMode ? _buildRouteRulesEditor(colors) : (_inboundsEditorMode ? _buildInboundsEditor(colors) : (_dnsRulesEditorMode ? _buildDnsRulesEditor(colors) : (_dnsEditorMode ? _buildDnsEditor(colors) : (_generalEditorMode ? _buildGeneralEditor(colors) : _buildProfileEditor(colors))))))
                      : _selectedTab == 0
                          ? _buildHome(colors, snapshot, selectedProfile)
                      : _selectedTab == 1
                          ? _buildProfiles(colors, snapshot)
                          : _selectedTab == 2
                              ? _buildProxyGroups(colors, snapshot)
                              : _buildMore(colors),
                ),
              ),
            ),
            if (_editingProfile == null)
            Container(
              padding: const EdgeInsets.fromLTRB(8, 8, 8, 6),
              decoration: BoxDecoration(
                color: colors.surface,
                border: Border(
                  top: BorderSide(
                    color: colors.outlineVariant.withValues(alpha: 0.45),
                  ),
                ),
              ),
              child: Row(
                children: [
                  for (var i = 0; i < destinations.length; i++)
                    Expanded(
                      child: GestureDetector(
                        behavior: HitTestBehavior.opaque,
                        onTap: () { if (i != 3 && _moreRoute != null) { unawaited(_stopMoreRoute(_moreRoute!)); _moreRoute = null; } setState(() => _selectedTab = i); },
                        child: Padding(
                          padding: const EdgeInsets.symmetric(vertical: 5),
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Text(
                                destinations[i].$2,
                                style: TextStyle(
                                  fontSize: 21,
                                  color: _selectedTab == i
                                      ? colors.primary
                                      : colors.onSurfaceVariant,
                                ),
                              ),
                              const SizedBox(height: 3),
                              Text(
                                destinations[i].$1,
                                style: TextStyle(
                                  fontSize: 11,
                                  fontWeight: _selectedTab == i
                                      ? FontWeight.w700
                                      : FontWeight.normal,
                                  color: _selectedTab == i
                                      ? colors.primary
                                      : colors.onSurfaceVariant,
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                    ),
                ],
              ),
            ),
          ],
        ),
      ),
      ),
    );
  }

  void _handleSystemBack() {
    if (_profileDocumentSaving) return;
    if (_editingProfile != null) {
      _closeProfileEditor();
      return;
    }
    if (_selectedTab == 3 && _moreRoute != null) {
      final route = _moreRoute!;
      setState(() => _moreRoute = null);
      unawaited(_stopMoreRoute(route));
      return;
    }
    if (_selectedTab != 0) {
      setState(() => _selectedTab = 0);
      return;
    }
    // At the Flutter root, return control to the Compose host route.
    const MethodChannel('sbr/navigation').invokeMethod<void>('backAtRoot');
  }

  Widget _buildHome(dynamic colors, SbrHomeSnapshot? snapshot,
      SbrProfileSummary? selectedProfile) {
    return ListView(
      key: const PageStorageKey('home'),
      padding: const EdgeInsets.fromLTRB(20, 8, 20, 28),
      children: [
        _sectionLabel('服务状态', colors),
        const SizedBox(height: 10),
        Surface(
          color: colors.surfaceContainer,
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: Row(
              children: [
                Container(
                  width: 10,
                  height: 10,
                  decoration: BoxDecoration(
                    shape: BoxShape.circle,
                    color: snapshot?.runtimeStatus == 'Started'
                        ? const Color(0xFF30C878)
                        : colors.onSurfaceVariant,
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        snapshot == null
                            ? (_loading ? '正在连接宿主…' : '状态不可用')
                            : _statusLabel(snapshot.runtimeStatus),
                        style: const TextStyle(
                            fontSize: 18, fontWeight: FontWeight.w700),
                      ),
                      const SizedBox(height: 3),
                      Text(
                        selectedProfile?.name ?? '尚未选择配置',
                        style: TextStyle(
                            color: colors.onSurfaceVariant, fontSize: 13),
                      ),
                    ],
                  ),
                ),
                material.TextButton(
                  onPressed: _serviceActionBusy ||
                          snapshot == null ||
                          snapshot.runtimeStatus == 'Starting' ||
                          snapshot.runtimeStatus == 'Stopping'
                      ? null
                      : _toggleService,
                  child: Text(
                    _serviceActionBusy
                        ? '处理中…'
                        : snapshot?.runtimeStatus == 'Started'
                            ? '停止'
                            : snapshot?.runtimeStatus == 'Starting'
                                ? '启动中…'
                                : snapshot?.runtimeStatus == 'Stopping'
                                    ? '停止中…'
                                    : '启动',
                  ),
                ),
              ],
            ),
          ),
        ),
        const SizedBox(height: 24),
        _sectionLabel('流量统计', colors),
        const SizedBox(height: 10),
        Row(
          children: [
            for (final entry in const [
              ('today', '日'),
              ('week', '周'),
              ('month', '月'),
            ])
              Expanded(
                child: GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: () {
                    if (_trafficPeriod == entry.$1) return;
                    setState(() => _trafficPeriod = entry.$1);
                    unawaited(_loadTraffic(entry.$1));
                  },
                  child: Padding(
                    padding: const EdgeInsets.symmetric(vertical: 10),
                    child: Center(
                      child: Text(
                        entry.$2,
                        style: TextStyle(
                          color: _trafficPeriod == entry.$1
                              ? colors.primary
                              : colors.onSurfaceVariant,
                          fontWeight: _trafficPeriod == entry.$1
                              ? FontWeight.w700
                              : FontWeight.normal,
                        ),
                      ),
                    ),
                  ),
                ),
              ),
          ],
        ),
        Surface(
          color: colors.surfaceContainer,
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: _trafficLoading
                ? const Text('正在读取流量统计…')
                : _trafficError != null
                    ? Text('流量统计暂时不可用：$_trafficError',
                        style: TextStyle(color: colors.error))
                    : _traffic?.available != true
                        ? Text('暂无记账数据，运行服务后开始统计',
                            style: TextStyle(
                                color: colors.onSurfaceVariant))
                        : Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                _formatBytes(
                                    _traffic!.totalUp + _traffic!.totalDown),
                                style: const TextStyle(
                                    fontSize: 30,
                                    fontWeight: FontWeight.w700,
                                    letterSpacing: -0.8),
                              ),
                              const SizedBox(height: 5),
                              Text(
                                '↑ ${_formatBytes(_traffic!.totalUp)}   ↓ ${_formatBytes(_traffic!.totalDown)}',
                                style: TextStyle(
                                    color: colors.onSurfaceVariant,
                                    fontSize: 13),
                              ),
                              const SizedBox(height: 18),
                              Row(
                                children: [
                                  Expanded(
                                    child: _trafficMetric(
                                      '代理流量',
                                      _formatBytes(_traffic!.proxyUp + _traffic!.proxyDown),
                                      colors.primary, colors,
                                    ),
                                  ),
                                  Expanded(
                                    child: _trafficMetric(
                                      '直连流量',
                                      _formatBytes(_traffic!.directUp + _traffic!.directDown),
                                      colors.onSurfaceVariant, colors,
                                    ),
                                  ),
                                ],
                              ),
                              const SizedBox(height: 22),
                              _trafficDetails(colors),
                            ],
                          ),
          ),
        ),
        const SizedBox(height: 24),
        _sectionLabel('代理组', colors),
        const SizedBox(height: 10),
        Surface(
          color: colors.surfaceContainer,
          child: ListRow(
            title: const Text('代理组与节点'),
            subtitle: Text(snapshot == null
                ? '等待宿主数据'
                : '${snapshot.groups.groups.length} 个代理组'),
            trailing: Text('查看',
                style: TextStyle(color: colors.primary)),
          ),
        ),
        const SizedBox(height: 8),
        GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: () => setState(() => _selectedTab = 2),
          child: Padding(
            padding: const EdgeInsets.symmetric(vertical: 12),
            child: Text('查看代理组 →',
                style: TextStyle(color: colors.primary, fontSize: 13)),
          ),
        ),
        if (_error != null) ...[
          const SizedBox(height: 14),
          Text('宿主连接或数据读取失败：$_error',
              style: TextStyle(color: colors.error, fontSize: 12)),
          GestureDetector(
            onTap: _connect,
            child: Padding(
              padding: const EdgeInsets.symmetric(vertical: 10),
              child: Text('重新连接',
                  style: TextStyle(color: colors.primary)),
            ),
          ),
        ],
      ],
    );
  }

  Widget _trafficMetric(String label, String value, Color accent,
      dynamic colors) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(label,
            style: TextStyle(color: accent, fontSize: 12)),
        const SizedBox(height: 4),
        Text(value,
            style: const TextStyle(
                fontSize: 17, fontWeight: FontWeight.w600)),
      ],
    );
  }

  Widget _trafficDetails(dynamic colors) {
    final traffic = _traffic!;
    final buckets = traffic.buckets;
    final maxBucket = buckets.fold<int>(1, (maximum, item) {
      final value = item.proxy + item.direct;
      return value > maximum ? value : maximum;
    });
    const categories = ['APP', 'HOST', 'POLICY'];
    final rows = traffic.ranking(categories[_trafficRankTab]).take(8).toList();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (buckets.isNotEmpty) ...[
          Text(_trafficPeriod == 'today' ? '今日时段流量' : (_trafficPeriod == 'week' ? '近 7 天' : '本月每日'),
            style: TextStyle(fontSize: 13, color: colors.onSurfaceVariant, fontWeight: FontWeight.w600)),
          const SizedBox(height: 12),
          SizedBox(
            height: 112,
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                for (final bucket in buckets)
                  Expanded(
                    child: Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 2),
                      child: Column(
                        children: [
                          Expanded(
                            child: Align(
                              alignment: Alignment.bottomCenter,
                              child: FractionallySizedBox(
                                heightFactor: ((bucket.proxy + bucket.direct) / maxBucket).clamp(0.0, 1.0),
                                child: Column(
                                  mainAxisAlignment: MainAxisAlignment.end,
                                  children: [
                                    if (bucket.proxy > 0)
                                      Expanded(flex: bucket.proxy, child: Container(color: colors.primary, width: double.infinity)),
                                    if (bucket.direct > 0)
                                      Expanded(flex: bucket.direct, child: Container(color: colors.tertiary, width: double.infinity)),
                                  ],
                                ),
                              ),
                            ),
                          ),
                          const SizedBox(height: 5),
                          Text(bucket.label, maxLines: 1, overflow: TextOverflow.clip,
                            style: TextStyle(fontSize: 9, color: colors.onSurfaceVariant)),
                        ],
                      ),
                    ),
                  ),
              ],
            ),
          ),
        ],
        const SizedBox(height: 14),
        Text('流量排行', style: TextStyle(fontSize: 13, color: colors.onSurfaceVariant, fontWeight: FontWeight.w600)),
        const SizedBox(height: 8),
        Row(
          children: [
            for (var i = 0; i < categories.length; i++)
              Expanded(
                child: GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: () => setState(() => _trafficRankTab = i),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(vertical: 8),
                    child: Center(child: Text(['应用', '域名', '节点'][i],
                      style: TextStyle(fontSize: 12,
                        color: _trafficRankTab == i ? colors.primary : colors.onSurfaceVariant,
                        fontWeight: _trafficRankTab == i ? FontWeight.w700 : FontWeight.normal))),
                  ),
                ),
              ),
          ],
        ),
        if (rows.isEmpty)
          Text('暂无排行数据', style: TextStyle(fontSize: 12, color: colors.onSurfaceVariant))
        else
          for (var i = 0; i < rows.length; i++)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 6),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(children: [
                    Expanded(child: Text(rows[i].name, maxLines: 1, overflow: TextOverflow.ellipsis,
                      style: const TextStyle(fontSize: 12))),
                    Text(_formatBytes(rows[i].up + rows[i].down),
                      style: TextStyle(fontSize: 11, color: colors.onSurfaceVariant)),
                  ]),
                  const SizedBox(height: 4),
                  ClipRRect(
                    borderRadius: BorderRadius.circular(4),
                    child: LinearProgressIndicator(
                      value: (rows[i].up + rows[i].down) /
                        (rows.first.up + rows.first.down).clamp(1, 0x7fffffffffffffff),
                      minHeight: 4,
                      backgroundColor: colors.surfaceContainerHighest,
                    ),
                  ),
                ],
              ),
            ),
      ],
    );
  }

  Widget _buildProfiles(dynamic colors, SbrHomeSnapshot? snapshot) {
    final profiles = snapshot?.profiles.profiles ?? const <SbrProfileSummary>[];
    final selectedId = snapshot?.profiles.selectedProfileId;
    return ListView(
      key: const PageStorageKey('profiles'),
      padding: const EdgeInsets.fromLTRB(20, 8, 20, 28),
      children: [
        _sectionLabel('配置管理', colors),
        const SizedBox(height: 6),
        Text('配置切换、创建、文件/URL/二维码导入、改名、删除、远程更新、通用可视化设置和 JSON 编辑已接入宿主。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13)),
        const SizedBox(height: 14),
        Row(
          children: [
            material.OutlinedButton.icon(
              onPressed: _profileActionBusy ? null : _createProfile,
              icon: const Icon(material.Icons.add, size: 18),
              label: const Text('新建本地'),
            ),
            const SizedBox(width: 8),
            material.OutlinedButton.icon(
              onPressed: _profileActionBusy ? null : _importProfileUrl,
              icon: const Icon(material.Icons.link, size: 18),
              label: const Text('从 URL 下载'),
            ),
            const SizedBox(width: 8),
            material.OutlinedButton.icon(
              onPressed: _profileActionBusy ? null : _importProfileFile,
              icon: const Icon(material.Icons.file_open, size: 18),
              label: const Text('从文件导入'),
            ),
            const Spacer(),
            if (_profileActionBusy)
              const SizedBox(width: 18, height: 18, child: material.CircularProgressIndicator(strokeWidth: 2)),
          ],
        ),
        const SizedBox(height: 10),
        Align(alignment: Alignment.centerLeft, child: material.OutlinedButton.icon(
          onPressed: _profileActionBusy ? null : _scanAndImportProfile,
          icon: const Icon(material.Icons.qr_code_scanner, size: 18),
          label: const Text('扫码导入'),
        )),
        const SizedBox(height: 16),
        if (snapshot == null)
          _emptyPanel(_loading ? '正在读取配置…' : '配置数据不可用', colors)
        else if (profiles.isEmpty)
          _emptyPanel('暂无配置', colors)
        else
          Surface(
            color: colors.surfaceContainer,
            child: Column(
              children: [
                for (var index = 0; index < profiles.length; index++) ...[
                  if (index > 0) const material.Divider(height: 1),
                  Builder(builder: (context) {
                    final profile = profiles[index];
                    final isSelected = profile.id == selectedId;
                    return Padding(
                      padding: const EdgeInsets.fromLTRB(14, 10, 8, 10),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          GestureDetector(
                            behavior: HitTestBehavior.opaque,
                            onTap: _profileActionBusy || isSelected
                                ? null
                                : () => _runProfileAction(() => _bridge.selectProfile(profile.id)),
                            child: Row(
                              children: [
                                Expanded(
                                  child: Column(
                                    crossAxisAlignment: CrossAxisAlignment.start,
                                    children: [
                                      Row(children: [
                                        Flexible(child: Text(profile.name, maxLines: 1, overflow: TextOverflow.ellipsis,
                                            style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w600))),
                                        if (profile.isDefault) ...[
                                          const SizedBox(width: 7),
                                          Text('默认', style: TextStyle(color: colors.primary, fontSize: 11)),
                                        ],
                                      ]),
                                      const SizedBox(height: 4),
                                      Text(
                                        '${profile.isRemote ? '远程订阅' : '本地配置'} · ${profile.autoUpdate ? '每 ${profile.updateInterval} 分钟更新' : '手动更新'}',
                                        style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
                                      ),
                                    ],
                                  ),
                                ),
                                const SizedBox(width: 8),
                                Text(isSelected ? '当前使用 ✓' : '点击切换',
                                    style: TextStyle(color: isSelected ? colors.primary : colors.onSurfaceVariant, fontSize: 12)),
                              ],
                            ),
                          ),
                          const SizedBox(height: 7),
                          Wrap(
                            spacing: 2,
                            runSpacing: 0,
                            children: [
                              material.TextButton(
                                onPressed: _profileActionBusy ? null : () => _renameProfile(profile),
                                child: const Text('改名'),
                              ),
                              material.TextButton(
                                onPressed: _profileActionBusy ? null : () => _openGeneralEditor(profile),
                                child: const Text('通用设置'),
                              ),
                              material.TextButton(
                                onPressed: _profileActionBusy ? null : () => _openProfileEditor(profile),
                                child: const Text('编辑 JSON'),
                              ),
                              if (profile.isRemote)
                                material.TextButton(
                                  onPressed: _profileActionBusy ? null : () => _runProfileAction(() => _bridge.updateProfile(profile.id)),
                                  child: const Text('更新'),
                                ),
                              material.TextButton(
                                onPressed: _profileActionBusy ? null : () => _copyProfile(profile),
                                child: const Text('复制'),
                              ),
                              if (!isSelected && profiles.length > 1)
                                material.TextButton(
                                  onPressed: _profileActionBusy ? null : () => _deleteProfile(profile),
                                  child: Text('删除', style: TextStyle(color: colors.error)),
                                ),
                            ],
                          ),
                        ],
                      ),
                    );
                  }),
                ],
              ],
            ),
          ),
        if (snapshot != null && snapshot.profiles.selectionState == 'missing') ...[
          const SizedBox(height: 10),
          Text('当前选择的配置不存在。请切换到列表中的有效配置。', style: TextStyle(color: colors.error, fontSize: 12)),
        ],
        if (_error != null) ...[
          const SizedBox(height: 12),
          Text('配置操作失败：$_error', style: TextStyle(color: colors.error, fontSize: 12)),
        ],
      ],
    );
  }

  Future<void> _selectProxyNode(SbrProxyGroup group, SbrGroupItem item) async {
    if (!group.selectable || item.tag == group.selected || _selectingNode != null) return;
    final selectionKey = '${group.tag}::${item.tag}';
    setState(() {
      _selectingNode = selectionKey;
      _error = null;
    });
    try {
      await _bridge.selectOutbound(group.tag, item.tag);
    } catch (error) {
      if (mounted) setState(() => _error = error);
    } finally {
      if (mounted && _selectingNode == selectionKey) {
        setState(() => _selectingNode = null);
      }
    }
  }
  Widget _buildProxyGroups(dynamic colors, SbrHomeSnapshot? snapshot) {
    final groups = snapshot?.groups.groups ?? const <SbrProxyGroup>[];
    return ListView(
      key: const PageStorageKey('proxy-groups'),
      padding: const EdgeInsets.fromLTRB(20, 8, 20, 28),
      children: [
        _sectionLabel('代理策略', colors),
        const SizedBox(height: 6),
        Text('查看策略组、当前节点与测速结果。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13)),
        const SizedBox(height: 18),
        if (snapshot == null || groups.isEmpty)
          _emptyPanel(snapshot?.groups.isLoading == true
              ? '正在读取代理组…'
              : '暂无代理组', colors)
        else
          Surface(
            color: colors.surfaceContainer,
            child: Column(
              children: [
                for (final group in groups) ...[
                  GestureDetector(
                    behavior: HitTestBehavior.opaque,
                    onTap: () => setState(() {
                      if (!_expandedGroups.add(group.tag)) {
                        _expandedGroups.remove(group.tag);
                      }
                    }),
                    child: ListRow(
                      title: Text(group.tag),
                      subtitle: Text(_groupSummary(group)),
                      trailing: Text(
                        _expandedGroups.contains(group.tag) ? '⌃' : '⌄',
                        style: TextStyle(color: colors.onSurfaceVariant),
                      ),
                    ),
                  ),
                  if (_expandedGroups.contains(group.tag))
                    for (final item in group.items)
                      Padding(
                        padding: const EdgeInsets.only(left: 18),
                        child: GestureDetector(
                          behavior: HitTestBehavior.opaque,
                          onTap: group.selectable && _selectingNode == null
                              ? () => unawaited(_selectProxyNode(group, item))
                              : null,
                          child: ListRow(
                            title: Text(item.tag),
                            subtitle: Text(item.displayType),
                            trailing: Text(
                              _selectingNode == '${group.tag}::${item.tag}'
                                  ? '切换中…'
                                  : item.tag == group.selected
                                      ? '当前'
                                      : item.urlTestDelay > 0
                                          ? '${item.urlTestDelay} ms'
                                          : group.selectable ? '选择' : '—',
                              style: TextStyle(
                                color: item.tag == group.selected
                                    ? colors.primary
                                    : colors.onSurfaceVariant,
                                fontSize: 12,
                              ),
                            ),
                          ),
                        ),
                      ),
                ],
              ],
            ),
          ),
      ],
    );
  }


  Future<void> _updateThemeSetting(String key, Object value) async {
    final current = _themeSettings;
    if (current == null) return;
    setState(() { _themeSettings = {...current, key: value}; _error = null; });
    try {
      await _bridge.updateThemeSettings({key: value});
      final fresh = await _bridge.getThemeSettings();
      if (mounted) setState(() => _themeSettings = fresh);
    } catch (error) {
      if (mounted) setState(() { _themeSettings = current; _error = error; });
    }
  }

  Widget _buildThemeSettings() {
    final settings = _themeSettings;
    if (settings == null) return const Center(child: material.CircularProgressIndicator());
    Widget selectRow(String title, String key, Map<String, String> options) {
      final selected = settings[key] as String? ?? options.keys.first;
      return material.ListTile(
        title: Text(title),
        trailing: material.DropdownButton<String>(
          value: options.containsKey(selected) ? selected : options.keys.first,
          items: options.entries.map((e) => material.DropdownMenuItem(value: e.key, child: Text(e.value))).toList(),
          onChanged: (value) { if (value != null) unawaited(_updateThemeSetting(key, value)); },
        ),
      );
    }
    Widget toggleRow(String title, String key, {String? subtitle}) =>
      material.SwitchListTile(
        title: Text(title), subtitle: subtitle == null ? null : Text(subtitle),
        value: settings[key] == true,
        onChanged: (value) => unawaited(_updateThemeSetting(key, value)),
      );
    return material.ListView(padding: const EdgeInsets.all(16), children: [
      material.ListTile(leading: const material.Icon(material.Icons.chevron_left), title: const Text('更多功能'),
        onTap: () => setState(() => _moreRoute = null)),
      const Text('外观', style: TextStyle(fontWeight: FontWeight.w600)),
      material.Card(child: Column(children: [
        selectRow('主题模式', 'mode', {'system':'跟随系统','light':'浅色','dark':'深色'}),
        toggleRow('使用 Monet 取色', 'monet', subtitle: '按系统壁纸生成配色'),
        toggleRow('深色使用纯黑背景', 'pureBlack'),
      ])),
      const SizedBox(height: 16),
      const Text('主题色', style: TextStyle(fontWeight: FontWeight.w600)),
      material.Card(child: Padding(padding: const EdgeInsets.all(12), child: Wrap(spacing: 8, runSpacing: 8,
        children: [for (var i=0; i<7; i++) material.ChoiceChip(
          label: Text(['Miuix 蓝','iOS 蓝','紫','绿','橙','红','青'][i]),
          selected: settings['accentIndex'] == i,
          onSelected: (_) => unawaited(_updateThemeSetting('accentIndex', i)),
        )]))),
      const SizedBox(height: 16),
      const Text('玻璃栏', style: TextStyle(fontWeight: FontWeight.w600)),
      material.Card(child: Column(children: [
        toggleRow('模糊', 'blurEnabled', subtitle: '顶底栏背景模糊效果'),
        selectRow('顶栏样式', 'topBarStyle', {'liquid':'液态玻璃','opaque':'不透明'}),
        selectRow('底栏样式', 'bottomBarStyle', {'liquid':'液态玻璃','floating':'悬浮胶囊','edge':'贴边栏'}),
      ])),
      const SizedBox(height: 16),
      const Text('开关与触觉反馈', style: TextStyle(fontWeight: FontWeight.w600)),
      material.Card(child: Column(children: [
        selectRow('开关样式', 'switchStyle', {'normal':'普通','liquid':'液态玻璃'}),
        material.ListTile(title: const Text('触觉反馈'), trailing: material.DropdownButton<int>(
          value: (settings['haptic'] as int? ?? 1).clamp(0,2).toInt(),
          items: const [material.DropdownMenuItem(value:0,child:Text('关闭')),
            material.DropdownMenuItem(value:1,child:Text('标准')),
            material.DropdownMenuItem(value:2,child:Text('强'))],
          onChanged: (value) { if (value != null) unawaited(_updateThemeSetting('haptic', value)); },
        )),
      ])),
    ]);
  }

  Future<void> _openMoreRoute(String route) async {
    setState(() => _moreRoute = route);
    if (route == 'theme') {
      try {
        final settings = await _bridge.getThemeSettings();
        if (mounted && _moreRoute == route) setState(() => _themeSettings = settings);
      } catch (error) {
        if (mounted) setState(() => _error = error);
      }
    }
    try {
      if (route == 'connections') {
        await _bridge.startConnections();
        final value = await _bridge.getConnectionsSnapshot();
        if (mounted && _moreRoute == route) setState(() => _connections = value);
      } else if (route == 'logs') {
        await _bridge.startLogs();
        final value = await _bridge.getLogsSnapshot();
        if (mounted && _moreRoute == route) {
          setState(() { _logs = value; _visibleLogs = value.logs; _logsPaused = false; });
        }
      }
    } catch (error) {
      if (mounted) setState(() => _error = error);
    }
  }

  Future<void> _stopMoreRoute(String route) async {
    if (route == 'connections') {
      await _bridge.stopConnections();
    } else if (route == 'logs') {
      await _bridge.stopLogs();
    }
  }

  Widget _buildMore(dynamic colors) {
    if (_moreRoute == 'theme') return _buildThemeSettings();
    if (_moreRoute == 'settings') return SystemSettingsPage(
      key: const ValueKey('system-settings'), bridge: _bridge,
      onBack: () => setState(() => _moreRoute = null),
    );
    if (const {'backup', 'remote', 'diagnostics', 'tailscale', 'warp', 'about'}.contains(_moreRoute)) {
      final profileId = _snapshot?.profiles.selectedProfileId ?? -1;
      if (const {'backup', 'tailscale', 'warp'}.contains(_moreRoute) && profileId <= 0) {
        return ListView(padding: const EdgeInsets.all(20), children: [
          GestureDetector(onTap: () => setState(() => _moreRoute = null), child: const Text('‹ 更多功能')),
          _emptyPanel('请先创建并选择一个配置。', colors),
        ]);
      }
      final profileName = _snapshot?.profiles.profiles
          .where((profile) => profile.id == profileId)
          .map((profile) => profile.name)
          .firstOrNull ?? '配置';
      return LegacyToolPage(
        key: ValueKey('tool-$_moreRoute-$profileId'),
        route: _moreRoute!,
        bridge: _bridge,
        profileId: profileId,
        profileName: profileName,
        remoteSnapshot: _remoteSnapshot,
        stunSnapshot: _stunSnapshot,
        tailscaleRuntime: _tailscaleRuntime,
        onBack: () => setState(() => _moreRoute = null),
        onChanged: () => unawaited(_refreshProfiles()),
      );
    }
    if (_moreRoute == 'providers' || _moreRoute == 'rulesets' || _moreRoute == 'nodes' || _moreRoute == 'groups') {
      final profileId = _snapshot?.profiles.selectedProfileId ?? -1;
      if (profileId <= 0) {
        return ListView(padding: const EdgeInsets.all(20), children: [
          GestureDetector(onTap: () => setState(() => _moreRoute = null), child: const Text('‹ 更多功能')),
          _emptyPanel('请先创建并选择一个配置。', colors),
        ]);
      }
      if (_moreRoute == 'groups') {
        return GroupManagementPage(
          key: ValueKey('groups-$profileId'),
          bridge: _bridge,
          profileId: profileId,
          onBack: () => setState(() => _moreRoute = null),
        );
      }
      if (_moreRoute == 'nodes') {
        return NodeManagementPage(
          key: ValueKey('nodes-$profileId'),
          bridge: _bridge,
          profileId: profileId,
          onBack: () => setState(() => _moreRoute = null),
        );
      }
      if (_moreRoute == 'providers') {
        return ProviderManagementPage(
          key: ValueKey('providers-$profileId'),
          bridge: _bridge,
          profileId: profileId,
          onBack: () => setState(() => _moreRoute = null),
        );
      }
      return RuleSetsManagementPage(
        key: ValueKey('rulesets-$profileId'),
        bridge: _bridge,
        profileId: profileId,
        onBack: () => setState(() => _moreRoute = null),
      );
    }
    if (_moreRoute == 'connections') {
      final items = _connections?.connections ?? const <SbrConnectionSummary>[];
      final filtered = items.where((item) {
        final query = _connectionQuery.trim().toLowerCase();
        final matches = query.isEmpty ||
          item.displayDestination.toLowerCase().contains(query) ||
          item.destination.toLowerCase().contains(query) ||
          item.outbound.toLowerCase().contains(query) ||
          item.rule.toLowerCase().contains(query) ||
          item.packageName.toLowerCase().contains(query) ||
          item.chain.any((part) => part.toLowerCase().contains(query));
        return matches && (_connectionNetwork == 'all' || item.network.toLowerCase() == _connectionNetwork);
      }).toList()..sort((a, b) => b.createdAt.compareTo(a.createdAt));
      final networks = items.map((item) => item.network.toLowerCase()).toSet().toList()..sort();
      return ListView(
        padding: const EdgeInsets.all(20),
        children: [
          GestureDetector(onTap: () { unawaited(_stopMoreRoute('connections')); setState(() => _moreRoute = null); }, child: const Text('‹ 更多功能')),
          TextField(onChanged: (value) => setState(() => _connectionQuery = value), decoration: const InputDecoration(hintText: '搜索主机、出站、规则或应用')),
          const SizedBox(height: 8),
          material.Material(
            color: colors.surface,
            child: material.DropdownButton<String>(
              value: _connectionNetwork == 'all' || networks.contains(_connectionNetwork) ? _connectionNetwork : 'all',
              isExpanded: true,
              items: [
                const material.DropdownMenuItem(value: 'all', child: Text('全部网络')),
                for (final network in networks) material.DropdownMenuItem(value: network, child: Text(network.toUpperCase())),
              ],
              onChanged: (value) => setState(() => _connectionNetwork = value ?? 'all'),
            ),
          ),
          Text('活动连接（${filtered.length} / ${items.length}）'),
          if (_connections?.isLoading == true) const Text('正在更新连接…'),
          if (_connections != null && filtered.isEmpty) const Text('暂无匹配连接'),
          for (final item in filtered)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 5),
              child: ListRow(
                title: Text(item.displayDestination.isEmpty ? item.destination : item.displayDestination),
                subtitle: Text([
                  item.network.toUpperCase(),
                  item.chain.isEmpty ? item.outbound : item.chain.join(' → '),
                  item.rule,
                  if (item.packageName.isNotEmpty) item.packageName,
                  '↑ ${_formatBytes(item.uploadTotal)} · ↓ ${_formatBytes(item.downloadTotal)}',
                ].join(' · ')),
                trailing: Text(_formatBytes(item.uploadTotal + item.downloadTotal)),
              ),
            ),
        ],
      );
    }
    if (_moreRoute == 'logs') {
      final query = _logQuery.trim().toLowerCase();
      final filtered = _visibleLogs.where((item) {
        final matches = query.isEmpty || item.message.toLowerCase().contains(query) || item.level.toLowerCase().contains(query);
        return matches && (_logLevel == 'all' || item.level.toLowerCase() == _logLevel);
      }).toList().reversed.toList();
      return ListView(
        padding: const EdgeInsets.all(20),
        children: [
          GestureDetector(onTap: () { unawaited(_stopMoreRoute('logs')); setState(() => _moreRoute = null); }, child: const Text('‹ 更多功能')),
          TextField(onChanged: (value) => setState(() => _logQuery = value), decoration: const InputDecoration(hintText: '搜索日志内容或级别')),
          Row(children: [
            Expanded(child: material.Material(
              color: colors.surface,
              child: material.DropdownButton<String>(
                value: _logLevel, isExpanded: true,
                items: const [
                  material.DropdownMenuItem(value: 'all', child: Text('全部级别')),
                  material.DropdownMenuItem(value: 'trace', child: Text('Trace')),
                  material.DropdownMenuItem(value: 'debug', child: Text('Debug')),
                  material.DropdownMenuItem(value: 'info', child: Text('Info')),
                  material.DropdownMenuItem(value: 'warning', child: Text('Warning')),
                  material.DropdownMenuItem(value: 'error', child: Text('Error')),
                ],
                onChanged: (value) => setState(() => _logLevel = value ?? 'all'),
              ),
            )),
            GestureDetector(
              onTap: () => setState(() { _logsPaused = !_logsPaused; if (!_logsPaused) _visibleLogs = _logs?.logs ?? const []; }),
              child: Padding(padding: const EdgeInsets.all(12), child: Text(_logsPaused ? '继续' : '暂停')),
            ),
            GestureDetector(
              onTap: () async {
                try {
                  await _bridge.clearLogs();
                  if (mounted) setState(() { _visibleLogs = const []; _logs = null; });
                  final fresh = await _bridge.getLogsSnapshot();
                  if (mounted) setState(() { _logs = fresh; _visibleLogs = fresh.logs; });
                } catch (error) {
                  if (mounted) setState(() => _error = error);
                }
              },
              child: const Padding(padding: EdgeInsets.all(12), child: Text('清空')),
            ),
          ]),
          Text('日志（${filtered.length}）${_logs?.defaultLevel == null ? '' : ' · 配置级别 ${_logs!.defaultLevel}'}'),
          if (_logs == null) const Text('正在读取日志…'),
          if (_logs != null && filtered.isEmpty) const Text('暂无匹配日志'),
          for (final item in filtered)
            ListRow(
              title: Text('${item.level} · ${DateTime.fromMillisecondsSinceEpoch(item.receivedAt).toLocal().toIso8601String().substring(11, 19)}'),
              subtitle: Text(item.message),
            ),
        ],
      );
    }
    return ListView(
      key: const PageStorageKey('more'),
      padding: const EdgeInsets.fromLTRB(20, 8, 20, 28),
      children: [
        _sectionLabel('更多功能', colors),
        const SizedBox(height: 10),
        Surface(
          color: colors.surfaceContainer,
          child: Column(children: [
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('settings')),
              child: const ListRow(title: Text('系统设置'), subtitle: Text('服务模式、通知、系统代理与 Root 重定向'), trailing: Text('设置'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('theme')),
              child: const ListRow(title: Text('主题与外观'), subtitle: Text('主题模式、配色、玻璃栏与触觉反馈'), trailing: Text('设置'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('connections')),
              child: const ListRow(title: Text('连接管理'), subtitle: Text('实时活动连接、流量与出站信息'), trailing: Text('查看'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('logs')),
              child: const ListRow(title: Text('运行日志'), subtitle: Text('实时日志、搜索与暂停查看'), trailing: Text('查看'))),

            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('groups')),
              child: const ListRow(title: Text('策略组管理'), subtitle: Text('Selector、URLTest、Load Balance 增删改与排序'), trailing: Text('管理'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('nodes')),
              child: const ListRow(title: Text('本地节点'), subtitle: Text('节点列表、JSON 编辑、排序与删除'), trailing: Text('管理'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('providers')),
              child: const ListRow(title: Text('节点订阅 / Providers'), subtitle: Text('订阅导入、编辑、分组、更新与节点状态'), trailing: Text('管理'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('rulesets')),
              child: const ListRow(title: Text('Rule Sets'), subtitle: Text('规则集列表、JSON 编辑、排序与原生更新任务'), trailing: Text('管理'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: _openDnsEditor,
              child: const ListRow(title: Text('DNS 设置'), subtitle: Text('服务器增删改与 DNS 选项'), trailing: Text('编辑'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: _openDnsRulesEditor,
              child: const ListRow(title: Text('DNS 规则'), subtitle: Text('规则列表、新增、JSON 编辑与删除'), trailing: Text('编辑'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: _openInboundsEditor,
              child: const ListRow(title: Text('入站管理'), subtitle: Text('入站列表、新增、编辑与删除'), trailing: Text('编辑'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: _openRouteRulesEditor,
              child: const ListRow(title: Text('路由规则'), subtitle: Text('规则列表、JSON 编辑、排序与删除'), trailing: Text('编辑'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('backup')),
              child: const ListRow(title: Text('备份与恢复'), subtitle: Text('导出当前配置 JSON，或从文件恢复为新配置'), trailing: Text('文件'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('remote')),
              child: const ListRow(title: Text('远程控制'), subtitle: Text('远程服务器管理、连接与断开'), trailing: Text('管理'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('diagnostics')),
              child: const ListRow(title: Text('诊断'), subtitle: Text('STUN / NAT、路由匹配、端点探测与 DNS'), trailing: Text('测试'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('tailscale')),
              child: const ListRow(title: Text('Tailscale'), subtitle: Text('Endpoint 配置、运行状态与设备列表'), trailing: Text('设置'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('warp')),
              child: const ListRow(title: Text('WARP'), subtitle: Text('注册 WireGuard、HTTP/2 或 HTTP/3 节点'), trailing: Text('注册'))),
            GestureDetector(behavior: HitTestBehavior.opaque, onTap: () => unawaited(_openMoreRoute('about')),
              child: const ListRow(title: Text('关于'), subtitle: Text('应用版本、内核版本与项目仓库'), trailing: Text('信息'))),
          ]),
        ),
        const SizedBox(height: 18),
        Text('服务控制、配置写入和系统权限仍由原生宿主负责。',
          style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
      ],
    );
  }

  Widget _emptyPanel(String message, dynamic colors) => Surface(
        color: colors.surfaceContainer,
        child: Padding(
          padding: const EdgeInsets.all(18),
          child: Text(message,
              style: TextStyle(color: colors.onSurfaceVariant)),
        ),
      );

  String _groupSummary(SbrProxyGroup group) {
    final selected = group.items
        .where((item) => item.tag == group.selected)
        .firstOrNull;
    final parts = <String>[
      group.displayType,
      '${group.items.length} 个节点',
    ];
    if (selected != null && selected.urlTestDelay > 0) {
      parts.add('${selected.urlTestDelay} ms');
    }
    return parts.join(' · ');
  }

  Widget _sectionLabel(String label, dynamic colors) => Text(
        label,
        style: TextStyle(
          color: colors.onSurfaceVariant,
          fontSize: 13,
          fontWeight: FontWeight.w600,
        ),
      );
}


class GeneralConfigEditor extends StatefulWidget {
  const GeneralConfigEditor({super.key, required this.content, required this.saving, required this.onSave});
  final String content;
  final bool saving;
  final Future<void> Function(WireMap fields) onSave;
  @override
  State<GeneralConfigEditor> createState() => _GeneralConfigEditorState();
}

class _GeneralConfigEditorState extends State<GeneralConfigEditor> {
  late final Map<String, dynamic> root;
  final WireMap changes = <String, Object?>{};

  @override
  void initState() {
    super.initState();
    final decoded = jsonDecode(widget.content);
    if (decoded is! Map<String, dynamic>) throw const FormatException('配置根节点必须是 JSON 对象');
    root = decoded;
  }

  Object? readPath(String path) {
    Object? value = root;
    for (final part in path.split('.')) {
      if (value is! Map) return null;
      value = value[part];
    }
    return value;
  }

  String asText(Object? value) => value == null ? '' : value is String ? value : jsonEncode(value);

  List<String> tags(String path) {
    final value = readPath(path);
    if (value is! List) return const [];
    return value.whereType<Map>().map((item) => item['tag'])
        .whereType<String>().where((item) => item.isNotEmpty).toSet().toList();
  }

  void collectModes(Object? value, Set<String> modes) {
    if (value is Map) {
      final mode = value['clash_mode'];
      if (mode is String && mode.isNotEmpty) modes.add(mode);
      for (final child in value.values) { collectModes(child, modes); }
    } else if (value is List) {
      for (final child in value) { collectModes(child, modes); }
    }
  }

  Widget enumField(String label, String key, List<String> options) {
    final current = changes[key] as String? ?? asText(readPath(key));
    final values = <String>{...options, if (current.isNotEmpty) current}.toList();
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 9),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(label, style: const TextStyle(fontSize: 14, fontWeight: FontWeight.w600)),
        const SizedBox(height: 6),
        material.DropdownButtonFormField<String>(
          key: ValueKey(key + current),
          initialValue: current,
          isExpanded: true,
          items: [
            const material.DropdownMenuItem(value: '', child: Text('未设置')),
            for (final item in values.where((item) => item.isNotEmpty))
              material.DropdownMenuItem(value: item, child: Text(item, overflow: TextOverflow.ellipsis)),
          ],
          onChanged: widget.saving ? null : (value) {
            if (value != null) setState(() => changes[key] = value);
          },
          decoration: const material.InputDecoration(isDense: true, border: material.OutlineInputBorder()),
        ),
      ]),
    );
  }

  Widget boolField(String label, String key) {
    final value = changes[key] as bool? ?? (readPath(key) == true);
    return material.SwitchListTile(
      contentPadding: const EdgeInsets.symmetric(horizontal: 16),
      title: Text(label, style: const TextStyle(fontSize: 15)),
      value: value,
      onChanged: widget.saving ? null : (next) => setState(() => changes[key] = next),
    );
  }

  @override
  Widget build(BuildContext context) {
    final colors = context.colorScheme;
    final modes = <String>{'Rule'};
    collectModes(readPath('route.rules'), modes);
    final currentMode = asText(readPath('experimental.clash_api.default_mode'));
    if (currentMode.isNotEmpty) modes.add(currentMode);
    return ListView(
      key: const PageStorageKey('prism-general-editor'),
      padding: const EdgeInsets.fromLTRB(18, 6, 18, 28),
      children: [
        Text('基础运行选项', style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
        const SizedBox(height: 8),
        Surface(color: colors.surfaceContainer, child: Column(children: [
          enumField('日志级别', 'log.level', const ['panic', 'fatal', 'error', 'warn', 'info', 'debug', 'trace']),
          const material.Divider(height: 1),
          boolField('日志时间戳', 'log.timestamp'),
        ])),
        const SizedBox(height: 18),
        Text('路由', style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
        const SizedBox(height: 8),
        Surface(color: colors.surfaceContainer, child: Column(children: [
          enumField('最终出站', 'route.final', [...tags('outbounds'), ...tags('endpoints'), 'direct', 'block']),
          const Divider(height: 1),
          boolField('自动检测网络接口', 'route.auto_detect_interface'),
          const Divider(height: 1),
          enumField('默认域名解析器', 'route.default_domain_resolver', tags('dns.servers')),
        ])),
        const SizedBox(height: 18),
        Text('Clash API', style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
        const SizedBox(height: 8),
        Surface(color: colors.surfaceContainer, child: enumField('默认模式', 'experimental.clash_api.default_mode', modes.toList())),
        const SizedBox(height: 18),
        Text('缓存文件', style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
        const SizedBox(height: 8),
        Surface(color: colors.surfaceContainer, child: Column(children: [
          boolField('启用缓存文件', 'experimental.cache_file.enabled'),
          const Divider(height: 1),
          boolField('保存 FakeIP', 'experimental.cache_file.store_fakeip'),
          const Divider(height: 1),
          boolField('保存 RDRC', 'experimental.cache_file.store_rdrc'),
        ])),
        const SizedBox(height: 12),
        Text('只提交本页实际修改的字段。原生端按 revision 校验并合并，未展示字段及数值类型不会经过 Dart JSON 重编码。',
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12)),
        const SizedBox(height: 14),
        material.FilledButton(
          onPressed: widget.saving || changes.isEmpty ? null : () => widget.onSave(Map<String, Object?>.from(changes)),
          child: widget.saving
              ? const SizedBox(width: 18, height: 18, child: material.CircularProgressIndicator(strokeWidth: 2))
              : Text(changes.isEmpty ? '没有修改' : '保存 ' + changes.length.toString() + ' 项'),
        ),
      ],
    );
  }
}

class SbrUiLocalizations extends UiLocalizations {
  SbrUiLocalizations();

  static const delegate = _SbrUiLocalizationsDelegate();

  @override
  String get back => '返回';
  @override
  String get cancel => '取消';
  @override
  String get clearSearch => '清除搜索';
  @override
  String get close => '关闭';
  @override
  String get copy => '复制';
  @override
  String get cut => '剪切';
  @override
  String get dialog => '对话框';
  @override
  String get hidePassword => '隐藏密码';
  @override
  String get more => '更多';
  @override
  String get noSearchResults => '没有搜索结果';
  @override
  String get paste => '粘贴';
  @override
  String get reset => '重置';
  @override
  String get select => '选择';
  @override
  String get search => '搜索';
  @override
  String get selectAll => '全选';
  @override
  String get showLess => '收起';
  @override
  String get showMore => '显示更多';
  @override
  String get showPassword => '显示密码';
  @override
  String get sort => '排序';
  @override
  String get submit => '确定';
}

class _SbrUiLocalizationsDelegate
    extends LocalizationsDelegate<UiLocalizations> {
  const _SbrUiLocalizationsDelegate();

  @override
  bool isSupported(Locale locale) =>
      locale.languageCode == 'zh' || locale.languageCode == 'en';

  @override
  Future<UiLocalizations> load(Locale locale) async =>
      SbrUiLocalizations();

  @override
  bool shouldReload(_SbrUiLocalizationsDelegate old) => false;
}
