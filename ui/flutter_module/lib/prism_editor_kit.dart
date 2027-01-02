// Shared prism editor/detail primitives (.36): every secondary page
// (DNS/rules/rule-sets/inbounds/general/nodes/groups/connections/
// logs/settings/tools) builds from these so no material Card/ListTile/
// AppBar styling survives. Layout follows rust-core: grouped glass
// cards (shared superellipse), hairlines, values right-aligned, full-screen
// pages; back is the Android system gesture only, one level.
import 'dart:convert';
import 'theme_settings.dart';

import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/sbr_glass.dart';
import 'package:sbr_flutter_ui/sbr_card.dart';
import 'package:sbr_flutter_ui/sbr_liquid.dart';
import 'package:liquid_glass_widgets/liquid_glass_widgets.dart' as lgw;

export 'package:sbr_flutter_ui/sbr_card.dart';

/// Collapse repeated `; `-separated segments in an error
/// message. Kernel validation reports one problem per
/// reference, so the same dangling tag referenced by several
/// groups arrives as the identical sentence repeated; show
/// each distinct problem once, in first-seen order.
String dedupeErrorMessage(Object error) {
  final seen = <String>{};
  return [
    for (final segment in error.toString().split('; '))
      if (seen.add(segment)) segment,
  ].join('; ');
}

/// Design tokens: the single source for spacing/type/radius/motion.
/// Pages reference these instead of scattering literals, so the
/// whole app stays on one rhythm (4pt spacing grid, one type scale).
abstract final class SbrTokens {
  // Spacing (4pt grid)
  static const double space4 = 4;
  static const double space8 = 8;
  static const double space12 = 12;
  static const double space16 = 16;
  static const double space20 = 20;
  static const double space24 = 24;
  static const double space28 = 28;
  static const double pageMargin = 16;
  // Type scale
  static const double typeDisplay = 34;
  static const double typePageTitle = 24;
  static const double typeGroupTitle = 17;
  static const double typeRowTitle = 16;
  static const double typeBody = 15;
  static const double typeSecondary = 13;
  static const double typeCaption = 12;
  static const double typeMicro = 11;
  static const FontWeight weightRegular = FontWeight.w400;
  static const FontWeight weightSemibold = FontWeight.w600;
  static const FontWeight weightBold = FontWeight.w700;
  // Radius
  static const double radiusCard = SbrCardTokens.radius;
  static const double radiusInset = 12;
  static const double radiusIcon = 8;
  static const double radiusPill = 999;
  // Icon sizes
  static const double iconRow = 18;
  static const double iconHeader = 20;
  static const double iconFeature = 22;
  // Motion
  static const Duration motionFast = Duration(milliseconds: 200);
  static const Curve motionCurve = Curves.easeOut;
}

/// Semantic palette (icon blocks, status): named colours with dark
/// variants, resolved through the active colour style so
/// monochrome greys them and dark mode lightens them. Pages pass
/// the base colour; never scatter raw hex for semantics.
abstract final class SbrSemantic {
  static const Color blue = Color(0xFF0066CC);
  static const Color purple = Color(0xFF8E2FB8);
  static const Color green = Color(0xFF1E7A34);
  static const Color orange = Color(0xFFB25E00);
  static const Color red = Color(0xFFD70015);
  static const Color teal = Color(0xFF007A75);
  static const Color grey = Color(0xFF636366);

  static Color resolve(Color base, Brightness brightness) {
    var color = base;
    if (sbrTheme.style == prism.ColorStyle.monochrome) {
      final l = color.computeLuminance();
      final v = (90 + l * 110).round().clamp(0, 255);
      color = Color.fromARGB(255, v, v, v);
    } else if (sbrTheme.style == prism.ColorStyle.soft) {
      color = Color.lerp(color, const Color(0xFF808080), 0.30)!;
    }
    if (brightness == Brightness.dark) {
      color = Color.lerp(color, const Color(0xFFFFFFFF), 0.22)!;
    }
    return color;
  }
}

/// Seed adjusted per style: soft desaturates, monochrome greys.
Color _sbrStyleSeed(Color seed, prism.ColorStyle style) => switch (style) {
  prism.ColorStyle.soft => Color.lerp(seed, const Color(0xFF808080), 0.45)!,
  prism.ColorStyle.monochrome => const Color(0xFF808080),
  _ => seed,
};

/// Card fill: theme pale tint, never plain white, always
/// lighter than the page gradient (checked in tests for every
/// accent x style). Dark: deep grey with a whisper of theme.
Color sbrCardColor(Color seed, prism.ColorStyle style, Brightness brightness) {
  if (brightness == Brightness.dark) {
    return Color.lerp(
      const Color(0xFF242424),
      _sbrStyleSeed(seed, style),
      style == prism.ColorStyle.tinted ? 0.17 : 0.10,
    )!;
  }
  final factor = switch (style) {
    prism.ColorStyle.tinted => 0.85,
    prism.ColorStyle.soft => 0.93,
    prism.ColorStyle.monochrome => 0.92,
    prism.ColorStyle.vivid => 0.90,
  };
  return Color.lerp(
    _sbrStyleSeed(seed, style),
    const Color(0xFFFFFFFF),
    factor,
  )!;
}

