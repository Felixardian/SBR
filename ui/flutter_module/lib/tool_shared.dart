import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

/// Full-screen prism tool page: glass back button left, glass refresh
/// button right, left-edge swipe back. The app shell paints the
/// gradient backdrop and SafeArea behind this.
class ToolPageScaffold extends StatelessWidget {
  const ToolPageScaffold({
    super.key,
    required this.title,
    required this.onBack,
    required this.onRefresh,
    required this.loading,
    required this.busy,
    required this.error,
    required this.children,
  });

  final String title;
  final VoidCallback onBack;
  final VoidCallback onRefresh;
  final bool loading;
  final bool busy;
  final String? error;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    final refreshEnabled = !loading && !busy;
    return EdgeSwipeBack(
      onBack: onBack,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          PrismPageHeader(
            title: title,
            onBack: onBack,
            trailing: prism.LiquidGlass(
              style: prism.LiquidGlassStyle.pill(colors),
              child: prism.IconButton(
                tooltip: '刷新',
                onPressed: refreshEnabled ? onRefresh : null,
                icon: Icon(
                  material.Icons.refresh_rounded,
                  size: 20,
                  color: refreshEnabled
                      ? colors.onSurface
                      : colors.onSurfaceVariant,
                ),
              ),
            ),
          ),
          Expanded(
            child: loading
                ? const Center(child: prism.ActivityIndicator())
                : ListView(
                    padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
                    children: [
                      if (error != null) ToolErrorPanel(message: error!),
                      ...children,
                    ],
                  ),
          ),
        ],
      ),
    );
  }
}

class ToolErrorPanel extends StatelessWidget {
  const ToolErrorPanel({super.key, required this.message});
  final String message;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.only(top: 16),
      child: EditorGroup(rows: [
        Padding(
          padding: const EdgeInsets.all(16),
          child: Text(message, style: TextStyle(color: colors.error)),
        ),
      ]),
    );
  }
}

/// Grouped glass card section (kit EditorGroup: squircle 28 outer
/// corners, hairlines between rows, values right-aligned).
class ToolSection extends StatelessWidget {
  const ToolSection({super.key, required this.title, required this.children});
  final String title;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) =>
      EditorGroup(title: title, rows: children);
}

void showToolMessage(BuildContext context, String message) {
  // PrismApp has no banner host in the tree; the app shell provides a
  // material ScaffoldMessenger ancestor for exactly this.
  material.ScaffoldMessenger.of(context).showSnackBar(
    material.SnackBar(content: Text(message)),
  );
}
