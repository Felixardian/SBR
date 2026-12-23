import 'package:flutter/widgets.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/about_page.dart';
import 'package:sbr_flutter_ui/backup_restore_page.dart';
import 'package:sbr_flutter_ui/diagnostics_page.dart';
import 'package:sbr_flutter_ui/remote_control_page.dart';
import 'package:sbr_flutter_ui/tailscale_page.dart';
import 'package:sbr_flutter_ui/warp_registration_page.dart';
import 'package:sbr_flutter_ui/tool_shared.dart';

/// Route selector for standalone tools pages. Each destination owns its own
/// loading, local state, controller lifecycle and host operations.
class ToolDetailPage extends StatelessWidget {
  const ToolDetailPage({
    super.key,
    required this.route,
    required this.bridge,
    required this.onBack,
    this.profileId = -1,
    this.profileName = '配置',
    this.onChanged,
    this.remoteSnapshot,
    this.stunSnapshot,
    this.tailscaleRuntime,
  });

  final String route;
  final SbrBridgeClient bridge;
  final VoidCallback onBack;
  final int profileId;
  final String profileName;
  final VoidCallback? onChanged;
  final WireMap? remoteSnapshot;
  final WireMap? stunSnapshot;
  final WireMap? tailscaleRuntime;

  @override
  Widget build(BuildContext context) => switch (route) {
        'backup' => BackupRestorePage(
            bridge: bridge,
            profileId: profileId,
            profileName: profileName,
            onBack: onBack,
            onChanged: onChanged,
          ),
        'remote' => RemoteControlPage(
            bridge: bridge,
            onBack: onBack,
            initialSnapshot: remoteSnapshot,
          ),
        'diagnostics' => DiagnosticsPage(
            bridge: bridge,
            onBack: onBack,
            initialSnapshot: stunSnapshot,
          ),
        'tailscale' => TailscalePage(
            bridge: bridge,
            profileId: profileId,
            onBack: onBack,
            initialRuntime: tailscaleRuntime,
            onChanged: onChanged,
          ),
        'warp' => WarpRegistrationPage(
            bridge: bridge,
            profileId: profileId,
            onBack: onBack,
            onChanged: onChanged,
          ),
        'about' => AboutPage(bridge: bridge, onBack: onBack),
        _ => _UnknownToolPage(route: route, onBack: onBack),
      };
}

class _UnknownToolPage extends StatelessWidget {
  const _UnknownToolPage({required this.route, required this.onBack});
  final String route;
  final VoidCallback onBack;

  @override
  Widget build(BuildContext context) => ToolPageScaffold(
        title: '工具',
        onBack: onBack,
        onRefresh: () {},
        loading: false,
        busy: false,
        error: '未知工具页面：' + route,
        children: const [],
      );
}