/// Inset/block fill below the card: same tint family, one step
/// deeper than the card so card > block > inset stays readable.
Color sbrInsetColor(Color seed, prism.ColorStyle style, double whiteFactor) {
  final adjusted = switch (style) {
    prism.ColorStyle.tinted => whiteFactor - 0.06,
    prism.ColorStyle.soft => whiteFactor + 0.04,
    _ => whiteFactor,
  };
  return Color.lerp(
    _sbrStyleSeed(seed, style),
    const Color(0xFFFFFFFF),
    adjusted.clamp(0.0, 1.0),
  )!;
}

const sbrAccentSeeds = [
  Color(0xFF0066CC),
  Color(0xFF0A84FF),
  Color(0xFF8E2FB8),
  Color(0xFF1E7A34),
  Color(0xFFB25E00),
  Color(0xFFD70015),
  Color(0xFF007A75),
];
const sbrAccentNames = ['蓝薄荷', 'iOS 蓝', '紫', '绿', '橙', '红', '青'];
Color get sbrSeed => sbrTheme.custom
    ? Color(0xff000000 | sbrTheme.customColor)
    : sbrAccentSeeds[sbrTheme.accent];

String get sbrSeedLabel => sbrTheme.custom
    ? '#${sbrTheme.customHex}'
    : sbrAccentNames[sbrTheme.accent];

Color sbrDarkSurface(Color seed, prism.ColorStyle style, double depth) {
  final tint = _sbrStyleSeed(seed, style);
  final mix = style == prism.ColorStyle.tinted ? .55 : .36;
  return Color.lerp(
    const Color(0xff0a0b0d),
    Color.lerp(const Color(0xffa0a0a0), tint, mix)!,
    depth,
  )!;
}

List<Color> get _gradientStops {
  if (!sbrTheme.custom) return _sbrGradients[sbrTheme.accent];
  // Keep a lightness gap below cards even for near-white RGB choices.
  final tint = material.HSLColor.fromColor(
    sbrSeed,
  ).withLightness(.46).toColor();
  return [
    for (final t in [.69, .75, .81])
      Color.lerp(tint, const Color(0xffffffff), t)!,
  ];
}

const _sbrGradients = [
  [Color(0xFFC9E7F1), Color(0xFFD3EEE6), Color(0xFFD9F1DF)],
  [Color(0xFFBFDDF8), Color(0xFFCBE6FA), Color(0xFFD8EFFC)],
  [Color(0xFFDCCFF5), Color(0xFFE3D9F7), Color(0xFFEADFF5)],
  [Color(0xFFC2EACD), Color(0xFFCFF0D8), Color(0xFFDCF5E0)],
  [Color(0xFFF6D9B8), Color(0xFFF9E3C4), Color(0xFFFBEED3)],
  [Color(0xFFF6CACA), Color(0xFFF9D8D8), Color(0xFFFBE4E4)],
  [Color(0xFFB8E6E2), Color(0xFFC4EDE9), Color(0xFFD2F2EE)],
];

BoxDecoration sbrPageDecoration(prism.ColorScheme colors) {
  if (colors.brightness == Brightness.dark) {
    return BoxDecoration(color: colors.surface);
  }
  final seed = sbrSeed;
  final stops = switch (sbrTheme.style) {
    prism.ColorStyle.monochrome => const [
      Color(0xFFD9D9D9),
      Color(0xFFE2E2E2),
      Color(0xFFE8E8E8),
    ],
    prism.ColorStyle.tinted => [
      for (final stop in _gradientStops) Color.lerp(stop, seed, 0.10)!,
    ],
    prism.ColorStyle.soft => [
      for (final stop in _gradientStops)
        Color.lerp(stop, const Color(0xFFFFFFFF), 0.35)!,
    ],
    prism.ColorStyle.vivid => _gradientStops,
  };
  return BoxDecoration(
    gradient: LinearGradient(
      begin: Alignment.topLeft,
      end: Alignment.bottomRight,
      colors: stops,
    ),
  );
}

/// Top-right glow over the gradient (main page only);
/// null in dark.
Color? sbrGradientGlowColor(prism.ColorScheme colors) =>
    colors.brightness == Brightness.dark
    ? null
    : _sbrStyleSeed(
        sbrSeed,
        sbrTheme.style,
      ).withValues(alpha: sbrTheme.style == prism.ColorStyle.soft ? 0.2 : 0.35);

/// Host for secondary pages. Back navigation is owned solely by
/// the Android system back gesture/button: left-edge left-to-right
/// swipe (HIG direction; right edge ignored natively), forwarded by MainActivity to
/// Flutter as one popRoute, which pops exactly one level (pushed
/// editor route, or the root PopScope state machine, exiting only
/// at the home root). A custom Dart edge gesture here fired in
/// addition to the system gesture for the same swipe, unwinding
/// two levels and exiting the app from secondary pages (.36/.37),
/// so this widget deliberately recognises no gesture of its own.
/// [onBack] is retained for call-site symmetry with the page back
/// buttons and is not invoked by this widget.
class EdgeSwipeBack extends StatelessWidget {
  const EdgeSwipeBack({super.key, required this.onBack, required this.child});
  final VoidCallback? onBack;
  final Widget child;

