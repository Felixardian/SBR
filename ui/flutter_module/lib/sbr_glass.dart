import 'dart:ui' as ui;

import 'package:flutter/rendering.dart';
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'sbr_liquid.dart';

enum GlassMode { off, standard, ultra }

/// One capture for the navigator, including sheets. The ambient Prism scope
/// stays off in standard mode so dialogs cannot opt themselves in.
/// Ultra enables all Prism surfaces. Off releases the host; pills keep only
/// the static frost paint, with no input slots or backdrop sampling.
class SbrGlassScene extends StatelessWidget {
  const SbrGlassScene({
    super.key,
    this.mode = GlassMode.standard,
    required this.child,
  });
  final GlassMode mode;

  final Widget child;

  @override
  Widget build(BuildContext context) {
    final enabled =
        mode != GlassMode.off &&
        !MediaQuery.highContrastOf(context) &&
        !MediaQuery.disableAnimationsOf(context) &&
        !MediaQuery.sizeOf(context).isEmpty;
    return prism.LiquidGlassScope(
      enabled: false,
      quality: mode == GlassMode.ultra
          ? prism.LiquidGlassQuality.ultra
          : prism.LiquidGlassQuality.standard,
      child: prism.LiquidGlassHost(
        enabled: enabled,
        child: prism.LiquidGlassGroup(
          child: _GlassAccess(enabled: enabled, child: child),
        ),
      ),
    );
  }
}

/// Prism's route transition creates a second capture host if the navigator
/// itself opts in. Enable the full effect only *below* the route boundary.
class SbrGlassContent extends StatelessWidget {
  const SbrGlassContent({super.key, required this.child});
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final quality = prism.LiquidGlassScope.qualityOf(context);
    return prism.LiquidGlassScope(
      enabled:
          _GlassAccess.of(context) && quality == prism.LiquidGlassQuality.ultra,
      quality: quality,
      child: child,
    );
  }
}

class _GlassAccess extends InheritedWidget {
  const _GlassAccess({required this.enabled, required super.child});

  final bool enabled;

  static bool of(BuildContext context) =>
      context.dependOnInheritedWidgetOfExactType<_GlassAccess>()?.enabled ??
      false;

  @override
  bool updateShouldNotify(_GlassAccess oldWidget) =>
      enabled != oldWidget.enabled;
}

/// The pane takes its size from the button, never from the row or list.
/// Prism clips the shader to the pill and adds the required blur halo only
/// to the input slot. With the host off this keeps the original tint and rim.
class SbrGlassButton extends StatelessWidget {
  const SbrGlassButton({super.key, this.pressed = false, required this.child});

  final bool pressed;
  final Widget child;

  @override
  Widget build(BuildContext context) => SbrLiquid.enabled
      ? SbrLiquidButton(child: child, fallback: child)
      : ClipRect(
          child: prism.LiquidGlass(
            style: prism.LiquidGlassStyle.pill(
              prism.Theme.of(context).colorScheme,
            ),
            pressed: pressed,
            child: child,
          ),
        );
}

/// Only controls that build their own moving panes get a live Prism scope.
/// A switch at rest doesn't request a slot. Keep the lens and its shadow
/// outside the track, without changing the hit target or the layout.
class SbrGlassControl extends StatelessWidget {
  const SbrGlassControl.dock({super.key, required prism.NavigationDock child})
    : _child = child;

  const SbrGlassControl.toggle({super.key, required prism.Switch child})
    : _child = child;

  final Widget _child;

  @override
  Widget build(BuildContext context) {
    if (SbrLiquid.enabled && _child is prism.Switch) {
      final sw = _child;
      return SbrLiquidSwitch(key: sw.key, value: sw.value, onChanged: sw.onChanged);
    }
    final enabled = _GlassAccess.of(context);
    return prism.LiquidGlassScope(
      enabled: enabled,
      quality: prism.LiquidGlassScope.qualityOf(context),
      child: ClipRect(
        clipBehavior: enabled ? Clip.hardEdge : Clip.none,
        clipper: _MotionClip(
          _child is prism.NavigationDock
              ? prism.NavigationDock.heightOf(context)
              : 24,
        ),
        child: _child,
      ),
    );
  }
}

class _MotionClip extends CustomClipper<Rect> {
  const _MotionClip(this.outset);

  final double outset;

  @override
  Rect getClip(Size size) => (Offset.zero & size).inflate(outset);

  @override
  bool shouldReclip(_MotionClip oldClipper) => outset != oldClipper.outset;
}

/// Keep the home gradient and glow in one display list. Changing its identity
/// on each status tick would invalidate otherwise reusable Prism samples.
class SbrGlassBackground extends LeafRenderObjectWidget {
  const SbrGlassBackground({
    super.key,
    required this.decoration,
    required this.glow,
  });

  final BoxDecoration decoration;
  final Color? glow;

  @override
  RenderObject createRenderObject(BuildContext context) =>
      _RenderGlassBackground(decoration, glow);

  @override
  void updateRenderObject(
    BuildContext context,
    _RenderGlassBackground renderObject,
  ) {
    renderObject.update(decoration, glow);
  }
}

class _RenderGlassBackground extends RenderProxyBox {
  _RenderGlassBackground(this._decoration, this._glow);

  BoxDecoration _decoration;
  Color? _glow;
  final _commands = LayerHandle<PictureLayer>();

  void update(BoxDecoration decoration, Color? glow) {
    if (_decoration == decoration && _glow == glow) return;
    _decoration = decoration;
    _glow = glow;
    _commands.layer = null;
    markNeedsPaint();
  }

  @override
  bool get alwaysNeedsCompositing => true;

  @override
  void paint(PaintingContext context, Offset offset) {
    final bounds = offset & size;
    if (bounds.isEmpty) {
      _commands.layer = null;
      return;
    }
    if (_commands.layer?.canvasBounds != bounds) {
      final recorder = ui.PictureRecorder();
      final canvas = Canvas(recorder, bounds)
        ..clipRect(bounds, doAntiAlias: false);
      void draw(BoxDecoration decoration, Rect rect) {
        final painter = decoration.createBoxPainter();
        try {
          painter.paint(
            canvas,
            rect.topLeft,
            ImageConfiguration(size: rect.size),
          );
        } finally {
          painter.dispose();
        }
      }

      draw(_decoration, bounds);
      if (_glow case final glow?) {
        draw(
          BoxDecoration(
            shape: BoxShape.circle,
            gradient: RadialGradient(colors: [glow, glow.withValues(alpha: 0)]),
          ),
          Rect.fromLTWH(bounds.right + 100 - 360, bounds.top - 140, 360, 360),
        );
      }
      // Both fills are cheaper to replay than to cache as a viewport bitmap.
      _commands.layer = PictureLayer(bounds)
        ..willChangeHint = true
        ..picture = recorder.endRecording();
    }
    context.addLayer(_commands.layer!);
  }

  @override
  void dispose() {
    _commands.layer = null;
    super.dispose();
  }
}
