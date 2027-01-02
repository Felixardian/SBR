import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'sbr_liquid.dart';

/// Content panels only. Capsules, switches, buttons and inset controls keep
/// their own shapes. Prism still owns the tint, focus ring and pressed state.
abstract final class SbrCardTokens {
  static const radius = 30.0;
  static const padding = EdgeInsets.symmetric(horizontal: 20, vertical: 18);
  static const shape = RoundedSuperellipseBorder(
    borderRadius: BorderRadius.all(Radius.circular(radius)),
  );
  static const figures = TextStyle(
    fontFeatures: [FontFeature.tabularFigures()],
  );
  static const shadows = [
    // One contact shadow replaces the old 1dp and 6dp passes.
    BoxShadow(color: Color(0x10102840), offset: Offset(0, 1), blurRadius: 2),
    BoxShadow(
      color: Color(0x12102840),
      offset: Offset(0, 10),
      blurRadius: 23,
      spreadRadius: -4,
    ),
  ];
}

class SbrCard extends StatelessWidget {
  const SbrCard({
    super.key,
    required this.child,
    this.onPressed,
    this.isolateContent = true,
    this.flat = false,
    this.padding = SbrCardTokens.padding,
  });
  final EdgeInsets padding;
  final bool isolateContent;
  final bool flat;
  final Widget child;
  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) {
    final content = DefaultTextStyle.merge(
      style: SbrCardTokens.figures,
      child: child,
    );
    if (SbrLiquid.enabled && !flat) {
      return SbrLiquidCard(
        padding: padding,
        radius: SbrCardTokens.radius,
        onTap: onPressed,
        child: isolateContent ? RepaintBoundary(child: content) : content,
      );
    }
    return SbrCardFrame(
      flat: flat,
      child: prism.Card(
        inert: onPressed == null,
        onPressed: onPressed,
        radius: SbrCardTokens.radius,
        shape: SbrCardTokens.shape,
        padding: padding,
        child: isolateContent ? RepaintBoundary(child: content) : content,
      ),
    );
  }
}

/// Grouped rows use one frame so no shadow can appear between adjacent rows.
class SbrCardFrame extends StatelessWidget {
  const SbrCardFrame({super.key, required this.child, this.flat = false});
  final bool flat;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return CustomPaint(
      painter: flat ? null : const _PanelShadow(),
      foregroundPainter: _PanelEdge(
        colors.onSurface.withValues(alpha: flat ? .09 : .055),
      ),
      child: child,
    );
  }
}

/// One row of a grouped card rendered as its own sliver item, so a long
/// group (100+ proxy nodes) only builds/rasterizes rows near the viewport
/// instead of one tall Column layer. The shadow/edge are drawn per segment:
/// sides always, rounded ends only on the first/last row, so stacked
/// segments still read as a single card with no shadow between rows.
class SbrCardSegmentFrame extends StatelessWidget {
  const SbrCardSegmentFrame({
    super.key,
    required this.top,
    required this.bottom,
    required this.child,
  });
  final bool top, bottom;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return CustomPaint(
      painter: _SegmentShadow(top: top, bottom: bottom),
      foregroundPainter: _SegmentEdge(
        colors.onSurface.withValues(alpha: .055),
        top: top,
        bottom: bottom,
      ),
      child: child,
    );
  }
}

RoundedSuperellipseBorder _segmentShape(bool top, bool bottom) =>
    RoundedSuperellipseBorder(
      borderRadius: BorderRadius.vertical(
        top: top ? const Radius.circular(SbrCardTokens.radius) : Radius.zero,
        bottom: bottom
            ? const Radius.circular(SbrCardTokens.radius)
            : Radius.zero,
      ),
    );

class _SegmentShadow extends CustomPainter {
  const _SegmentShadow({required this.top, required this.bottom});
  final bool top, bottom;