  /// Width of the system back-gesture zone at the right edge; row
  /// swipe-to-delete ignores drags starting inside it so it never
  /// fights the system gesture.
  static const double edgeWidth = 28; // left system-back zone

  @override
  Widget build(BuildContext context) {
    // Transparent Scaffold host: SnackBars (undo-delete) and keyboard
    // insets keep working now that pages are prism, not material.
    return material.Scaffold(
      backgroundColor: const Color(0x00000000),
      body: child,
    );
  }
}

/// Full-screen editor page (user rule: no half-screen sheets).
/// Replaces prism floating dialogs for every add/edit/select/
/// confirm flow: glass header with back button, scrollable body,
/// actions pinned at the bottom; system back pops only this page.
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
      // Only pop while this page is the top route.
      if ((ModalRoute.of(context)?.isCurrent ?? false) &&
          Navigator.of(context).canPop()) {
        Navigator.of(context).pop();
      }
    }

    return EdgeSwipeBack(
      onBack: back,
      child: DecoratedBox(
        // Fixed reference gradient (light) / page solid (dark);
        // never colors.surface, which equals the card colour (.43).
        decoration: sbrPageDecoration(colors),
        child: SafeArea(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              PrismPageHeader(title: title, onBack: back),
              Expanded(
                child: SingleChildScrollView(
                  padding: const EdgeInsets.fromLTRB(16, 8, 16, 16),
                  child: body ?? const SizedBox.shrink(),
                ),
              ),
              if (actions != null && actions!.isNotEmpty)
                Padding(
                  padding: const EdgeInsets.fromLTRB(16, 8, 16, 16),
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

  // HIG sheet presentation (user 2026-12-24: conflicts also change):
  // editors rise as a prism sheet with detents/drag-dismiss instead
  // of a full-screen page.
  // Long editors stay full-screen: fields + keyboard do not fit a
  // half sheet. Short menus/selectors use GlassModalSheet instead.
  if (SbrLiquid.enabled) {
    return Navigator.of(context).push<T>(
      material.MaterialPageRoute<T>(fullscreenDialog: true, builder: page),
    );
  }
  Widget sheetBody(BuildContext sheetContext) => SizedBox(
    height: MediaQuery.sizeOf(sheetContext).height * 0.80,
    child: page(sheetContext),
  );
  if (context.getInheritedWidgetOfExactType<prism.ViewScope>() == null) {
    // Bare test/host trees without the app ViewScope: same sheet
    // presentation via material instead of asserting in prism.
    return material.showModalBottomSheet<T>(
      context: context,
      isScrollControlled: true,
      builder: sheetBody,
    );
  }
  return prism.showFormSheet<T>(context: context, builder: sheetBody);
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
      return SbrLiquidIconButton(
        icon: Icon(icon, size: 20, color: colors.onSurface),
        onPressed: onTap,
        fallback: SbrGlassButton(
          child: prism.IconButton(
            tooltip: tip,
            onPressed: onTap,
            icon: Icon(icon, size: 20, color: colors.onSurface),
          ),
        ),
      );
    }

    if (SbrLiquid.enabled) {
      return lgw.GlassAppBar(
        centerTitle: false,
        toolbarHeight: 56,
        leading: onBack == null
            ? null
            : glassButton(material.Icons.chevron_left_rounded, onBack, '返回'),
        title: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          mainAxisSize: MainAxisSize.min,
          children: [
            Text(
              title,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(fontSize: 24, fontWeight: FontWeight.w700),
            ),
            if (subtitle != null)
              Text(
                subtitle!,
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 12),
              ),
          ],
        ),
        actions: trailing == null ? null : [trailing!],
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

/// Marks a grouped row's press action; [SbrGroupCard] turns it into
/// a prism Card press surface with the right outer corners.
class SbrPressRow extends StatelessWidget {
  const SbrPressRow({super.key, required this.onTap, required this.child});
  final VoidCallback? onTap;
  final Widget child;
  @override
  Widget build(BuildContext context) => child;
}

/// Pressable grouped card (home/tools/profiles/proxy): each row is
/// a real prism Card press surface, squircle corners only on outer
/// edges, hairlines between. Editor pages use [EditorGroup] (inert
/// cards, rows own taps); both share tokens so they read as one set.
class SbrGroupCard extends StatelessWidget {
  const SbrGroupCard({super.key, this.hairlineInset = 16, required this.rows});
  final double hairlineInset;
  final List<Widget> rows;
  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    // A long group in one RepaintBoundary rasterizes the whole tall column
    // as a single layer (proxy groups run to 100+ rows): first scroll pays
    // for every row and Graphics holds the full-height texture. Past a
    // screenful, isolate per row so only visible rows rasterize; short
    // cards keep the single boundary.
    final long = rows.length > 8;
    Widget rowAt(int i) {
      final row = rows[i];
      final onTap = switch (row) {
        SbrPressRow r => r.onTap,
        SbrIconRow r => r.onTap,
        _ => null,
      };
      final child = row is SbrPressRow ? row.child : row;
      final content = DefaultTextStyle.merge(
        style: SbrCardTokens.figures,
        child: child,
      );
      final card = SbrLiquid.enabled
          ? GestureDetector(
              behavior: HitTestBehavior.opaque,
              onTap: onTap,
              child: content,
            )
          : prism.Card(
              inert: onTap == null,
              onPressed: onTap,
              shape: prism.AppShape.vertical(
                top: i == 0 ? SbrTokens.radiusCard : 0,
                bottom: i == rows.length - 1 ? SbrTokens.radiusCard : 0,
              ),
              padding: EdgeInsets.zero,
              child: content,
            );
      return long ? RepaintBoundary(child: card) : card;
    }

    final column = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        for (var i = 0; i < rows.length; i++) ...[
          if (i > 0)
            Container(
              color: colors.surfaceBright,
              child: Padding(
                padding: EdgeInsets.only(left: hairlineInset),
                child: const prism.Divider(height: 1),
              ),
            ),
          rowAt(i),
        ],
      ],
    );
    if (SbrLiquid.enabled) {
      return SbrLiquidCard(
        radius: SbrTokens.radiusCard,
        child: long ? column : RepaintBoundary(child: column),
      );
    }
    return SbrCardFrame(child: long ? column : RepaintBoundary(child: column));
  }
}

