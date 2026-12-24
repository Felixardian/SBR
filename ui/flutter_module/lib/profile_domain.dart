// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

extension _SbrProfileDomain on _SbrHomePageState {
    Future<String?> _askProfileText(String title, String initial) async {
      final controller = TextEditingController(text: initial);
      try {
        final ok = await showEditorFormDialog(
          context,
          title: title,
          confirmLabel: '确定',
          builder: (_) => EditorTextRow(label: title, controller: controller),
        );
        return ok ? controller.text.trim() : null;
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
        final confirmed = await showEditorFormDialog(
          context,
          title: '识别到 ${nodes.length} 个节点',
          confirmLabel: '导入到当前配置',
          builder: (_) => Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            if ((imported['skipped'] as int? ?? 0) > 0)
              Text('另有 ${imported['skipped']} 项无法识别，将跳过。'),
            const SizedBox(height: 8),
            for (final node in nodes)
              EditorRow(
                title: node['tag']?.toString() ?? '未命名节点',
                subtitle: node['type']?.toString() ?? '未知类型',
              ),
          ]),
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
      final confirmed = await showEditorConfirm(
        context,
        title: '删除配置',
        message: '确定删除“${profile.name}”？此操作不可撤销。',
        confirmLabel: '删除',
        destructive: true,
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
          _profileEditorController = JsonHighlightController(text: document.formatted);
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
        _sectionEditorMode = null;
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
  

    static const _sections = <String, (String, bool)>{
      'endpoints': ('端点', true),
      'http_clients': ('HTTP 客户端', true),
      'ntp': ('NTP', false),
      'certificate': ('证书', false),
      'certificate_providers': ('证书提供商', true),
      'services': ('服务', true),
      'network_namespaces': ('网络命名空间', true),
    };

    String _sectionTitle(String section) =>
        _sections[section]?.$1 ?? section;

    Future<void> _openSectionEditor(String section) async {
      final snapshot = _snapshot;
      final profiles = snapshot?.profiles.profiles ?? const <SbrProfileSummary>[];
      final profile = profiles.where((item) => item.id == snapshot?.profiles.selectedProfileId).firstOrNull;
      if (profile == null) return;
      _profileEditorController?.dispose();
      setState(() {
        _editingProfile = profile;
        _generalEditorMode = false;
        _dnsEditorMode = false;
        _dnsRulesEditorMode = false;
        _inboundsEditorMode = false;
        _routeRulesEditorMode = false;
        _sectionEditorMode = section;
        _profileDocument = null;
        _profileEditorController = null;
        _profileDocumentLoading = true;
        _profileDocumentSaving = false;
        _profileDocumentError = null;
      });
      try {
        final document = await _bridge.getProfileDocument(profile.id);
        if (!mounted || _editingProfile?.id != profile.id || _sectionEditorMode != section) return;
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

    Future<void> _saveSectionContent(String content) async {
      final profile = _editingProfile;
      final document = _profileDocument;
      final section = _sectionEditorMode;
      if (profile == null || document == null || section == null || _profileDocumentSaving) return;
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
        if (!mounted || _editingProfile?.id != profile.id || _sectionEditorMode != section) return;
        setState(() {
          _profileDocument = refreshed;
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

    Widget _buildSectionEditor(dynamic colors) {
      final document = _profileDocument;
      final section = _sectionEditorMode!;
      if (_profileDocumentLoading) return _SbrMorePage(this)._emptyPanel('正在读取配置文件…', colors);
      if (document == null) return _SbrMorePage(this)._emptyPanel('无法读取配置文件', colors);
      final spec = _sections[section]!;
      return TopLevelSectionEditor(
        key: ValueKey('section-$section-' + document.revision),
        content: document.formatted,
        saving: _profileDocumentSaving,
        section: section,
        title: spec.$1,
        isList: spec.$2,
        onSave: _saveSectionContent,
      );
    }

    Widget _buildGeneralEditor(dynamic colors) {
      final document = _profileDocument;
      if (_profileDocumentLoading) return _SbrMorePage(this)._emptyPanel('正在读取配置文件…', colors);
      if (document == null) return _SbrMorePage(this)._emptyPanel('无法读取配置文件', colors);
      return GeneralConfigEditor(
        key: ValueKey('general-' + (_editingProfile?.id.toString() ?? '')),
        content: document.formatted,
        saving: _profileDocumentSaving,
        onSave: _saveGeneralOptions,
      );
    }
  
  
    Widget _buildRouteRulesEditor(dynamic colors) {
      final document = _profileDocument;
      if (_profileDocumentLoading) return _SbrMorePage(this)._emptyPanel('正在读取路由规则…', colors);
      if (document == null) return _SbrMorePage(this)._emptyPanel('无法读取配置文件', colors);
      return RouteRulesEditor(key: ValueKey('route-rules-' + (_editingProfile?.id.toString() ?? '') + '-' + document.revision), content: document.formatted, saving: _profileDocumentSaving, metadata: _routeRuleMetadata ?? const {}, onSave: _saveRouteRulesContent, onToggleEnabled: (rawIndex, disabledIndex, enabled, ruleJson, remark) => _toggleRuleEnabled('route', rawIndex, disabledIndex, enabled, ruleJson, remark), onSaveRemark: (ruleJson, remark) => _saveRuleRemark('route', ruleJson, remark), onDeleteDisabled: (disabledIndex, ruleJson) => _deleteDisabledRule('route', disabledIndex, ruleJson));
    }
  
    Widget _buildInboundsEditor(dynamic colors) {
      final document = _profileDocument;
      if (_profileDocumentLoading) return _SbrMorePage(this)._emptyPanel('正在读取入站配置…', colors);
      if (document == null) return _SbrMorePage(this)._emptyPanel('无法读取配置文件', colors);
      return InboundsEditor(
        key: ValueKey('inbounds-' + (_editingProfile?.id.toString() ?? '') + '-' + document.revision),
        content: document.formatted,
        saving: _profileDocumentSaving,
        onSave: _saveInboundsContent,
      );
    }
  
    Widget _buildDnsRulesEditor(dynamic colors) {
      final document = _profileDocument;
      if (_profileDocumentLoading) return _SbrMorePage(this)._emptyPanel('正在读取 DNS 规则…', colors);
      if (document == null) return _SbrMorePage(this)._emptyPanel('无法读取配置文件', colors);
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
      if (_profileDocumentLoading) return _SbrMorePage(this)._emptyPanel('正在读取 DNS 配置…', colors);
      if (document == null) return _SbrMorePage(this)._emptyPanel('无法读取配置文件', colors);
      return DnsConfigEditor(
        key: ValueKey('dns-' + (_editingProfile?.id.toString() ?? '') + '-' + document.revision),
        content: document.formatted,
        saving: _profileDocumentSaving,
        onSaveOptions: _saveDnsOptions,
        onSaveServer: _saveDnsServer,
        onDeleteServer: _deleteDnsServer,
        onSaveContent: _saveDnsDocumentContent,
        onOpenRules: () => unawaited(_openDnsRulesEditor()),
      );
    }
  
    Widget _buildProfileEditor(dynamic colors) {
      final profile = _editingProfile;
      final document = _profileDocument;
      final controller = _profileEditorController;
      // Not a ListView around an expanding TextField: the field's
      // selection drag recogniser wins the gesture arena over the
      // outer scrollable, so vertical swipes on the JSON did
      // nothing (.39). Fixed header + Expanded field with
      // expands:true gives the field its own internal scrolling.
      return Padding(
        key: const PageStorageKey('profile-json-editor'),
        padding: const EdgeInsets.fromLTRB(18, 4, 18, 18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text(profile?.name ?? '配置编辑',
                      style: const TextStyle(fontSize: 17, fontWeight: FontWeight.w600)),
                ),
                TextButton(
                  onPressed: _profileDocumentLoading || _profileDocumentSaving
                      ? null
                      : _reloadProfileDocument,
                  child: const Text('重新载入'),
                ),
                const SizedBox(width: 4),
                FilledButton(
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
              _SbrMorePage(this)._emptyPanel('正在读取配置文件…', colors)
            else if (controller == null || document == null)
              _SbrMorePage(this)._emptyPanel('无法读取配置文件', colors)
            else ...[
              Text(
                '原始 JSON · revision ${document.revision.substring(0, document.revision.length > 12 ? 12 : document.revision.length)}',
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 11),
              ),
              const SizedBox(height: 10),
              Expanded(
                child: JsonCodeEditor(
                  controller: controller is JsonHighlightController
                      ? controller
                      : JsonHighlightController(text: controller.text),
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
        ),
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
}
