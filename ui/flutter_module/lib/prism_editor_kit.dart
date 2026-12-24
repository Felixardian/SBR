// Shared prism editor/detail primitives (.36): every secondary page
// (DNS/rules/rule-sets/inbounds/general/nodes/groups/connections/
// logs/settings/tools) builds from these so no material Card/ListTile/
// AppBar styling survives. Layout follows rust-core: grouped glass
// cards (squircle 28), hairlines, values right-aligned, full-screen
// pages, right-edge right-to-left swipe back level by level.
import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart' as prism;

/// Right-edge right-to-left swipe to go back one level (user
/// direction). Only gestures starting within [edgeWidth] of the
/// right edge count. One physical swipe must pop exactly one
/// level: nested EdgeSwipeBack layers and the Android system
/// back gesture can all fire for the same swipe, so firing is
/// de-duplicated globally and ignored while another route
/// (editor page/dialog) sits on top of this one.
class EdgeSwipeBack extends StatefulWidget {
  const EdgeSwipeBack({super.key, required this.onBack, required this.child});
  final VoidCallback? onBack;
  final Widget child;
  static const double edgeWidth = 28;
  static int _lastFireMs = 0;
  static int? _lastPointer;
  static bool _lastWasSystem = false;

  static void resetClaimForTest() {
    _lastFireMs = 0;
    _lastPointer = null;
    _lastWasSystem = false;
  }

  /// True when a back action may run now; records it. The same
  /// physical swipe can deliver nested EdgeSwipeBack layers
  /// (same pointer id) plus the Android system back gesture
  /// (cross-source, near-simultaneous): only the first unwinds
  /// a level (.36 popped to the root and exited). Legit rapid
  /// repeats from the same source still go through.
  static bool claimBack({int? pointer, bool system = false}) {
    final now = DateTime.now().millisecondsSinceEpoch;
    final elapsed = now - _lastFireMs;
    if (pointer != null && pointer == _lastPointer && elapsed < 1000) {
      return false;
    }
    if (system != _lastWasSystem && elapsed < 300) return false;
    _lastFireMs = now;
    _lastPointer = pointer;
    _lastWasSystem = system;
    return true;
  }

  @override
  State<EdgeSwipeBack> createState() => _EdgeSwipeBackState();
}

class _EdgeSwipeBackState extends State<EdgeSwipeBack> {
  double _startX = 0;
  double _dx = 0;
  bool _tracking = false;
  int? _pointer;

  @override
  Widget build(BuildContext context) {
    // Transparent Scaffold host: SnackBars (undo-delete) and keyboard
    // insets keep working now that pages are prism, not material.
    final hosted = material.Scaffold(
      backgroundColor: const Color(0x00000000),
      body: widget.child,
    );
    if (widget.onBack == null) return hosted;
    final width = MediaQuery.sizeOf(context).width;
    return Listener(
      onPointerDown: (e) => _pointer = e.pointer,
      child: GestureDetector(
      behavior: HitTestBehavior.translucent,
      onHorizontalDragStart: (d) {
        _tracking =
            d.localPosition.dx >= width - EdgeSwipeBack.edgeWidth &&
            (ModalRoute.of(context)?.isCurrent ?? true);
        _startX = d.localPosition.dx;
        _dx = 0;
      },
      onHorizontalDragUpdate: (d) {
        if (_tracking) _dx = d.localPosition.dx - _startX;
      },
      onHorizontalDragEnd: (d) {
        final velocity = d.primaryVelocity ?? 0;
        if (_tracking &&
            (ModalRoute.of(context)?.isCurrent ?? true) &&
            (_dx < -72 || (velocity < -320 && _dx < -24)) &&
            EdgeSwipeBack.claimBack(pointer: _pointer)) {
          widget.onBack!();
        }
        _tracking = false;
        _dx = 0;
      },
      onHorizontalDragCancel: () => _tracking = false,
      child: hosted,
      ),
    );
  }
}