/// One row of a grouped card as a standalone sliver item (see
/// [SbrCardSegmentFrame]): long lists build only rows near the viewport
/// while the stacked segments keep the grouped-card look.
class SbrGroupRowSegment extends StatelessWidget {
  const SbrGroupRowSegment({
    super.key,
    required this.first,
    required this.last,
    this.hairlineInset = 16,
    required this.row,
  });
  final bool first, last;
  final double hairlineInset;
  final Widget row;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    final onTap = switch (row) {
      SbrPressRow r => r.onTap,
      SbrIconRow r => r.onTap,
      _ => null,
    };
    final current = row;
    final child = current is SbrPressRow ? current.child : current;
    return SbrCardSegmentFrame(
      top: first,
      bottom: last,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (!first)
            Container(
              color: colors.surfaceBright,
              child: Padding(
                padding: EdgeInsets.only(left: hairlineInset),
                child: const prism.Divider(height: 1),
              ),
            ),
          prism.Card(
            inert: onTap == null,
            onPressed: onTap,
            shape: prism.AppShape.vertical(
              top: first ? SbrTokens.radiusCard : 0,
              bottom: last ? SbrTokens.radiusCard : 0,
            ),
            padding: EdgeInsets.zero,
            child: DefaultTextStyle.merge(
              style: SbrCardTokens.figures,
              child: child,
            ),
          ),
        ],
      ),
    );
  }
}

/// Icon row: 30dp semantic squircle icon, label, right value,
/// chevron. Tint resolves through [SbrSemantic] (dark/monochrome).
class SbrIconRow extends StatelessWidget {
  static final _outline = <IconData, IconData>{
    material.Icons.account_tree_rounded: material.Icons.account_tree_outlined,
    material.Icons.backup_rounded: material.Icons.backup_outlined,
    material.Icons.description_rounded: material.Icons.description_outlined,
    material.Icons.dns_rounded: material.Icons.dns_outlined,
    material.Icons.download_rounded: material.Icons.download_outlined,
    material.Icons.http_rounded: material.Icons.http_outlined,
    material.Icons.hub_rounded: material.Icons.hub_outlined,
    material.Icons.info_rounded: material.Icons.info_outlined,
    material.Icons.layers_rounded: material.Icons.layers_outlined,
    material.Icons.list_rounded: material.Icons.list_outlined,
    material.Icons.location_on_rounded: material.Icons.location_on_outlined,
    material.Icons.monitor_rounded: material.Icons.monitor_outlined,
    material.Icons.palette_rounded: material.Icons.palette_outlined,
    material.Icons.schedule_rounded: material.Icons.schedule_outlined,
    material.Icons.settings_rounded: material.Icons.settings_outlined,
    material.Icons.task_alt_rounded: material.Icons.task_alt_outlined,
    material.Icons.tune_rounded: material.Icons.tune_outlined,
    material.Icons.verified_user_rounded: material.Icons.verified_user_outlined,
    material.Icons.workspace_premium_rounded:
        material.Icons.workspace_premium_outlined,
  };

