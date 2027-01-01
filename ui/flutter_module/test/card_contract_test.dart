import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/prism_editor_kit.dart';
import 'runtime_fixture.dart';

void main() {
  testWidgets(
    'dashboard cards share the surface tokens, action pills keep theirs',
    (tester) async {
      final host = RuntimeFixture();
      await host.mount(tester);
      expect(SbrTokens.radiusCard, 30);
      for (final name in ['未连接', '流量统计', '日志', '内存信息']) {
        final text = find.text(name).first;
        final card = find
            .ancestor(of: text, matching: find.byType(prism.Card))
            .first;
        final surface = tester.widget<prism.Card>(card);
        expect(surface.radius, 30);
        expect(surface.shape, isA<RoundedSuperellipseBorder>());
        expect(SbrCardTokens.shadows, hasLength(2));
        expect(SbrCardTokens.shadows.every((s) => s.color.a < 0.10), isTrue);
        expect(
          surface.padding,
          name == '未连接' ? EdgeInsets.zero : const EdgeInsets.symmetric(horizontal: 20, vertical: 18),
        );
        final nested = find.descendant(
          of: card,
          matching: find.byType(RepaintBoundary),
        );
        // Exactly one nested boundary where a value ticks on its own
        // (connection waveform, today-bytes), none on static cards:
        // ticking repaints must not replay the whole card shadow, and
        // static cards must not multiply retained raster.
        expect(
          nested,
          name == '未连接' || name == '流量统计'
              ? findsOneWidget
              : findsNothing,
        );
        final style = DefaultTextStyle.of(tester.element(text)).style;
        expect(style.fontFeatures?.any((f) => f.feature == 'tnum'), isTrue);
      }
      expect(
        tester
            .widgetList<prism.Card>(find.byType(prism.Card))
            .any((c) => c.radius == 14),
        isTrue,
      );
      await host.finish(tester);
    },
  );

  for (final brightness in [Brightness.light, Brightness.dark]) {
    testWidgets('narrow home preserves content in $brightness', (tester) async {
      tester.platformDispatcher.platformBrightnessTestValue = brightness;
      addTearDown(tester.platformDispatcher.clearPlatformBrightnessTestValue);
      final host = RuntimeFixture();
      await host.mount(tester, width: 320);
      expect(find.text('流量统计'), findsOneWidget);
      expect(find.text('内存信息'), findsOneWidget);
      expect(tester.takeException(), isNull);
      await host.finish(tester);
    });
  }
}
