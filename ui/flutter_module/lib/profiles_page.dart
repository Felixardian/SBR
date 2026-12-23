// ignore_for_file: invalid_use_of_protected_member
part of 'main.dart';

extension _SbrProfilesPage on _SbrHomePageState {
    Widget _buildProfiles(dynamic colors, SbrHomeSnapshot? snapshot) {
      final profiles = snapshot?.profiles.profiles ?? const <SbrProfileSummary>[];
      final selectedId = snapshot?.profiles.selectedProfileId;
      return ListView(
        key: const PageStorageKey('profiles'),
        padding: const EdgeInsets.fromLTRB(20, 8, 20, 28),
        children: [
          _SbrMorePage(this)._sectionLabel('配置管理', colors),
          const SizedBox(height: 6),
          Text('配置切换、创建、文件/URL/二维码导入、改名、删除、远程更新、通用可视化设置和 JSON 编辑已接入宿主。',
              style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13)),
          const SizedBox(height: 14),
          Row(
            children: [
              material.OutlinedButton.icon(
                onPressed: _profileActionBusy ? null : _SbrProfileDomain(this)._createProfile,
                icon: const Icon(material.Icons.add, size: 18),
                label: const Text('新建本地'),
              ),
              const SizedBox(width: 8),
              material.OutlinedButton.icon(
                onPressed: _profileActionBusy ? null : _SbrProfileDomain(this)._importProfileUrl,
                icon: const Icon(material.Icons.link, size: 18),
                label: const Text('从 URL 下载'),
              ),
              const SizedBox(width: 8),
              material.OutlinedButton.icon(
                onPressed: _profileActionBusy ? null : _SbrProfileDomain(this)._importProfileFile,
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
            onPressed: _profileActionBusy ? null : _SbrProfileDomain(this)._scanAndImportProfile,
            icon: const Icon(material.Icons.qr_code_scanner, size: 18),
            label: const Text('扫码导入'),
          )),
          const SizedBox(height: 16),
          if (snapshot == null)
            _SbrMorePage(this)._emptyPanel(_loading ? '正在读取配置…' : '配置数据不可用', colors)
          else if (profiles.isEmpty)
            _SbrMorePage(this)._emptyPanel('暂无配置', colors)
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
                                  : () => _SbrProfileDomain(this)._runProfileAction(() => _bridge.selectProfile(profile.id)),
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
                                  onPressed: _profileActionBusy ? null : () => _SbrProfileDomain(this)._renameProfile(profile),
                                  child: const Text('改名'),
                                ),
                                material.TextButton(
                                  onPressed: _profileActionBusy ? null : () => _SbrProfileDomain(this)._openGeneralEditor(profile),
                                  child: const Text('通用设置'),
                                ),
                                material.TextButton(
                                  onPressed: _profileActionBusy ? null : () => _SbrProfileDomain(this)._openProfileEditor(profile),
                                  child: const Text('编辑 JSON'),
                                ),
                                if (profile.isRemote)
                                  material.TextButton(
                                    onPressed: _profileActionBusy ? null : () => _SbrProfileDomain(this)._runProfileAction(() => _bridge.updateProfile(profile.id)),
                                    child: const Text('更新'),
                                  ),
                                material.TextButton(
                                  onPressed: _profileActionBusy ? null : () => _SbrProfileDomain(this)._copyProfile(profile),
                                  child: const Text('复制'),
                                ),
                                if (!isSelected && profiles.length > 1)
                                  material.TextButton(
                                    onPressed: _profileActionBusy ? null : () => _SbrProfileDomain(this)._deleteProfile(profile),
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
}
