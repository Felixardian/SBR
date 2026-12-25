// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

extension _SbrProfilesPage on _SbrHomePageState {
  Future<void> _refreshRemoteProfiles(List<SbrProfileSummary> profiles) async {
    final remote = profiles.where((p) => p.isRemote).toList();
    if (remote.isEmpty || _profileActionBusy) {
      if (remote.isEmpty && mounted) {
        setState(() => _error = StateError('没有可更新的远程配置'));
      }
      return;
    }
    setState(() {
      _profileActionBusy = true;
      _error = null;
    });
    var failed = 0;
    SbrProfilesSnapshot? latest;
    for (final profile in remote) {
      try {
        latest = await _bridge.updateProfile(profile.id);
      } catch (_) {
        failed++;
      }
    }
    if (!mounted) return;
    setState(() {
      if (latest != null && _snapshot != null) {
        _snapshot = _snapshot!.copyWith(profiles: latest);
      }
      if (failed > 0) {
        _error = StateError(
          failed == remote.length
              ? '更新失败，请检查网络'
              : '已更新 ${remote.length - failed} 个，失败 $failed 个',
        );
      }
      _profileActionBusy = false;
    });
  }

  Widget _buildProfiles(dynamic colors, SbrHomeSnapshot? snapshot) {
    final profiles = snapshot?.profiles.profiles ?? const <SbrProfileSummary>[];
    final selectedId = snapshot?.profiles.selectedProfileId;
    final selected = profiles.where((p) => p.id == selectedId).firstOrNull;

    String lastModified(SbrProfileSummary profile) {
      if (profile.updatedAt <= 0) return '最后修改：—';
      final d = DateTime.fromMillisecondsSinceEpoch(profile.updatedAt);
      String two(int v) => v.toString().padLeft(2, '0');
      return '最后修改：${two(d.month)}-${two(d.day)} ${two(d.hour)}:${two(d.minute)}';
    }

    // Icons, not rust-core's ✕/↻ glyphs: not every device font has them.
    Widget capsule(Widget child, VoidCallback? onTap) => ElasticPress(
      child: Card(
        onPressed: onTap,
        inert: onTap == null,
        radius: 999,
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
        child: child,
      ),
    );

    return ListView(
      key: const PageStorageKey('profiles'),
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 28),
      children: [
        Row(
          children: [
            capsule(Icon(material.Icons.close_rounded, size: 18, color: colors.onSurface), () => setState(() => _selectedTab = 0)),
            Expanded(
              child: Text(
                '配置列表',
                textAlign: TextAlign.center,
                style: TextStyle(
                  color: colors.onSurface,
                  fontSize: 17,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ),
            capsule(
              _profileActionBusy
                  ? Text(
                      '更新中…',
                      style: TextStyle(color: colors.onSurface, fontSize: 15),
                    )
                  : Icon(
                      material.Icons.refresh_rounded,
                      size: 18,
                      color: colors.onSurface,
                    ),
              _profileActionBusy
                  ? null
                  : () => unawaited(_refreshRemoteProfiles(profiles)),
            ),
          ],
        ),
        _SbrMorePage(this)._groupTitle(colors, '配置文件'),
        if (snapshot == null)
          _SbrMorePage(
            this,
          )._emptyPanel(_loading ? '正在读取配置…' : '配置数据不可用', colors)
        else if (profiles.isEmpty)
          _SbrMorePage(this)._groupCard(
            rows: [
              _SbrMorePage(this)._formRow(colors, '暂无配置', '', chevron: false),
            ],
          )
        else
          _SbrMorePage(this)._groupCard(
            rows: [
              for (final profile in profiles)
                _PressRow(
                  onTap: _profileActionBusy || profile.id == selectedId
                      ? null
                      : () => _SbrProfileDomain(this)._runProfileAction(
                          () => _bridge.selectProfile(profile.id),
                        ),
                  child: Dismissible(
                    key: ValueKey('profile-${profile.id}'),
                    direction: DismissDirection.endToStart,
                    background: Container(
                      color: colors.error,
                      alignment: Alignment.centerRight,
                      padding: const EdgeInsets.only(right: 20),
                      child: const Text(
                        '删除',
                        style: TextStyle(
                          color: material.Colors.white,
                          fontSize: 15,
                        ),
                      ),
                    ),
                    confirmDismiss: (_) async {
                      if (profiles.length <= 1) {
                        setState(() => _error = StateError('至少保留一个配置'));
                        return false;
                      }
                      if (profile.id == selectedId) {
                        setState(
                          () => _error = StateError('当前选中的配置不能删除，请先切换到其他配置'),
                        );
                        return false;
                      }
                      unawaited(
                        _SbrProfileDomain(this)._deleteProfile(profile),
                      );
                      return false;
                    },
                    child: Padding(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 16,
                        vertical: 12,
                      ),
                      child: Row(
                        children: [
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  profile.name,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(
                                    color: colors.onSurface,
                                    fontSize: 16,
                                  ),
                                ),
                                Text(
                                  '${profile.isRemote ? '远程 · ' : ''}${lastModified(profile)}',
                                  style: TextStyle(
                                    color: colors.onSurfaceVariant,
                                    fontSize: 13,
                                  ),
                                ),
                              ],
                            ),
                          ),
                          TextButton(
                            onPressed: _profileActionBusy
                                ? null
                                : () => unawaited(
                                    _SbrProfileDomain(
                                      this,
                                    )._renameProfile(profile),
                                  ),
                            child: const Text('改名'),
                          ),
                          if (profile.id == selectedId)
                            const Text(
                              '✓',
                              style: TextStyle(
                                color: Color(0xFF0066CC),
                                fontSize: 17,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                        ],
                      ),
                    ),
                  ),
                ),
            ],
          ),
        if (snapshot != null &&
            snapshot.profiles.selectionState == 'missing') ...[
          const SizedBox(height: 12),
          Text(
            '当前选择的配置不存在。请切换到列表中的有效配置。',
            style: TextStyle(color: colors.error, fontSize: 12),
          ),
        ],
        _SbrMorePage(this)._groupTitle(colors, '导入'),
        _SbrMorePage(this)._groupCard(
          hairlineInset: 58,
          rows: [
            _SbrMorePage(this)._iconRow(
              colors,
              material.Icons.download_rounded,
              const Color(0xFF8E2FB8),
              '从 URL 下载',
              blueLabel: true,
              onTap: _profileActionBusy
                  ? null
                  : () =>
                        unawaited(_SbrProfileDomain(this)._importProfileUrl()),
            ),
            _SbrMorePage(this)._iconRow(
              colors,
              material.Icons.qr_code_scanner_rounded,
              const Color(0xFF8E2FB8),
              '从二维码下载',
              blueLabel: true,
              onTap: _profileActionBusy
                  ? null
                  : () => unawaited(
                      _SbrProfileDomain(this)._scanAndImportProfile(),
                    ),
            ),
            _SbrMorePage(this)._iconRow(
              colors,
              material.Icons.file_download_rounded,
              const Color(0xFF8E2FB8),
              '从文件中导入',
              blueLabel: true,
              onTap: _profileActionBusy
                  ? null
                  : () =>
                        unawaited(_SbrProfileDomain(this)._importProfileFile()),
            ),
          ],
        ),
        _SbrMorePage(this)._groupTitle(colors, '编辑'),
        _SbrMorePage(this)._groupCard(
          hairlineInset: 58,
          rows: [
            _SbrMorePage(this)._iconRow(
              colors,
              material.Icons.edit_rounded,
              const Color(0xFF0066CC),
              '编辑',
              blueLabel: true,
              onTap: selected == null
                  ? null
                  : () => unawaited(
                      _SbrProfileDomain(this)._openProfileEditor(selected),
                    ),
            ),
            _SbrMorePage(this)._iconRow(
              colors,
              material.Icons.grid_view_rounded,
              const Color(0xFF0066CC),
              '可视化编辑器',
              blueLabel: true,
              onTap: () {
                _moreReturnTab = 1;
                setState(() => _selectedTab = 3);
                unawaited(_SbrMorePage(this)._openMoreRoute('editor'));
              },
            ),
          ],
        ),
        _SbrMorePage(this)._groupTitle(colors, '创建'),
        _SbrMorePage(this)._groupCard(
          hairlineInset: 58,
          rows: [
            _SbrMorePage(this)._iconRow(
              colors,
              material.Icons.download_rounded,
              const Color(0xFF007A75),
              '从服务提供商链接创建',
              blueLabel: true,
              onTap: _profileActionBusy
                  ? null
                  : () async {
                      final link = await _SbrProfileDomain(
                        this,
                      )._askProfileText('服务提供商链接', 'https://');
                      if (link != null && link.isNotEmpty) {
                        await _SbrProfileDomain(this)._handleSharedText(link);
                      }
                    },
            ),
            _SbrMorePage(this)._iconRow(
              colors,
              material.Icons.add_circle_rounded,
              const Color(0xFF007A75),
              '创建一个空的配置文件',
              blueLabel: true,
              onTap: _profileActionBusy
                  ? null
                  : () => unawaited(_SbrProfileDomain(this)._createProfile()),
            ),
            _SbrMorePage(this)._iconRow(
              colors,
              material.Icons.copy_rounded,
              const Color(0xFF1E7A34),
              '复制当前配置',
              blueLabel: true,
              onTap: selected == null || _profileActionBusy
                  ? null
                  : () => unawaited(
                      _SbrProfileDomain(this)._copyProfile(selected),
                    ),
            ),
          ],
        ),
        if (_error != null) ...[
          const SizedBox(height: 12),
          Text(
            '配置操作失败：$_error',
            style: TextStyle(color: colors.error, fontSize: 12),
          ),
        ],
      ],
    );
  }
}