  const SbrIconRow({
    super.key,
    required this.icon,
    required this.tint,
    required this.label,
    this.value = '',
    this.blueLabel = false,
    this.onTap,
  });
  final IconData icon;
  final Color tint;
  final String label;
  final String value;
  final bool blueLabel;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    final row = prism.ListRow(
      padding: const EdgeInsets.symmetric(horizontal: SbrTokens.pageMargin),
      minHeight: 52,
      minVerticalPadding: 11,
      leading: sbrTheme.filledIcons
          ? Container(
              key: ValueKey('filled-$label'),
              width: 30,
              height: 30,
              decoration: BoxDecoration(
                color: SbrSemantic.resolve(tint, colors.brightness),
                borderRadius: BorderRadius.circular(SbrTokens.radiusIcon),
              ),
              child: Icon(
                icon,
                color: const Color(0xFFFFFFFF),
                size: SbrTokens.iconRow,
              ),
            )
          : SizedBox.square(
              key: ValueKey('outline-$label'),
              dimension: 30,
              child: Icon(
                _outline[icon] ?? icon,
                size: 23,
                color: SbrSemantic.resolve(tint, colors.brightness),
              ),
            ),
      horizontalTitleGap: SbrTokens.space12,
      title: Text(
        label,
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
        style: TextStyle(
          color: blueLabel ? colors.primary : colors.onSurface,
          fontSize: SbrTokens.typeRowTitle,
        ),
      ),
      trailing: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (value.isNotEmpty)
            Flexible(
              child: Text(
                value,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                textAlign: TextAlign.end,
                style: TextStyle(
                  color: colors.onSurfaceVariant,
                  fontSize: SbrTokens.typeRowTitle,
                ),
              ),
            ),
          Text(
            ' ›',
            style: TextStyle(
              color: colors.onSurfaceVariant,
              fontSize: SbrTokens.typeGroupTitle,
            ),
          ),
        ],
      ),
    );
    return SbrPressRow(onTap: onTap, child: row);
  }
}

/// Unified empty/loading panel: one card, body type, page margin.
class SbrEmptyPanel extends StatelessWidget {
  const SbrEmptyPanel({super.key, required this.message});
  final String message;
  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return SbrCard(
      child: Text(
        message,
        style: TextStyle(
          color: colors.onSurfaceVariant,
          fontSize: SbrTokens.typeBody,
        ),
      ),
    );
  }
}

