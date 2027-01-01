import 'dart:math' as math;

import 'package:flutter/rendering.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/sbr_card.dart';
import 'package:sbr_flutter_ui/sbr_glass.dart';

/// Scenario costs, NOT observed allocations. Bounds can overlap and a
/// PictureLayer or a blur operation need not allocate a GPU surface.
int rgba(Size size, double dpr) {
  if (size.isEmpty) return 0;
  return (size.width * dpr).ceil() * (size.height * dpr).ceil() * 4;
}

int shadowBytes(Size size, BoxShadow shadow, double dpr) {
  final path = (Offset.zero & size).inflate(shadow.spreadRadius);
  if (path.isEmpty) return 0;
  final halo = (3 * shadow.blurSigma * dpr).ceil();
  return rgba(path.size, dpr) +
      4 *
          (2 * halo * ((path.width * dpr).ceil() + (path.height * dpr).ceil()) +
              4 * halo * halo);
}

Map<String, Object> auditScene(WidgetTester t, {required double dpr}) {
  final root = t.binding.renderViews.single.debugLayer!;
  final layers = [root, ...root.depthFirstIterateChildren()];
  final histogram = <String, int>{};
  for (final layer in layers) {
    histogram.update(
      layer.runtimeType.toString(),
      (n) => n + 1,
      ifAbsent: () => 1,
    );
  }
  final pictures = layers.whereType<PictureLayer>();
  final screen = t.getRect(find.byType(SbrGlassBackground));
  final background = t.widget<SbrGlassBackground>(
    find.byType(SbrGlassBackground),
  );
  final cards = <Size>[];
  final shadowed = <Size>[];
  var boundaries = 0;
  var boundaryBytes = 0;
  var fullBoundaries = 0;
  var cardBoundaries = 0;
  var cardBoundaryBytes = 0;
  var curveBytes = 0;
  final glyphs = <(IconData, int)>{};
  for (final element in t.allElements) {
    final widget = element.widget;
    if (widget is! SbrCardFrame &&
        widget is! Icon &&
        widget is! RepaintBoundary &&
        !(widget is CustomPaint &&
            widget.painter.runtimeType.toString() == '_MemoryCurvePainter')) {
      continue;
    }
    final box = element.findRenderObject();
    if (box is! RenderBox || !box.attached || !box.hasSize) continue;
    final rect = box.localToGlobal(Offset.zero) & box.size;
    if (!screen.overlaps(rect)) continue;
    if (widget is SbrCardFrame) {
      cards.add(box.size);
      if (!widget.flat) shadowed.add(box.size);
    } else if (widget is RepaintBoundary) {
      if (box.debugLayer?.attached != true) continue;
      boundaries++;
      if (box.size == screen.size) fullBoundaries++;
      if (element.findAncestorWidgetOfExactType<SbrCardFrame>() != null) {
        cardBoundaries++;
        cardBoundaryBytes += rgba(box.size, dpr);
      }
      boundaryBytes += rgba(box.size, dpr);
    } else if (widget is Icon) {
      final icon = widget.icon;
      if (icon != null) {
        final size = widget.size ?? IconTheme.of(element).size ?? 24;
        glyphs.add((icon, (size * dpr).ceil() + 2));
      }
    } else {
      curveBytes += rgba(box.size, dpr);
    }
  }
  final shadows = [
    for (final size in shadowed)
      for (final shadow in SbrCardTokens.shadows)
        shadowBytes(size, shadow, dpr),
  ];
  return {
    'layers': layers.length,
    'histogram': histogram,
    'pictureCount': pictures.length,
    'noCachePictures': pictures.where((p) => p.willChangeHint).length,
    'visibleBoundaries': boundaries,
    'boundaryBytes': boundaryBytes,
    'screenBoundaries': fullBoundaries,
    'insideCards': cardBoundaries,
    'insideCardBytes': cardBoundaryBytes,
    'cards': cards.length,
    'shadowPasses': shadows.length,
    'shadowBytes': shadows.fold<int>(0, (a, b) => a + b),
    'maxShadowBytes': shadows.fold<int>(0, math.max),
    'gradientBytes': rgba(screen.size, dpr),
    'backgroundGradient': background.decoration.gradient != null,
    'backgroundGlow': background.glow != null,
    'gradientNoCache': pictures.any(
      (p) => p.willChangeHint && p.canvasBounds == screen,
    ),
    'iconGlyphs': glyphs.length,
    'glyphAlphaBytes': glyphs.fold<int>(0, (a, g) => a + g.$2 * g.$2),
    'curveBytes': curveBytes,
  };
}
