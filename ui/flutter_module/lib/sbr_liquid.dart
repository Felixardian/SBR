import 'package:flutter/widgets.dart';
import 'package:liquid_glass_widgets/liquid_glass_widgets.dart' as lgw;

import 'theme_settings.dart';
import 'package:prism_ui/prism_ui.dart' as prism;

/// Trial adapter for liquid_glass_widgets 1.37.0 (pinned).
///
/// Gated by the existing theme glass setting: `off` renders the original
/// prism/material fallback everywhere, so the trial is fully revertible
/// from the theme page without uninstalling. `standard` uses the
/// lightweight shader for chrome and shader-free minimal for dense
/// cards/lists (memory); `ultra` upgrades chrome to premium and cards
/// to standard.
abstract final class SbrLiquid {
  static bool get enabled => sbrTheme.glass != 'off';
  static bool get ultra => sbrTheme.glass == 'ultra';

  /// Chrome: bottom/top bars, buttons, switches, segmented, search.
  static lgw.GlassQuality get chrome =>
      ultra ? lgw.GlassQuality.premium : lgw.GlassQuality.standard;

  /// Dense surfaces: cards and list rows. Minimal is BackdropFilter-only
  /// (zero shader) in standard mode to bound Graphics memory.
  static lgw.GlassQuality get dense =>
      ultra ? lgw.GlassQuality.standard : lgw.GlassQuality.minimal;
}

class SbrLiquidSwitch extends StatelessWidget {
  const SbrLiquidSwitch({
    super.key,
    required this.value,
    required this.onChanged,
    this.fallback,
  });
  final bool value;
  final ValueChanged<bool>? onChanged;
  final Widget? fallback;

  @override
  Widget build(BuildContext context) {
    if (!SbrLiquid.enabled) {
      return fallback ?? prism.Switch(value: value, onChanged: onChanged);
    }
    return lgw.GlassSwitch(
      value: value,
      onChanged: onChanged,
      quality: SbrLiquid.chrome,
    );
  }
}

class SbrLiquidSegmented<T> extends StatelessWidget {
  const SbrLiquidSegmented({
    super.key,
    required this.segments,
    required this.value,
    required this.onChanged,
    this.fallback,
  });
  final List<(T, String)> segments;
  final T value;
  final ValueChanged<T> onChanged;
  final Widget? fallback;

  @override
  Widget build(BuildContext context) {
    if (!SbrLiquid.enabled) {
      return fallback ??
          prism.SegmentedControl<T>(
            segments: segments,
            value: value,
            onChanged: onChanged,
          );
    }
    final index = segments.indexWhere((s) => s.$1 == value);
    return lgw.GlassSegmentedControl(
      segments: [for (final s in segments) lgw.GlassSegment(label: s.$2)],
      selectedIndex: index < 0 ? lgw.GlassSegmentedControl.noSelection : index,
      onSegmentSelected: (i) => onChanged(segments[i].$1),
      quality: SbrLiquid.chrome,
    );
  }
}

class SbrLiquidSearch extends StatelessWidget {
  const SbrLiquidSearch({
    super.key,
    required this.hintText,
    required this.onChanged,
    this.fallback,
  });
  final String hintText;
  final ValueChanged<String> onChanged;
  final Widget? fallback;

  @override
  Widget build(BuildContext context) {
    if (!SbrLiquid.enabled) {
      return fallback ??
          prism.SearchField(onChanged: onChanged, hintText: hintText);
    }
    return lgw.GlassSearchBar(
      placeholder: hintText,
      onChanged: onChanged,
      quality: SbrLiquid.chrome,
    );
  }
}

/// Text/icon button surface. The child keeps its own tap handling when it
/// is already a button; [onTap] is only for plain label children.
class SbrLiquidButton extends StatelessWidget {
  const SbrLiquidButton({
    super.key,
    required this.child,
    this.onTap,
    this.prominent = false,
    required this.fallback,
  });
  final Widget child;
  final VoidCallback? onTap;
  final bool prominent;
  final Widget fallback;

  @override
  Widget build(BuildContext context) {
    if (!SbrLiquid.enabled) return fallback;
    if (onTap == null) {
      return lgw.GlassContainer(
        shape: const lgw.LiquidRoundedSuperellipse(borderRadius: 999),
        quality: SbrLiquid.chrome,
        child: child,
      );
    }
    return lgw.GlassButton.custom(
      onTap: onTap!,
      useOwnLayer: true,
      quality: SbrLiquid.chrome,
      style: prominent
          ? lgw.GlassButtonStyle.prominent
          : lgw.GlassButtonStyle.filled,
      child: child,
    );
  }
}

