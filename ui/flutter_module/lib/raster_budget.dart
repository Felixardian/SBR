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
  const SbrRasterBudget({super.key, required super.child});

  @override
  RenderObject createRenderObject(BuildContext context) =>
      _BudgetBox(MediaQuery.devicePixelRatioOf(context));

  @override
  void updateRenderObject(
    BuildContext context,
    covariant _BudgetBox renderObject,
  ) {
    renderObject.updateRatio(MediaQuery.devicePixelRatioOf(context));
  }
}

class _BudgetBox extends RenderProxyBox with WidgetsBindingObserver {
  _BudgetBox(this._ratio);
  double _ratio;

  void updateRatio(double value) {
    if (value == _ratio) return;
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
    layer = budget;
    context.pushLayer(budget, super.paint, offset);
  }
}

class SbrRasterBudgetLayer extends ContainerLayer {
  static const maxBytes = 8 << 20;
  double _ratio = 1;
  bool _visible = true;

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

  int _select(ContainerLayer parent, int remaining) {
    for (
      var child = parent.firstChild;
      child != null;
      child = child.nextSibling
    ) {
      if (child is ContainerLayer) {
        remaining = _select(child, remaining);
      } else if (child is PictureLayer) {
        if (child.willChangeHint && _excluded[child] != true) continue;
        final bounds = child.canvasBounds;
        // RGBA estimate at physical DPR, not a GPU allocation measurement.
        final bytes = bounds.isFinite && !bounds.isEmpty
            ? (bounds.width * _ratio).ceil() *
                  (bounds.height * _ratio).ceil() *
                  4
            : maxBytes + 1;
        if (bytes > remaining) {
          if (!child.willChangeHint) {
            _excluded[child] = true;
            child.willChangeHint = true;
          }
        } else {
          remaining -= bytes;
          if (child.willChangeHint) {
            child.willChangeHint = false;
            _excluded[child] = null;
          }
        }
      }
    }
    return remaining;
  }
}