/// Full-screen editor page (user rule: no half-screen sheets).
/// Replaces prism floating dialogs for every add/edit/select/
/// confirm flow: glass header with back button, scrollable body,
/// actions pinned at the bottom, right-edge swipe / system back
/// pops only this page.
class EditorFullScreenPage extends StatelessWidget {
  const EditorFullScreenPage({
    super.key,
    required this.title,
    this.child,
    this.actions,
  });
  final String title;
  final Widget? child;
  final List<Widget>? actions;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    var body = child;
    // Dialog-era height caps no longer apply on a full page.
    if (body is ConstrainedBox) body = body.child;
    void back() {
      // Only pop while this page is the top route; a late swipe
      // callback after the system gesture already popped it must
      // not pop the page underneath.
      if ((ModalRoute.of(context)?.isCurrent ?? false) &&
          Navigator.of(context).canPop()) {
        Navigator.of(context).pop();
      }
    }

    return EdgeSwipeBack(
      onBack: back,
      child: DecoratedBox(
        decoration: BoxDecoration(
          gradient: colors.brightness == Brightness.light
              ? const LinearGradient(
                  begin: Alignment.topLeft,
                  end: Alignment.bottomRight,
                  colors: [
                    Color(0xFFDFF2F7),
                    Color(0xFFE6F5F1),
                    Color(0xFFEAF7EE),
                  ],
                )
              : null,
          color: colors.brightness == Brightness.light ? null : colors.surface,
        ),
        child: SafeArea(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              PrismPageHeader(title: title, onBack: back),
              Expanded(
                child: SingleChildScrollView(
                  padding: const EdgeInsets.fromLTRB(18, 6, 18, 18),
                  child: body ?? const SizedBox.shrink(),
                ),
              ),
              if (actions != null && actions!.isNotEmpty)
                Padding(
                  padding: const EdgeInsets.fromLTRB(18, 8, 18, 16),
                  child: Row(
                    children: [
                      for (var i = 0; i < actions!.length; i++) ...[
                        if (i > 0) const SizedBox(width: 12),
                        Expanded(child: actions![i]),
                      ],
                    ],
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }
}

/// Push [child] as a full-screen editor page and return its pop
/// result. Accepts the prism.AlertDialog / StatefulBuilder shapes
/// the edit flows already build, extracting title/body/actions;
/// any other widget is pushed as the page itself.
Future<T?> showFullScreenEditor<T>({
  required BuildContext context,
  required Widget child,
}) {
  Widget page(BuildContext context) {
    Widget resolve(Widget widget) {
      if (widget is prism.AlertDialog) {
        return EditorFullScreenPage(
          title: widget.title,
          actions: widget.actions,
          child: widget.child,
        );
      }
      if (widget is StatefulBuilder) {
        return StatefulBuilder(
          builder: (context, refresh) =>
              resolve(widget.builder(context, refresh)),
        );
      }
      return widget;
    }

    return resolve(child);
  }

  return Navigator.of(context).push<T>(
    material.MaterialPageRoute<T>(fullscreenDialog: true, builder: page),
  );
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
                Text(
                  title,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(
                    fontSize: 24,
                    fontWeight: FontWeight.w700,
                  ),
                ),
                if (subtitle != null) ...[
                  const SizedBox(height: 3),
                  Text(
                    subtitle!,
                    style: TextStyle(
                      color: colors.onSurfaceVariant,
                      fontSize: 12,
                    ),
                  ),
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
            child: Row(
              children: [
                Expanded(
                  child: Text(
                    title!,
                    style: TextStyle(
                      color: colors.onSurface,
                      fontSize: 17,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
                if (trailing != null) trailing!,
              ],
            ),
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
          Builder(
            builder: (context) {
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
            },
          ),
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
    this.onSwipeDelete,
    this.dragIndex,
    this.onDropIndex,
  });
  final String title;
  final String? subtitle;
  final String? value;
  final Widget? leading;
  final Widget? trailing;
  final VoidCallback? onTap;
  final bool chevron;
  final Color? titleColor;

  /// Right-to-left row swipe reveals a delete action (no visible
  /// delete button). Edge-starting swipes stay back gestures.
  final VoidCallback? onSwipeDelete;

  /// Long-press drag to reorder: this row's index and the drop
  /// callback receiving the dragged row's index.
  final int? dragIndex;
  final ValueChanged<int>? onDropIndex;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return prism.ListRow(
      padding: const EdgeInsets.symmetric(horizontal: 16),
      minHeight: 52,
      minVerticalPadding: 11,
      leading: leading,
      horizontalTitleGap: leading == null ? null : 12,
      title: Text(
        title,
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
        style: TextStyle(color: titleColor ?? colors.onSurface, fontSize: 16),
      ),
      subtitle: subtitle == null || subtitle!.isEmpty
          ? null
          : Text(
              subtitle!,
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13),
            ),
      trailing: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (value != null && value!.isNotEmpty)
            Flexible(
              child: Text(
                value!,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                textAlign: TextAlign.end,
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 15),
              ),
            ),
          if (trailing != null) trailing!,
          if (chevron)
            Text(
              ' ›',
              style: TextStyle(color: colors.onSurfaceVariant, fontSize: 18),
            ),
        ],
      ),
    );
  }
}

/// Row swipe (right-to-left, starting away from the right edge)
/// reveals a red delete action; tap it to delete, swipe back or
/// tap the row to close. Swipes starting in the right-edge zone
/// belong to EdgeSwipeBack and are ignored here.
class SwipeDeleteRow extends StatefulWidget {
  const SwipeDeleteRow({
    super.key,
    required this.onDelete,
    required this.child,
  });
  final VoidCallback onDelete;
  final Widget child;
  static const double actionWidth = 84;