class SbrLiquidIconButton extends StatelessWidget {
  const SbrLiquidIconButton({
    super.key,
    required this.icon,
    required this.onPressed,
    required this.fallback,
  });
  final Widget icon;
  final VoidCallback? onPressed;
  final Widget fallback;

  @override
  Widget build(BuildContext context) {
    if (!SbrLiquid.enabled) return fallback;
    return lgw.GlassIconButton(
      icon: icon,
      onPressed: onPressed,
      quality: SbrLiquid.chrome,
    );
  }
}

/// Glass card surface for SbrCard / grouped frames.
class SbrLiquidCard extends StatelessWidget {
  const SbrLiquidCard({
    super.key,
    required this.child,
    this.padding = EdgeInsets.zero,
    this.radius = 30,
    this.onTap,
  });
  final Widget child;
  final EdgeInsets padding;
  final double radius;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final card = lgw.GlassContainer.card(
      padding: padding,
      shape: lgw.LiquidRoundedSuperellipse(borderRadius: radius),
      quality: SbrLiquid.dense,
      child: child,
    );
    if (onTap == null) return card;
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onTap,
      child: card,
    );
  }
}

class SbrLiquidListTile extends StatelessWidget {
  const SbrLiquidListTile({
    super.key,
    this.leading,
    required this.title,
    this.subtitle,
    this.trailing,
    this.onTap,
    required this.fallback,
  });
  final Widget? leading;
  final Widget title;
  final Widget? subtitle;
  final Widget? trailing;
  final VoidCallback? onTap;
  final Widget fallback;

  @override
  Widget build(BuildContext context) {
    if (!SbrLiquid.enabled) return fallback;
    return lgw.GlassListTile(
      leading: leading,
      title: title,
      subtitle: subtitle,
      trailing: trailing,
      onTap: onTap,
    );
  }
}

typedef SbrLiquidMenuItem = ({String label, bool danger, VoidCallback onTap});

/// Short menus/selectors: half sheet. Long editors stay full-screen
/// (see showFullScreenEditor) — a half sheet cramps fields + keyboard.
Future<void> showSbrLiquidMenuSheet(
  BuildContext context, {
  required String title,
  required List<SbrLiquidMenuItem> items,
}) {
  return lgw.GlassModalSheet.show<void>(
    context: context,
    quality: SbrLiquid.chrome,
    builder: (sheetContext) => SafeArea(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 16),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 8),
              child: Text(
                title,
                style: const TextStyle(
                  fontSize: 17,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ),
            for (final item in items)
              lgw.GlassListTile(
                title: Text(
                  item.label,
                  style: item.danger
                      ? const TextStyle(color: Color(0xFFFF3B30))
                      : null,
                ),
                onTap: () {
                  Navigator.of(sheetContext).pop();
                  item.onTap();
                },
              ),
          ],
        ),
      ),
    ),
  );
}

/// Short selector: half sheet with check on the current value.
Future<String?> showSbrLiquidSelectSheet(
  BuildContext context, {
  required String title,
  required String value,
  required List<String> options,
}) {
  return lgw.GlassModalSheet.show<String>(
    context: context,
    quality: SbrLiquid.chrome,
    builder: (sheetContext) => SafeArea(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 16),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 8),
              child: Text(
                title,
                style: const TextStyle(
                  fontSize: 17,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ),
            Flexible(
              child: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    for (final option in options)
                      lgw.GlassListTile(
                        title: Text(option.isEmpty ? '未设置' : option),
                        trailing: option == value
                            ? const Text('✓', style: TextStyle(fontSize: 18))
                            : null,
                        onTap: () => Navigator.of(sheetContext).pop(option),
                      ),
                  ],
                ),
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

/// Short action menu anchor: half sheet when liquid is on, original
/// popup menu otherwise.
class SbrLiquidMenuAnchor extends StatelessWidget {
  const SbrLiquidMenuAnchor({
    super.key,
    required this.title,
    required this.itemsBuilder,
    required this.fallback,
    this.enabled = true,
  });
  final String title;
  final List<SbrLiquidMenuItem> Function() itemsBuilder;
  final Widget fallback;
  final bool enabled;

  @override
  Widget build(BuildContext context) {
    if (!SbrLiquid.enabled) return fallback;
    return lgw.GlassIconButton(
      icon: const Text('⋮', style: TextStyle(fontSize: 20)),
      quality: SbrLiquid.chrome,
      onPressed: enabled
          ? () => showSbrLiquidMenuSheet(
              context,
              title: title,
              items: itemsBuilder(),
            )
          : null,
    );
  }
}