/// Grouped glass card: prism Card rows, squircle only on outer edges,
/// hairlines between. Rows may be [EditorRow]s (pressable) or any
/// widget (inert).
Widget _editorGroupFrame({required Widget child}) {
  if (SbrLiquid.enabled) {
    return SbrLiquidCard(radius: SbrTokens.radiusCard, child: child);
  }
  return SbrCardFrame(child: child);
}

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
            padding: const EdgeInsets.only(left: 4, top: 16, bottom: 8),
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
        if (visible.isNotEmpty)
          _editorGroupFrame(
            // Long editor lists (local nodes/groups) isolate per row past a
            // screenful instead of rasterizing one tall column layer; see
            // SbrGroupCard.
            child: Builder(
              builder: (context) {
                final long = visible.length > 8;
                Widget rowAt(int i) {
                  // Rows own their tap/swipe/drag (EditorRow handles onTap
                  // itself): extracting onTap here only worked for direct
                  // EditorRows, so EditorSelectRow / EditorCheckboxRow
                  // (which build an EditorRow internally) were dead to taps
                  // (.39 condition editor). Card stays inert.
                  final card = SbrLiquid.enabled
                      ? DefaultTextStyle.merge(
                          style: SbrCardTokens.figures,
                          child: visible[i],
                        )
                      : prism.Card(
                          inert: true,
                          onPressed: null,
                          shape: prism.AppShape.vertical(
                            top: i == 0 ? SbrTokens.radiusCard : 0,
                            bottom: i == visible.length - 1
                                ? SbrTokens.radiusCard
                                : 0,
                          ),
                          padding: EdgeInsets.zero,
                          child: DefaultTextStyle.merge(
                            style: SbrCardTokens.figures,
                            child: visible[i],
                          ),
                        );
                  return long ? RepaintBoundary(child: card) : card;
                }

                final column = Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    for (var i = 0; i < visible.length; i++) ...[
                      if (i > 0)
                        Container(
                          color: colors.surfaceBright,
                          child: const Padding(
                            padding: EdgeInsets.only(left: 16),
                            child: prism.Divider(height: 1),
                          ),
                        ),
                      rowAt(i),
                    ],
                  ],
                );
                return long ? column : RepaintBoundary(child: column);
              },
            ),
          ),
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
    if (SbrLiquid.enabled && onSwipeDelete == null && dragIndex == null) {
      return lgw.GlassListTile(
        leading: leading,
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
                  style: TextStyle(
                    color: colors.onSurfaceVariant,
                    fontSize: 15,
                  ),
                ),
              ),
            if (trailing != null) trailing!,
            if (chevron)
              Text(
                ' ›',
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 17),
              ),
          ],
        ),
        onTap: onTap,
      );
    }
    Widget row = prism.ListRow(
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
              style: TextStyle(color: colors.onSurfaceVariant, fontSize: 17),
            ),
        ],
      ),
    );
    if (onTap != null) {
      row = GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap: onTap,
        child: row,
      );
    }
    if (onSwipeDelete != null) {
      row = SwipeDeleteRow(onDelete: onSwipeDelete!, child: row);
    }
    if (dragIndex != null && onDropIndex != null) {
      final content = row;
      row = DragTarget<int>(
        onAcceptWithDetails: (details) {
          if (details.data != dragIndex) onDropIndex!(details.data);
        },
        builder: (context, candidate, rejected) => LongPressDraggable<int>(
          data: dragIndex,
          feedback: material.Material(
            elevation: 6,
            borderRadius: BorderRadius.circular(16),
            child: SizedBox(width: 320, child: content),
          ),
          childWhenDragging: Opacity(opacity: 0.35, child: content),
          child: content,
        ),
      );
    }
    return row;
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
    return ClipRRect(
      borderRadius: BorderRadius.circular(16),
      child: Stack(
        children: [
          // Delete layer exists only while swiped open: rows are
          // translucent glass, so a resident red layer shows through
          // at rest.
          if (_offset < 0)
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
              _tracking = d.globalPosition.dx > EdgeSwipeBack.edgeWidth;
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
    trailing: SbrLiquidSwitch(
      value: value,
      onChanged: onChanged,
      fallback: SbrGlassControl.toggle(
        child: prism.Switch(value: value, onChanged: onChanged),
      ),
    ),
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
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            label,
            style: TextStyle(color: colors.onSurfaceVariant, fontSize: 13),
          ),
          const SizedBox(height: 6),
          if (SbrLiquid.enabled)
            lgw.GlassTextField(
              controller: controller,
              placeholder: hint,
              keyboardType: keyboardType,
              onChanged: onChanged,
              maxLines: maxLines,
              enabled: enabled,
              obscureText: obscureText,
              quality: SbrLiquid.chrome,
            )
          else if (obscureText)
            prism.SecretTextFormField(
              controller: controller,
              decoration: prism.InputDecoration(hintText: hint, isDense: true),
            )
          else
            prism.TextField(
              controller: controller,
              keyboardType: keyboardType,
              onChanged: onChanged,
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
  if (SbrLiquid.enabled) {
    return showSbrLiquidSelectSheet(
      context,
      title: title,
      value: value,
      options: all,
    );
  }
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
  if (SbrLiquid.enabled) {
    final result = await lgw.GlassDialog.show<bool>(
      context: context,
      title: title,
      message: message,
      quality: SbrLiquid.chrome,
      actions: [
        lgw.GlassDialogAction(
          label: '取消',
          onPressed: () => Navigator.of(context).pop(false),
        ),
        lgw.GlassDialogAction(
          label: confirmLabel,
          isPrimary: !destructive,
          isDestructive: destructive,
          onPressed: () => Navigator.of(context).pop(true),
        ),
      ],
    );
    return result ?? false;
  }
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
    if (SbrLiquid.enabled) {
      return SizedBox(
        width: double.infinity,
        child: lgw.GlassButton.custom(
          onTap: busy ? () {} : (onPressed ?? () {}),
          useOwnLayer: true,
          quality: SbrLiquid.chrome,
          style: lgw.GlassButtonStyle.prominent,
          child: busy
              ? const SizedBox(
                  width: 18,
                  height: 18,
                  child: prism.ActivityIndicator(size: 20),
                )
              : Text(label),
        ),
      );
    }
    return SizedBox(
      width: double.infinity,
      child: prism.FilledButton(
        onPressed: busy ? null : onPressed,
        child: busy
            ? const SizedBox(
                width: 18,
                height: 18,
                child: prism.ActivityIndicator(size: 20),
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
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 16),
      child: Text(
        message,
        style: TextStyle(color: colors.onSurfaceVariant, fontSize: 15),
      ),
    );
  }
}

/// JSON syntax-highlighting controller (keys blue, strings purple,
/// numbers/booleans/null orange), matching the reference editor.
/// Highlighting is display-only; [text] is untouched.
class JsonHighlightController extends TextEditingController {
  JsonHighlightController({super.text});

  static final RegExp _token = RegExp(
    r'("(?:\\.|[^"\\])*")(\s*:)?|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?|\btrue\b|\bfalse\b|\bnull\b',
  );

  @override
  TextSpan buildTextSpan({
    required BuildContext context,
    TextStyle? style,
    required bool withComposing,
  }) {
    final dark =
        prism.Theme.of(context).colorScheme.brightness == Brightness.dark;
    final keyColor = dark ? const Color(0xFF64B5F6) : const Color(0xFF1976D2);
    final stringColor = dark
        ? const Color(0xFFCE93D8)
        : const Color(0xFF8E24AA);
    final literalColor = dark
        ? const Color(0xFFFFB74D)
        : const Color(0xFFE65100);
    final spans = <TextSpan>[];
    var last = 0;
    for (final match in _token.allMatches(text)) {
      if (match.start > last) {
        spans.add(TextSpan(text: text.substring(last, match.start)));
      }
      final string = match.group(1);
      if (string != null) {
        final isKey = match.group(2) != null;
        spans.add(
          TextSpan(
            text: string,
            style: TextStyle(color: isKey ? keyColor : stringColor),
          ),
        );
        if (isKey) spans.add(TextSpan(text: match.group(2)));
      } else {
        spans.add(
          TextSpan(
            text: match.group(0),
            style: TextStyle(color: literalColor),
          ),
        );
      }
      last = match.end;
    }
    if (last < text.length) spans.add(TextSpan(text: text.substring(last)));
    return TextSpan(style: style, children: spans);
  }
}

/// Screenshot-style form row: label left, value right-aligned and
/// editable inline (node editor 基础信息/认证/选项 groups).
class EditorValueTextRow extends StatelessWidget {
  const EditorValueTextRow({
    super.key,
    required this.label,
    required this.controller,
    this.hint,
    this.keyboardType,
    this.obscureText = false,
  });
  final String label;
  final TextEditingController controller;
  final String? hint;
  final TextInputType? keyboardType;
  final bool obscureText;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
      child: Row(
        children: [
          SizedBox(
            width: 104,
            child: Text(
              label,
              style: TextStyle(color: colors.onSurface, fontSize: 15),
            ),
          ),
          Expanded(
            child: prism.TextField(
              controller: controller,
              keyboardType: keyboardType,
              obscureText: obscureText,
              textAlign: TextAlign.end,
              style: TextStyle(color: colors.onSurfaceVariant, fontSize: 15),
              decoration: prism.InputDecoration(
                hintText: hint ?? '未设置',
                isDense: true,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// Code-style JSON editor, FlClash-style: soft wrap stays on and
/// each gutter cell is as tall as its logical line's wrapped visual
/// lines, so line numbers stay aligned with line starts. Syntax
/// highlighting, undo/redo + format toolbar and in-text search.
/// Formatting is explicit (toolbar), the text is otherwise untouched.
class JsonCodeEditor extends StatefulWidget {
  const JsonCodeEditor({super.key, required this.controller});
  final JsonHighlightController controller;

  @override
  State<JsonCodeEditor> createState() => _JsonCodeEditorState();
}

class _JsonCodeEditorState extends State<JsonCodeEditor> {
  static const double _fontSize = 12;
  static const double _lineHeight = _fontSize * 1.45;
  final _undo = UndoHistoryController();
  final _editorScroll = ScrollController();
  final _gutterScroll = ScrollController();
  final _searchController = TextEditingController();
  bool _searchOpen = false;
  String? _notice;
  int _matchIndex = -1;
  // Wrapped-height cache: recomputed only when text, width or the
  // text scaler changes.
  String? _heightText;
  double _heightWidth = -1;
  TextScaler? _heightScaler;
  List<double> _heights = const [];

  static const _codeStyle = TextStyle(
    fontFamily: 'monospace',
    fontSize: _fontSize,
    height: 1.45,
  );

  int get _lineCount => '\n'.allMatches(widget.controller.text).length + 1;

  int get _currentLine {
    final offset = widget.controller.selection.baseOffset;
    if (offset < 0) return -1;
    final end = offset.clamp(0, widget.controller.text.length);
    return '\n'.allMatches(widget.controller.text.substring(0, end)).length;
  }

  /// Height of every logical line after soft wrapping at [width],
  /// measured with the same style/scaler the field renders with.
  List<double> _lineHeights(double width, TextScaler scaler) {
    final text = widget.controller.text;
    if (text == _heightText &&
        width == _heightWidth &&
        scaler == _heightScaler) {
      return _heights;
    }
    final painter = TextPainter(textDirection: TextDirection.ltr);
    final heights = <double>[];
    for (final line in text.split('\n')) {
      painter
        ..text = TextSpan(text: line.isEmpty ? ' ' : line, style: _codeStyle)
        ..textScaler = scaler
        ..layout(maxWidth: width);
      heights.add(painter.height);
    }
    painter.dispose();
    _heightText = text;
    _heightWidth = width;
    _heightScaler = scaler;
    return _heights = heights;
  }

  List<int> get _matches {
    final query = _searchController.text;
    if (query.isEmpty) return const [];
    final text = widget.controller.text.toLowerCase();
    final needle = query.toLowerCase();
    final found = <int>[];
    var at = text.indexOf(needle);
    while (at >= 0) {
      found.add(at);
      at = text.indexOf(needle, at + needle.length);
    }
    return found;
  }

  @override
  void initState() {
    super.initState();
    widget.controller.addListener(_onText);
    _editorScroll.addListener(_syncGutter);
  }

  @override
  void dispose() {
    widget.controller.removeListener(_onText);
    _editorScroll.removeListener(_syncGutter);
    _undo.dispose();
    _editorScroll.dispose();
    _gutterScroll.dispose();
    _searchController.dispose();
    super.dispose();
  }

  void _onText() {
    if (mounted) setState(() {});
  }

  void _syncGutter() {
    if (!_gutterScroll.hasClients || !_editorScroll.hasClients) return;
    final target = _editorScroll.offset.clamp(
      0.0,
      _gutterScroll.position.maxScrollExtent,
    );
    if ((_gutterScroll.offset - target).abs() > 0.5) {
      _gutterScroll.jumpTo(target);
    }
  }

  void _format() {
    try {
      final decoded = jsonDecode(widget.controller.text);
      widget.controller.text = const JsonEncoder.withIndent(
        '  ',
      ).convert(decoded);
      setState(() => _notice = '已格式化');
    } catch (e) {
      setState(() => _notice = 'JSON 无效，无法格式化：$e');
    }
  }

  void _stepMatch(int delta) {
    final matches = _matches;
    if (matches.isEmpty) {
      setState(() => _notice = '没有匹配');
      return;
    }
    _matchIndex = (_matchIndex + delta) % matches.length;
    if (_matchIndex < 0) _matchIndex += matches.length;
    final start = matches[_matchIndex];
    widget.controller.selection = TextSelection(
      baseOffset: start,
      extentOffset: start + _searchController.text.length,
    );
    // Scroll the match line into view.
    final line = '\n'
        .allMatches(widget.controller.text.substring(0, start))
        .length;
    if (_editorScroll.hasClients) {
      final target = (line * _lineHeight - 80).clamp(
        0.0,
        _editorScroll.position.maxScrollExtent,
      );
      _editorScroll.animateTo(
        target,
        duration: const Duration(milliseconds: 200),
        curve: Curves.easeOut,
      );
    }
    setState(() => _notice = '${_matchIndex + 1}/${matches.length}');
  }

  Widget _tool(IconData icon, String tip, VoidCallback? onTap) {
    final colors = prism.Theme.of(context).colorScheme;
    return prism.IconButton(
      tooltip: tip,
      onPressed: onTap,
      icon: Icon(
        icon,
        size: 18,
        color: onTap == null ? colors.onSurfaceVariant : colors.onSurface,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Row(
          children: [
            ValueListenableBuilder<UndoHistoryValue>(
              valueListenable: _undo,
              builder: (context, value, _) => Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  _tool(
                    material.Icons.undo_rounded,
                    '撤销',
                    value.canUndo ? _undo.undo : null,
                  ),
                  _tool(
                    material.Icons.redo_rounded,
                    '重做',
                    value.canRedo ? _undo.redo : null,
                  ),
                ],
              ),
            ),
            _tool(material.Icons.format_align_left_rounded, '格式化', _format),
            _tool(
              material.Icons.search_rounded,
              '搜索',
              () => setState(() => _searchOpen = !_searchOpen),
            ),
            const Spacer(),
            if (_notice != null)
              Flexible(
                child: Text(
                  _notice!,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    color: colors.onSurfaceVariant,
                    fontSize: 12,
                  ),
                ),
              ),
          ],
        ),
        if (_searchOpen)
          Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: Row(
              children: [
                Expanded(
                  child: prism.TextField(
                    controller: _searchController,
                    autofocus: true,
                    onChanged: (_) => setState(() => _matchIndex = -1),
                    onSubmitted: (_) => _stepMatch(1),
                    decoration: const prism.InputDecoration(
                      hintText: '搜索',
                      isDense: true,
                    ),
                  ),
                ),
                _tool(
                  material.Icons.keyboard_arrow_up_rounded,
                  '上一个',
                  () => _stepMatch(-1),
                ),
                _tool(
                  material.Icons.keyboard_arrow_down_rounded,
                  '下一个',
                  () => _stepMatch(1),
                ),
              ],
            ),
          ),
        Expanded(
          child: LayoutBuilder(
            builder: (context, constraints) {
              // Gutter 46 + gap 10 + right inset 12; the field gets
              // the rest, and wrapped heights are measured at
              // exactly that width.
              final textWidth = constraints.maxWidth - 46 - 10 - 12;
              final heights = _lineHeights(
                textWidth,
                MediaQuery.textScalerOf(context),
              );
              final current = _currentLine;
              return Padding(
                padding: const EdgeInsets.symmetric(vertical: 16),
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    SizedBox(
                      width: 46,
                      child: ListView.builder(
                        controller: _gutterScroll,
                        physics: const NeverScrollableScrollPhysics(),
                        itemCount: _lineCount,
                        itemBuilder: (context, index) => SizedBox(
                          height: heights[index],
                          child: Align(
                            alignment: Alignment.topRight,
                            child: Text(
                              '${index + 1}',
                              style: _codeStyle.copyWith(
                                color: index == current
                                    ? colors.primary
                                    : colors.onSurfaceVariant,
                                fontWeight: index == current
                                    ? FontWeight.w700
                                    : null,
                              ),
                            ),
                          ),
                        ),
                      ),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: prism.TextField(
                        controller: widget.controller,
                        undoController: _undo,
                        scrollController: _editorScroll,
                        expands: true,
                        maxLines: null,
                        textAlignVertical: TextAlignVertical.top,
                        keyboardType: TextInputType.multiline,
                        autocorrect: false,
                        enableSuggestions: false,
                        style: _codeStyle,
                        decoration: const prism.InputDecoration(
                          hintText: '配置 JSON',
                          isDense: true,
                          filled: false,
                          border: prism.NoInputBorder(),
                          enabledBorder: prism.NoInputBorder(),
                          focusedBorder: prism.NoInputBorder(),
                          contentPadding: EdgeInsets.zero,
                        ),
                      ),
                    ),
                    const SizedBox(width: 12),
                  ],
                ),
              );
            },
          ),
        ),
      ],
    );
  }
}
