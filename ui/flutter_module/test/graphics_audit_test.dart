import 'dart:convert';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'graphics_audit.dart';
import 'runtime_fixture.dart';

void main() {
  test('round each texture edge up and include shadow spread and halo', () {
    expect(rgba(const Size(1.1, 2.1), 2), 3 * 5 * 4);
    expect(rgba(Size.zero, 3.6), 0);
    expect(
      shadowBytes(const Size(100, 50), const BoxShadow(spreadRadius: -2), 2),
      192 * 92 * 4,
    );
    expect(
      shadowBytes(const Size(100, 50), const BoxShadow(blurRadius: 26), 2),
      greaterThan(200 * 100 * 4),
    );
  });

  // The view uses target geometry. No screenshots or GPU counters are
  // needed for these estimates.
  for (final running in [false, true]) {
    testWidgets('QHD portrait glass off, running=$running', (t) async {
      final h = RuntimeFixture()..theme['glass'] = 'off';
      await h.mount(
        t,
        width: 400,
        height: 3120 / 3.6,
        dpr: 3.6,
        running: running,
      );
      await t.pumpAndSettle();
      final count = prism.LiquidGlassHost.debugCaptures;
      Map<String, Object> read(String scene) {
        final data = auditScene(t, dpr: 3.6);
        debugPrint(
          'SBR_AUDIT ${jsonEncode({'scene': scene, 'running': running, ...data})}',
          wrapWidth: 8192,
        );
        expect(data['gradientBytes'], 1440 * 3120 * 4);
        expect(data['gradientNoCache'], true);
        expect(data['pictureCount'], greaterThan(0));
        expect(data['layers'], greaterThan(data['pictureCount'] as int));
        expect(data['shadowPasses'], 0);
        expect(prism.LiquidGlassHost.debugHeldCaptures, 0);
        expect(prism.LiquidGlassHost.debugCaptures, count);
        return data;
      }

      final top = read('home');
      expect(top['cards'], greaterThan(0));
      expect(top['curveBytes'], 0);
      expect(top['iconGlyphs'], greaterThan(0));
      await t.scrollUntilVisible(
        find.text('内存信息'),
        180,
        scrollable: find.byType(Scrollable).first,
      );
      await t.pumpAndSettle();
      read('scrolled');
      await h.open(t, '内存信息');
      await t.pumpAndSettle();
      final memory = read('memory');
      expect(memory['curveBytes'], greaterThan(0));
      expect(memory['cards'], lessThan(top['cards'] as int));
      expect(memory['shadowPasses'], 0);
      expect(memory['shadowBytes'], 0);
      expect(memory['backgroundGradient'], false);
      expect(memory['backgroundGlow'], false);
      await h.finish(t);
    });
  }
}
