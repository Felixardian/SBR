import 'dart:async';

import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';

/// The Skia GPU resource pool is separate from both decoded images and
/// Flutter's picture raster cache. Impeller may ignore this channel.
abstract final class SbrGpuResources {
  static const foregroundBytes = 24 << 20;

  static void setLimit(int bytes) => unawaited(_send(bytes));

  static Future<void> _send(int bytes) async {
    try {
      await SystemChannels.skia.invokeMethod<void>(
        'Skia.setResourceCacheMaxBytes',
        bytes,
      );
    } on MissingPluginException {
      // No Skia context on this embedder.
    } on PlatformException {
      // Cache tuning must never prevent startup or resume.
    }
  }
}

/// Scope the picture admission budget to one mounted list. A ContainerLayer
/// forwards its children without creating a texture or a new repaint boundary.
class SbrRasterBudget extends SingleChildRenderObjectWidget {
  const SbrRasterBudget({
    super.key,
    required super.child,
    this.fixedOrder = false,
  });

  /// For small, fully retained subtrees inside a scroll transform only.
  /// Slivers still benefit from admission by viewport overlap.
  final bool fixedOrder;

  @override
  RenderObject createRenderObject(BuildContext context) =>
      _BudgetBox(MediaQuery.devicePixelRatioOf(context), fixedOrder);

  @override
  void updateRenderObject(
    BuildContext context,
    covariant _BudgetBox renderObject,
  ) {
    renderObject.update(MediaQuery.devicePixelRatioOf(context), fixedOrder);
  }
}

class _BudgetBox extends RenderProxyBox with WidgetsBindingObserver {
  _BudgetBox(this._ratio, this._fixedOrder);
  bool _fixedOrder;
  double _ratio;

  void update(double value, bool fixedOrder) {
    if (value == _ratio && fixedOrder == _fixedOrder) return;
    _fixedOrder = fixedOrder;
    _ratio = value;
    markNeedsPaint();
  }

  @override
  void attach(PipelineOwner owner) {
    super.attach(owner);
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void detach() {
    WidgetsBinding.instance.removeObserver(this);
    super.detach();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.inactive) return;
    (layer as SbrRasterBudgetLayer?)?.setVisible(
      state == AppLifecycleState.resumed,
    );
  }

  @override
  bool get alwaysNeedsCompositing => true;

  @override
  void paint(PaintingContext context, Offset offset) {
    final budget = (layer as SbrRasterBudgetLayer?) ?? SbrRasterBudgetLayer();
    budget._ratio = _ratio;
    budget._fixedOrder = _fixedOrder;
    budget._visibleRect = offset & size;
    layer = budget;
    context.pushLayer(budget, super.paint, offset);
  }
}

class SbrRasterBudgetLayer extends ContainerLayer {
  static const maxBytes = 8 << 20;
  double _ratio = 1;
  bool _visible = true;
  bool _fixedOrder = false;
  // Viewport rect in the same space accumulated layer offsets produce.
  // Admission is by distance to this rect, not tree order: tree order
  // admitted the top cards and left every card below the fold replaying
  // its shadow blur on each scroll frame.
  Rect _visibleRect = Rect.zero;

  // Weak keys distinguish our vetoes from the painter's original willChange.
  // Neither the budget nor an inactive page owns any pictures or bitmaps.
  final _excluded = Expando<bool>();

  void setVisible(bool value) {
    if (_visible == value) return;
    _visible = value;
    _select(this, value ? maxBytes : 0);
  }

  @override
  void updateSubtreeNeedsAddToScene() {
    // Run before the framework propagates changed hints to retained parents.
    // A nested repaint boundary can replace a picture without repainting us.
    _select(this, _visible ? maxBytes : 0);
    super.updateSubtreeNeedsAddToScene();
  }

  void _select(ContainerLayer parent, int budget) {
    var remaining = budget;
    void admit(PictureLayer picture, int bytes) {
      if (bytes > remaining) {
        if (!picture.willChangeHint) {
          _excluded[picture] = true;
          picture.willChangeHint = true;
        }
      } else {
        remaining -= bytes;
        if (picture.willChangeHint) {
          picture.willChangeHint = false;
          _excluded[picture] = null;
        }
      }
    }

    // (picture, distance to viewport, visible overlap area, bytes)
    final candidates = _fixedOrder
        ? null
        : <(PictureLayer, double, double, int)>[];
    void collect(ContainerLayer node, Offset origin) {
      for (
        var child = node.firstChild;
        child != null;
        child = child.nextSibling
      ) {
        final childOrigin = !_fixedOrder && child is OffsetLayer
            ? origin + child.offset
            : origin;
        if (child is ContainerLayer) {
          collect(child, childOrigin);
        } else if (child is PictureLayer) {
          if (child.willChangeHint && _excluded[child] != true) continue;
          final bounds = child.canvasBounds;
          // RGBA estimate at physical DPR, not a GPU allocation measurement.
          final bytes = bounds.isFinite && !bounds.isEmpty
              ? (bounds.width * _ratio).ceil() *
                    (bounds.height * _ratio).ceil() *
                    4
              : maxBytes + 1;
          if (candidates == null) {
            admit(child, bytes);
            continue;
          }
          final rect = bounds.shift(childOrigin);
          candidates.add((child, _distance(rect), _overlap(rect), bytes));
        }
      }
    }

    collect(parent, Offset.zero);
    if (candidates == null) return;
    // Nearest first; among equally near (all visible) prefer the most
    // visible, so a fully on-screen card is cached before a sliver of
    // the next one instead of tree order deciding.
    candidates.sort((a, b) {
      final byDistance = a.$2.compareTo(b.$2);
      return byDistance != 0 ? byDistance : b.$3.compareTo(a.$3);
    });
    for (final (picture, _, _, bytes) in candidates) {
      admit(picture, bytes);
    }
  }

  double _overlap(Rect rect) {
    final view = _visibleRect;
    if (view.isEmpty || rect.isEmpty) return 0;
    final visible = rect.intersect(view);
    return visible.isEmpty ? 0 : visible.width * visible.height;
  }

  // Gap between a picture and the viewport; 0 when any part is visible.
  double _distance(Rect rect) {
    final view = _visibleRect;
    if (view.isEmpty || rect.isEmpty) return 0;
    final dx = rect.right < view.left
        ? view.left - rect.right
        : rect.left > view.right
        ? rect.left - view.right
        : 0.0;
    final dy = rect.bottom < view.top
        ? view.top - rect.bottom
        : rect.top > view.bottom
        ? rect.top - view.bottom
        : 0.0;
    return dx + dy;
  }
}
