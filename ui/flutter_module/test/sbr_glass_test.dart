import 'dart:ui' as ui;

import 'package:flutter/foundation.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/prism_editor_kit.dart';
import 'package:sbr_flutter_ui/sbr_glass.dart';
import 'package:sbr_flutter_ui/theme_settings.dart';

const _size = Size(360, 780);
const _screen = ValueKey('screen');
const _decoration = BoxDecoration(
  gradient: LinearGradient(
    begin: Alignment.topLeft,
    end: Alignment.bottomRight,
    colors: [Color(0xFFBBDBF8), Color(0xFFD2F2EE)],
  ),
);
const _glow = Color(0x590066CC);

Widget _frame(
  Widget child, {
  double density = 4,
  bool contrast = false,
  bool reduceMotion = false,
  Brightness brightness = Brightness.light,
}) {
  return Directionality(
    textDirection: TextDirection.ltr,
    child: MediaQuery(
      data: MediaQueryData(
        size: _size,
        devicePixelRatio: density,
        highContrast: contrast,
        disableAnimations: reduceMotion,
      ),
      child: prism.Theme(
        data: prism.ThemeData(brightness: brightness),
        child: Align(
          alignment: Alignment.topLeft,
          child: SizedBox.fromSize(
            size: _size,
            child: RepaintBoundary(key: _screen, child: child),
          ),
        ),
      ),
    ),
  );
}

void _view(WidgetTester tester) {
  tester.view.devicePixelRatio = 4;
  tester.view.physicalSize = _size * 4;
  addTearDown(tester.view.reset);
}

// Two controls deliberately far apart. Their bounding union would span
// almost the entire window.
Widget _panels({Color glow = _glow, Color badge = const Color(0xFFFF3300)}) =>
    SbrGlassScene(
      child: Stack(
        fit: StackFit.expand,
        children: [
          SbrGlassBackground(decoration: _decoration, glow: glow),
          const Positioned(
            left: 16,
            top: 48,
            width: 136,
            height: 40,
            child: SbrGlassButton(child: SizedBox.expand()),
          ),
          const Positioned(
            left: 43,
            top: 680,
            width: 274,
            height: 62,
            child: SbrGlassButton(child: SizedBox.expand()),
          ),
          Positioned(
            left: 32,
            top: 200,
            width: 20,
            height: 20,
            child: ColoredBox(color: badge),
          ),
        ],
      ),
    );

Future<Uint8List> _pixels(WidgetTester tester) async {
  final boundary = tester.renderObject<RenderRepaintBoundary>(
    find.byKey(_screen),
  );
  final bytes = await tester.runAsync(() async {
    final image = await boundary.toImage(pixelRatio: 2);
    try {
      final data = await image.toByteData(format: ui.ImageByteFormat.rawRgba);
      return data!.buffer.asUint8List(data.offsetInBytes, data.lengthInBytes);
    } finally {
      image.dispose();
    }
  });
  return bytes!;
}

