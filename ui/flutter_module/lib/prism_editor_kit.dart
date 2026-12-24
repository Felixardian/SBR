// Shared prism editor/detail primitives (.36): every secondary page
// (DNS/rules/rule-sets/inbounds/general/nodes/groups/connections/
// logs/settings/tools) builds from these so no material Card/ListTile/
// AppBar styling survives. Layout follows rust-core: grouped glass
// cards (squircle 28), hairlines, values right-aligned, full-screen
// pages, left-edge swipe back level by level.
import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart' as prism;

/// Left-edge right-swipe to go back one level. Only gestures starting
/// within [edgeWidth] of the left edge count, so horizontal scrollers
/// and text fields elsewhere keep their own gestures.
class EdgeSwipeBack extends StatefulWidget {
  const EdgeSwipeBack({super.key, required this.onBack, required this.child});
  final VoidCallback? onBack;
  final Widget child;
  static const double edgeWidth = 28;

  @override
  State<EdgeSwipeBack> createState() => _EdgeSwipeBackState();
}

class _EdgeSwipeBackState extends State<EdgeSwipeBack> {
  double _startX = 0;
  double _dx = 0;
  bool _tracking = false;

  @override
  Widget build(BuildContext context) {
    // Transparent Scaffold host: SnackBars (undo-delete) and keyboard
    // insets keep working now that pages are prism, not material.
    final hosted = material.Scaffold(
      backgroundColor: const Color(0x00000000),
      body: widget.child,
    );
    if (widget.onBack == null) return hosted;
    return GestureDetector(
      behavior: HitTestBehavior.translucent,
      onHorizontalDragStart: (d) {
        _tracking = d.localPosition.dx <= EdgeSwipeBack.edgeWidth;
        _startX = d.localPosition.dx;
        _dx = 0;
      },
      onHorizontalDragUpdate: (d) {
        if (_tracking) _dx = d.localPosition.dx - _startX;
      },
      onHorizontalDragEnd: (d) {
        final velocity = d.primaryVelocity ?? 0;
        if (_tracking && (_dx > 72 || (velocity > 320 && _dx > 24))) {
          widget.onBack!();
        }
        _tracking = false;
        _dx = 0;
      },
      onHorizontalDragCancel: () => _tracking = false,
      child: hosted,
    );
  }
}

/// Glass circular back button (left), optional glass action (right).
class PrismPageHeader extends StatelessWidget {
  const PrismPageHeader({
    super.key,
    required this.title,
    this.subtitle,
    this.onBack,
    this.trailing,
  });
  final String title;
  final String? subtitle;
  final VoidCallback? onBack;
  final Widget? trailing;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    Widget glassButton(IconData icon, VoidCallback? onTap, String tip) {
      return prism.LiquidGlass(
        style: prism.LiquidGlassStyle.pill(colors),
        child: prism.IconButton(
          tooltip: tip,
          onPressed: onTap,
          icon: Icon(icon, size: 20, color: colors.onSurface),
        ),
      );
    }

    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 8),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.center,
        children: [
          if (onBack != null) ...[
            glassButton(material.Icons.chevron_left_rounded, onBack, '返回'),
            const SizedBox(width: 12),
          ],
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(title,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                        fontSize: 24, fontWeight: FontWeight.w700)),
                if (subtitle != null) ...[
                  const SizedBox(height: 3),
                  Text(subtitle!,
                      style: TextStyle(
                          color: colors.onSurfaceVariant, fontSize: 12)),
                ],
              ],
            ),
          ),
          if (trailing != null) trailing!,
        ],
      ),
    );
  }
}

/// Grouped glass card: prism Card rows, squircle only on outer edges,
/// hairlines between. Rows may be [EditorRow]s (pressable) or any
/// widget (inert).
class EditorGroup extends StatelessWidget {
  const EditorGroup({super.key, this.title, this.trailing, required this.rows});
  final String? title;
  final Widget? trailing;
  final List<Widget> rows;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    final visible = rows.where((r) => r is! SizedBox || r.height != 0).toList();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (title != null)
          Padding(
            padding: const EdgeInsets.only(left: 4, top: 18, bottom: 8),
            child: Row(children: [
              Expanded(
                child: Text(title!,
                    style: TextStyle(
                        color: colors.onSurface,
                        fontSize: 17,
                        fontWeight: FontWeight.w600)),
              ),
              if (trailing != null) trailing!,
            ]),
          ),
        for (var i = 0; i < visible.length; i++) ...[
          if (i > 0)
            Container(
              color: colors.surfaceBright,
              child: const Padding(
                padding: EdgeInsets.only(left: 16),
                child: prism.Divider(height: 1),
              ),
            ),
          Builder(builder: (context) {
            final row = visible[i];
            final onTap = row is EditorRow ? row.onTap : null;
            return prism.Card(
              inert: onTap == null,
              onPressed: onTap,
              shape: prism.AppShape.vertical(
                top: i == 0 ? 28 : 0,
                bottom: i == visible.length - 1 ? 28 : 0,
              ),
              padding: EdgeInsets.zero,
              child: row,
            );
          }),
        ],
      ],
    );
  }
}