  @override
  State<SwipeDeleteRow> createState() => _SwipeDeleteRowState();
}

class _SwipeDeleteRowState extends State<SwipeDeleteRow> {
  double _offset = 0;
  bool _tracking = false;

  void _settle() {
    setState(() {
      _offset = _offset < -SwipeDeleteRow.actionWidth / 2
          ? -SwipeDeleteRow.actionWidth
          : 0;
    });
  }

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    final width = MediaQuery.sizeOf(context).width;
    return ClipRRect(
      borderRadius: BorderRadius.circular(28),
      child: Stack(
        children: [
          Positioned.fill(
            child: Align(
              alignment: Alignment.centerRight,
              child: SizedBox(
                width: SwipeDeleteRow.actionWidth,
                child: material.Material(
                  color: colors.error,
                  child: material.InkWell(
                    onTap: () {
                      setState(() => _offset = 0);
                      widget.onDelete();
                    },
                    child: const Center(
                      child: Text(
                        '删除',
                        style: TextStyle(
                          color: Color(0xFFFFFFFF),
                          fontSize: 15,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            ),
          ),
          GestureDetector(
            behavior: HitTestBehavior.translucent,
            onHorizontalDragStart: (d) {
              // Right-edge zone is the back gesture, not row swipe.
              _tracking = d.globalPosition.dx < width - EdgeSwipeBack.edgeWidth;
            },
            onHorizontalDragUpdate: (d) {
              if (!_tracking) return;
              setState(() {
                _offset = (_offset + d.delta.dx).clamp(
                  -SwipeDeleteRow.actionWidth,
                  0.0,
                );
              });
            },
            onHorizontalDragEnd: (_) {
              if (_tracking) _settle();
              _tracking = false;
            },
            onHorizontalDragCancel: () {
              if (_tracking) _settle();
              _tracking = false;
            },
            child: Transform.translate(
              offset: Offset(_offset, 0),
              child: widget.child,
            ),
          ),
        ],
      ),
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
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            label,
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13),
          ),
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
        ],
      ),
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
  return showFullScreenEditor<String>(
    context: context,
    child: prism.AlertDialog(
      title: title,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxHeight: 420, minWidth: 280),
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              for (final option in all)
                EditorRow(
                  title: option.isEmpty ? '未设置' : option,
                  trailing: option == value
                      ? Icon(
                          material.Icons.check_rounded,
                          size: 20,
                          color: prism.Theme.of(context).colorScheme.primary,
                        )
                      : null,
                  onTap: () => Navigator.of(context).pop(option),
                ),
            ],
          ),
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
  final result = await showFullScreenEditor<bool>(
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
  final result = await showFullScreenEditor<bool>(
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
  const EditorDeleteButton({
    super.key,
    required this.onPressed,
    this.tooltip = '删除',
  });
  final VoidCallback? onPressed;
  final String tooltip;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return prism.IconButton(
      tooltip: tooltip,
      onPressed: onPressed,
      icon: Icon(
        material.Icons.delete_outline_rounded,
        size: 20,
        color: colors.error,
      ),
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
      child: Text(
        message,
        style: TextStyle(color: colors.onSurfaceVariant, fontSize: 15),
      ),
    );
  }
}