  @override
  void paint(Canvas canvas, Size size) {
    final rect = Offset.zero & size;
    final shape = _segmentShape(top, bottom);
    canvas.save();
    // Same exterior clip as the whole-card frame, plus a vertical bound so
    // a middle segment's shadow stays beside its own rows: no darkening of
    // the rows above/below, and the side shadow stays continuous.
    canvas.clipRect(
      Rect.fromLTRB(
        -72,
        top ? -72 : 0,
        size.width + 72,
        size.height + (bottom ? 72 : 0),
      ),
    );
    final exterior = Path()
      ..fillType = PathFillType.evenOdd
      ..addRect(rect.inflate(72))
      ..addPath(shape.getOuterPath(rect), Offset.zero);
    canvas.clipPath(exterior);
    for (final layer in SbrCardTokens.shadows) {
      final bounds = rect.shift(layer.offset).inflate(layer.spreadRadius);
      if (bounds.isEmpty) continue;
      canvas.drawPath(shape.getOuterPath(bounds), layer.toPaint());
    }
    canvas.restore();
  }

  @override
  bool shouldRepaint(_SegmentShadow old) =>
      top != old.top || bottom != old.bottom;
}

class _SegmentEdge extends CustomPainter {
  const _SegmentEdge(this.color, {required this.top, required this.bottom});
  final Color color;
  final bool top, bottom;

  @override
  void paint(Canvas canvas, Size size) {
    const r = SbrCardTokens.radius;
    const inset = .25;
    final w = size.width, h = size.height;
    final path = Path()
      ..moveTo(inset, top ? r : 0)
      ..lineTo(inset, h - (bottom ? r : 0));
    if (bottom) {
      path.arcToPoint(
        Offset(r, h - inset),
        radius: const Radius.circular(r - inset),
      );
      path.lineTo(w - r, h - inset);
      path.arcToPoint(
        Offset(w - inset, h - r),
        radius: const Radius.circular(r - inset),
      );
    } else {
      path.moveTo(w - inset, h);
    }
    path.lineTo(w - inset, top ? r : 0);
    if (top) {
      path.arcToPoint(
        Offset(w - r, inset),
        radius: const Radius.circular(r - inset),
      );
      path.lineTo(r, inset);
      path.arcToPoint(
        const Offset(inset, r),
        radius: const Radius.circular(r - inset),
      );
    }
    canvas.drawPath(
      path,
      Paint()
        ..color = color
        ..style = PaintingStyle.stroke
        ..strokeWidth = .5,
    );
  }

  @override
  bool shouldRepaint(_SegmentEdge old) =>
      color != old.color || top != old.top || bottom != old.bottom;
}

class _PanelShadow extends CustomPainter {
  const _PanelShadow();

  @override
  void paint(Canvas canvas, Size size) {
    final rect = Offset.zero & size;
    canvas.save();
    // Shadows must not darken Prism's translucent fill or the gradient below it.
    final exterior = Path()
      ..fillType = PathFillType.evenOdd
      ..addRect(rect.inflate(72))
      ..addPath(SbrCardTokens.shape.getOuterPath(rect), Offset.zero);
    canvas.clipPath(exterior);
    for (final layer in SbrCardTokens.shadows) {
      final bounds = rect.shift(layer.offset).inflate(layer.spreadRadius);
      if (bounds.isEmpty) continue;
      canvas.drawPath(
        SbrCardTokens.shape.getOuterPath(bounds),
        layer.toPaint(),
      );
    }
    canvas.restore();
  }

  @override
  bool shouldRepaint(_PanelShadow oldDelegate) => false;
}

class _PanelEdge extends CustomPainter {
  const _PanelEdge(this.color);
  final Color color;

  @override
  void paint(Canvas canvas, Size size) {
    SbrCardTokens.shape
        .copyWith(side: BorderSide(color: color, width: .5))
        .paint(canvas, Offset.zero & size);
  }

  @override
  bool shouldRepaint(_PanelEdge oldDelegate) => color != oldDelegate.color;
}