/// One grouped row: title (+subtitle) left, value/trailing right.
class EditorRow extends StatelessWidget {
  const EditorRow({
    super.key,
    required this.title,
    this.subtitle,
    this.value,
    this.leading,
    this.trailing,
    this.onTap,
    this.chevron = false,
    this.titleColor,
  });
  final String title;
  final String? subtitle;
  final String? value;
  final Widget? leading;
  final Widget? trailing;
  final VoidCallback? onTap;
  final bool chevron;
  final Color? titleColor;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return prism.ListRow(
      padding: const EdgeInsets.symmetric(horizontal: 16),
      minHeight: 52,
      minVerticalPadding: 11,
      leading: leading,
      horizontalTitleGap: leading == null ? null : 12,
      title: Text(title,
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
          style: TextStyle(color: titleColor ?? colors.onSurface, fontSize: 16)),
      subtitle: subtitle == null || subtitle!.isEmpty
          ? null
          : Text(subtitle!,
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13)),
      trailing: Row(mainAxisSize: MainAxisSize.min, children: [
        if (value != null && value!.isNotEmpty)
          Flexible(
            child: Text(value!,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                textAlign: TextAlign.end,
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 15)),
          ),
        if (trailing != null) trailing!,
        if (chevron)
          Text(' ›',
              style: TextStyle(color: colors.onSurfaceVariant, fontSize: 18)),
      ]),
    );
  }
}

class EditorSwitchRow extends StatelessWidget {
  const EditorSwitchRow({
    super.key,
    required this.title,
    this.subtitle,
    required this.value,
    required this.onChanged,
  });
  final String title;
  final String? subtitle;
  final bool value;
  final ValueChanged<bool>? onChanged;

  @override
  Widget build(BuildContext context) => EditorRow(
        title: title,
        subtitle: subtitle,
        trailing: prism.Switch(value: value, onChanged: onChanged),
      );
}

class EditorCheckboxRow extends StatelessWidget {
  const EditorCheckboxRow({
    super.key,
    required this.title,
    this.subtitle,
    required this.value,
    required this.onChanged,
  });
  final String title;
  final String? subtitle;
  final bool value;
  final ValueChanged<bool?>? onChanged;

  @override
  Widget build(BuildContext context) => EditorRow(
        title: title,
        subtitle: subtitle,
        onTap: onChanged == null ? null : () => onChanged!(!value),
        trailing: prism.Checkbox(value: value, onChanged: onChanged),
      );
}

/// Label + prism text field stacked inside a grouped card row.
class EditorTextRow extends StatelessWidget {
  const EditorTextRow({
    super.key,
    required this.label,
    required this.controller,
    this.hint,
    this.keyboardType,
    this.onChanged,
    this.obscureText = false,
    this.maxLines = 1,
    this.enabled = true,
  });
  final String label;
  final TextEditingController controller;
  final String? hint;
  final TextInputType? keyboardType;
  final ValueChanged<String>? onChanged;
  final bool obscureText;
  final int maxLines;
  final bool enabled;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 10, 16, 12),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(label,
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13)),
        const SizedBox(height: 6),
        prism.TextField(
          controller: controller,
          keyboardType: keyboardType,
          onChanged: onChanged,
          obscureText: obscureText,
          maxLines: maxLines,
          enabled: enabled,
          decoration: prism.InputDecoration(hintText: hint, isDense: true),
        ),
      ]),
    );
  }
}

