import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;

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
    this.padding = SbrCardTokens.padding,
  });
  final EdgeInsets padding;
  final bool isolateContent;
  final Widget child;
  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) {
    final content = DefaultTextStyle.merge(
      style: SbrCardTokens.figures,
      child: child,
    );
    return SbrCardFrame(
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
  const SbrCardFrame({super.key, required this.child});
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final colors = prism.Theme.of(context).colorScheme;
    return CustomPaint(
      painter: const _PanelShadow(),
      foregroundPainter: _PanelEdge(colors.onSurface.withValues(alpha: .055)),
      child: child,
    );
  }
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