void main() {
  setUp(() => sbrTheme.restore({'glass': 'off'}));
  tearDown(() => sbrTheme.restore({}));
  testWidgets(
    'QHD panels share a single local capture and reuse the static backdrop',
    (tester) async {
      _view(tester);
      await tester.pumpWidget(_frame(_panels()));
      final capture = prism.LiquidGlassHost.debugLastCapture!;
      expect(capture.panes, hasLength(2));
      final first = capture.panes.first;
      final second = capture.panes.last;
      expect(first.pane, const Rect.fromLTWH(16, 48, 136, 40));
      expect(second.pane, const Rect.fromLTWH(43, 680, 274, 62));
      expect(first.level, 0);
      expect(second.level, 0);
      expect(second.atlas, same(first.atlas));
      expect(first.slot.overlaps(second.slot), isFalse);
      for (final p in capture.panes) {
        expect(p.slot.intersect(p.pane), p.pane);
        expect(p.slot.height, lessThanOrEqualTo(p.pane.height + 102));
      }
      expect(
        first.atlas.width * first.atlas.height,
        lessThan(1440 * 3120 ~/ 100),
      );

      final pass = prism.LiquidGlassHost.debugCaptures;
      await tester.pumpWidget(_frame(_panels(badge: const Color(0xFF0066CC))));
      expect(prism.LiquidGlassHost.debugCaptures, greaterThan(pass));
      final unchanged = prism.LiquidGlassHost.debugLastCapture!;
      expect(unchanged.snapshots, 0);
      expect(unchanged.panes.first.atlas, same(first.atlas));

      await tester.pumpWidget(_frame(_panels(glow: const Color(0x5533CC77))));
      expect(prism.LiquidGlassHost.debugLastCapture!.snapshots, 1);
      await tester.pumpWidget(_frame(_panels(), density: 2));
      expect(
        prism.LiquidGlassHost.debugLastCapture!.panes.first.scale,
        lessThan(first.scale),
      );
      await tester.pumpWidget(
        _frame(const SbrGlassScene(child: SizedBox.expand())),
      );
      expect(prism.LiquidGlassHost.debugLastCapture!.panes, isEmpty);
      expect(prism.LiquidGlassHost.debugHeldCaptures, 0);
    },
  );

  testWidgets(
    'accessibility changes drop the captured images and allow re-entry',
    (tester) async {
      _view(tester);
      await tester.pumpWidget(_frame(_panels()));
      expect(prism.LiquidGlassHost.debugHeldCaptures, 2);
      for (final contrast in [true, false]) {
        await tester.pumpWidget(
          _frame(_panels(), contrast: contrast, reduceMotion: !contrast),
        );
        expect(
          tester
              .widget<prism.LiquidGlassHost>(find.byType(prism.LiquidGlassHost))
              .enabled,
          isFalse,
        );
        expect(prism.LiquidGlassHost.debugHeldCaptures, 0);
        await tester.pumpWidget(_frame(_panels()));
        expect(prism.LiquidGlassHost.debugHeldCaptures, 2);
      }
    },
  );

  testWidgets(
    'ordinary surfaces do not sample and only a raised switch adds a lens',
    (tester) async {
      _view(tester);
      const alert = Center(child: prism.AlertDialog(title: 'Info'));
      await tester.pumpWidget(
        _frame(
          const prism.LiquidGlassScope(
            enabled: true,
            quality: prism.LiquidGlassQuality.standard,
            child: prism.LiquidGlassHost(
              enabled: true,
              child: ColoredBox(color: Color(0xFF8EBEDE), child: alert),
            ),
          ),
        ),
      );
      expect(prism.LiquidGlassHost.debugLastCapture!.panes, hasLength(1));
      var changed = false;
      await tester.pumpWidget(
        _frame(
          SbrGlassScene(
            child: Stack(
              children: [
                const Positioned.fill(
                  child: ColoredBox(color: Color(0xFF8EBEDE)),
                ),
                alert,
                Positioned(
                  left: 16,
                  top: 32,
                  child: SbrGlassControl.toggle(
                    child: prism.Switch(
                      value: false,
                      onChanged: (value) => changed = value,
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
      );
      final toggle = find.byType(prism.Switch);
      expect(prism.LiquidGlassHost.debugLastCapture!.panes, isEmpty);
      final press = await tester.startGesture(tester.getCenter(toggle));
      await tester.pump(const Duration(milliseconds: 150));
      await tester.pump(const Duration(milliseconds: 100));
      final lens = prism.LiquidGlassHost.debugLastCapture!.panes.single;
      expect(lens.pane.width, lessThanOrEqualTo(50));
      expect(lens.slot.height, lessThan(80));
      await press.up();
      // Let the tap hold expire even if no frame was scheduled at lift-off.
      await tester.pump(const Duration(milliseconds: 220));
      await tester.pumpAndSettle();
      expect(changed, isTrue);
      expect(prism.LiquidGlassHost.debugLastCapture!.panes, isEmpty);
      expect(prism.LiquidGlassHost.debugHeldCaptures, 0);
    },
  );

  for (final mode in Brightness.values) {
    testWidgets(
      'retained background and button match the original pixels in $mode',
      (tester) async {
        _view(tester);
        final scheme = prism.ThemeData(brightness: mode).colorScheme;
        final decoration = sbrPageDecoration(scheme);
        final glow = sbrGradientGlowColor(scheme);
        Widget page(bool original) {
          const face = SizedBox(width: 120, height: 40);
          final content = Stack(
            fit: StackFit.expand,
            children: [
              if (!original)
                SbrGlassBackground(decoration: decoration, glow: glow),
              if (original && glow != null)
                Positioned(
                  top: -140,
                  right: -100,
                  width: 360,
                  height: 360,
                  child: DecoratedBox(
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      gradient: RadialGradient(
                        colors: [glow, glow.withValues(alpha: 0)],
                      ),
                    ),
                  ),
                ),
              Positioned(
                right: 32,
                top: 64,
                child: original
                    ? prism.LiquidGlass(
                        style: prism.LiquidGlassStyle.pill(scheme),
                        child: face,
                      )
                    : const SbrGlassButton(child: face),
              ),
            ],
          );
          return _frame(
            original
                ? prism.LiquidGlassScope(
                    enabled: true,
                    quality: prism.LiquidGlassQuality.standard,
                    child: prism.LiquidGlassHost(
                      enabled: true,
                      child: prism.LiquidGlassGroup(
                        child: DecoratedBox(
                          decoration: decoration,
                          child: content,
                        ),
                      ),
                    ),
                  )
                : SbrGlassScene(child: content),
            brightness: mode,
          );
        }

        await tester.pumpWidget(page(true));
        await tester.pumpAndSettle();
        final before = await _pixels(tester);
        await tester.pumpWidget(page(false));
        await tester.pumpAndSettle();
        final after = await _pixels(tester);
        expect(
          listEquals(before, after),
          isTrue,
          reason: 'background, tint or rim changed',
        );
      },
    );
  }
}