/// Value row that opens a prism selection dialog (replaces material
/// DropdownButton everywhere; values stay right-aligned).
class EditorSelectRow extends StatelessWidget {
  const EditorSelectRow({
    super.key,
    required this.title,
    required this.value,
    required this.options,
    required this.onChanged,
    this.subtitle,
    this.enabled = true,
  });
  final String title;
  final String value;
  final List<String> options;
  final ValueChanged<String>? onChanged;
  final String? subtitle;
  final bool enabled;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return EditorRow(
      title: title,
      subtitle: subtitle,
      value: value.isEmpty ? '未设置' : value,
      chevron: true,
      onTap: !enabled || onChanged == null
          ? null
          : () async {
              final picked = await showEditorSelectDialog(
                context,
                title: title,
                value: value,
                options: options,
              );
              if (picked != null) onChanged!(picked);
            },
      titleColor: enabled ? null : colors.onSurfaceVariant,
    );
  }
}

Future<String?> showEditorSelectDialog(
  BuildContext context, {
  required String title,
  required String value,
  required List<String> options,
}) {
  final all = <String>{...options, if (value.isNotEmpty) value}.toList();
  return prism.showFloatingDialog<String>(
    context: context,
    child: prism.AlertDialog(
      title: title,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxHeight: 420, minWidth: 280),
        child: SingleChildScrollView(
          child: Column(mainAxisSize: MainAxisSize.min, children: [
            for (final option in all)
              EditorRow(
                title: option.isEmpty ? '未设置' : option,
                trailing: option == value
                    ? Icon(material.Icons.check_rounded,
                        size: 20,
                        color: prism.Theme.of(context).colorScheme.primary)
                    : null,
                onTap: () => Navigator.of(context).pop(option),
              ),
          ]),
        ),
      ),
      actions: [
        prism.TextButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('取消'),
        ),
      ],
    ),
  );
}

/// Prism confirm dialog; returns true only on the confirm action.
Future<bool> showEditorConfirm(
  BuildContext context, {
  required String title,
  String? message,
  String confirmLabel = '确定',
  bool destructive = false,
}) async {
  final result = await prism.showFloatingDialog<bool>(
    context: context,
    child: prism.AlertDialog(
      title: title,
      destructive: destructive,
      child: message == null ? null : Text(message),
      actions: [
        prism.TextButton(
          onPressed: () => Navigator.of(context).pop(false),
          child: const Text('取消'),
        ),
        prism.FilledButton(
          onPressed: () => Navigator.of(context).pop(true),
          child: Text(confirmLabel),
        ),
      ],
    ),
  );
  return result ?? false;
}

/// Prism form dialog for add/edit flows (fields supplied by caller,
/// built from EditorTextRow/EditorSelectRow/EditorSwitchRow).
Future<bool> showEditorFormDialog(
  BuildContext context, {
  required String title,
  required WidgetBuilder builder,
  String confirmLabel = '保存',
}) async {
  final result = await prism.showFloatingDialog<bool>(
    context: context,
    child: prism.AlertDialog(
      title: title,
      hasFields: true,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxHeight: 520, minWidth: 300),
        child: SingleChildScrollView(child: Builder(builder: builder)),
      ),
      actions: [
        prism.TextButton(
          onPressed: () => Navigator.of(context).pop(false),
          child: const Text('取消'),
        ),
        prism.FilledButton(
          onPressed: () => Navigator.of(context).pop(true),
          child: Text(confirmLabel),
        ),
      ],
    ),
  );
  return result ?? false;
}

/// Full-width prism save/action button with busy spinner.
class EditorActionButton extends StatelessWidget {
  const EditorActionButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.busy = false,
  });
  final String label;
  final VoidCallback? onPressed;
  final bool busy;

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      width: double.infinity,
      child: prism.FilledButton(
        onPressed: busy ? null : onPressed,
        child: busy
            ? const SizedBox(
                width: 18,
                height: 18,
                child: material.CircularProgressIndicator(strokeWidth: 2),
              )
            : Text(label),
      ),
    );
  }
}

/// Small destructive icon action (replaces bare material trash icons).
class EditorDeleteButton extends StatelessWidget {
  const EditorDeleteButton({super.key, required this.onPressed, this.tooltip = '删除'});
  final VoidCallback? onPressed;
  final String tooltip;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return prism.IconButton(
      tooltip: tooltip,
      onPressed: onPressed,
      icon: Icon(material.Icons.delete_outline_rounded,
          size: 20, color: colors.error),
    );
  }
}

class EditorEmptyRow extends StatelessWidget {
  const EditorEmptyRow({super.key, required this.message});
  final String message;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 18),
      child: Text(message,
          style: TextStyle(color: colors.onSurfaceVariant, fontSize: 15)),
    );
  }
}
