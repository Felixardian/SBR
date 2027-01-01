import 'package:flutter/rendering.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/sbr_card.dart';
import 'package:sbr_flutter_ui/sbr_glass.dart';
import 'package:sbr_flutter_ui/raster_budget.dart';
import 'package:sbr_flutter_ui/theme_settings.dart';
import 'runtime_fixture.dart';

Finder get _curve => find.byWidgetPredicate(
  (w) =>
      w is CustomPaint &&
      w.painter.runtimeType.toString() == '_MemoryCurvePainter',
);

List<int> samples(WidgetTester t) =>
    (t.widget<CustomPaint>(_curve).painter as dynamic).samples as List<int>;

PictureLayer recording(WidgetTester t, Finder finder) {
  final nearest = find
      .ancestor(of: finder, matching: find.byType(RepaintBoundary))
      .first;
  final box = t.renderObject<RenderRepaintBoundary>(nearest);
  return box.debugLayer!
      .depthFirstIterateChildren()
      .whereType<PictureLayer>()
      .first;
}

Future<void> tick(WidgetTester t) async {
  await t.pump(const Duration(seconds: 2));
  await t.pump();
}

void main() {
  testWidgets('120 synthetic home ticks keep off captures and layer count flat', (
    t,
  ) async {
    final h = RuntimeFixture()..theme['glass'] = 'off';
    sbrTheme.restore(h.theme);
    final captures = prism.LiquidGlassHost.debugCaptures;
    await h.mount(t, width: 400, height: 3120 / 3.6, dpr: 3.6, running: true);
    await t.pumpAndSettle();
    final reads = h.count('app.memory');
    final bytes = h.count('traffic.todayBytes');
    final root = t.binding.renderViews.single.debugLayer!;
    final initial = root.depthFirstIterateChildren().length;
    var peak = initial;
    for (var i = 0; i < 120; i++) {
      await t.pump(const Duration(seconds: 1));
      await t.pump();
      final size = root.depthFirstIterateChildren().length;
      if (size > peak) peak = size;
      expect(prism.LiquidGlassHost.debugHeldCaptures, 0);
      expect(prism.LiquidGlassHost.debugCaptures, captures);
    }
    final end = root.depthFirstIterateChildren().length;
    debugPrint(
      'SBR_IDLE seconds=120 descendants=$initial peak=$peak end=$end extraReads=${h.count('app.memory') - reads} captures=${prism.LiquidGlassHost.debugCaptures - captures}',
    );
    expect(peak, lessThanOrEqualTo(initial + 2));
    expect(end, lessThanOrEqualTo(initial));
    expect(h.count('traffic.todayBytes') - bytes, 12);
    expect(h.count('app.memory'), reads);
    await h.finish(t);
  });

  testWidgets(
    'changing memory does not rebuild or repaint static page sections',
    (t) async {
      final h = RuntimeFixture()..theme['glass'] = 'off';
      await h.mount(t, height: 2300);
      await h.open(t, '内存信息');
      await t.pumpAndSettle();
      final title = find.text('界面 PSS（已扣 Graphics）');
      final headline = t.widget<Text>(title);
      final background = t.widget<SbrGlassBackground>(
        find.byType(SbrGlassBackground),
      );
      final top = recording(t, title);
      expect(find.text('规则程序（含主表）'), findsNothing);
      expect(find.text('共享空闲缓冲'), findsNothing);
      final curve = recording(t, _curve);
      final count = h.count('app.memory');
      final passes = prism.LiquidGlassHost.debugCaptures;
      for (var i = 0; i < 3; i++) {
        h.memory.addAll({'pss': (70 + i) << 20, 'graphics': 5 << 20});
        await tick(t);
      }
      expect(h.count('app.memory'), count + 3);
      expect(samples(t).last, 67 << 20);
      expect(find.text('67.0 MB', findRichText: true), findsNWidgets(2));
      expect(recording(t, _curve), isNot(same(curve)));
      expect(t.widget<Text>(title), same(headline));
      expect(
        t.widget<SbrGlassBackground>(find.byType(SbrGlassBackground)),
        same(background),
      );
      expect(recording(t, title), same(top));
      expect(prism.LiquidGlassHost.debugCaptures, passes);
      await h.finish(t);
    },
  );

  testWidgets(
    'memory scrolling retains the flat panels, curve and background layers',
    (t) async {
      final h = RuntimeFixture()..theme['glass'] = 'off';
      await h.mount(t, height: 900);
      await h.open(t, '内存信息');
      await t.pumpAndSettle();

      final budget = t.widget<SbrRasterBudget>(find.byType(SbrRasterBudget));
      expect(budget.fixedOrder, true);
      expect(t.widget<SbrCard>(find.byType(SbrCard).first).flat, true);
      final curveWidget = t.widget<CustomPaint>(_curve);
      expect(curveWidget.isComplex, true);
      expect(curveWidget.willChange, false);

      final root = t.binding.renderViews.single.debugLayer!;
      PictureLayer background() =>
          root.depthFirstIterateChildren().whereType<PictureLayer>().firstWhere(
            (layer) =>
                layer.canvasBounds ==
                t.getRect(find.byType(SbrGlassBackground)),
          );

      final before = recording(t, _curve);
      final pageBackground = background();
      final scrollable = t.state<ScrollableState>(find.byType(Scrollable));
      scrollable.position.jumpTo(40);
      await t.pump();
      expect(recording(t, _curve), same(before));
      expect(background(), same(pageBackground));
      await h.finish(t);
    },
  );

  testWidgets(
    'two synthetic minutes, rolling history repaints on shift even with equal tails',
    (t) async {
      final h = RuntimeFixture()..theme['glass'] = 'off';
      await h.mount(t);
      await h.open(t, '内存信息');
      await t.pumpAndSettle();
      final count = h.count('app.memory');
      for (var i = 0; i < 60; i++) {
        h.memory.addAll({'pss': (400 + i) << 20, 'graphics': 300 << 20});
        await tick(t);
      }
      expect(h.count('app.memory'), count + 60);
      expect(samples(t), List<int>.generate(60, (i) => (100 + i) << 20));
      final previous = recording(t, _curve);
      await tick(t);
      expect(samples(t).first, 101 << 20);
      expect(samples(t).last, 159 << 20);
      expect(recording(t, _curve), isNot(same(previous)));
      await h.finish(t);
    },
  );

  testWidgets(
    'off cold launch allocates no samples before the first home snapshot',
    (t) async {
      sbrTheme.restore({});
      final h = RuntimeFixture()..theme['glass'] = 'off';
      final passes = prism.LiquidGlassHost.debugCaptures;
      await h.mount(t);
      await t.pumpAndSettle();
      expect(prism.LiquidGlassHost.debugCaptures, passes);
      expect(prism.LiquidGlassHost.debugHeldCaptures, 0);
      await h.finish(t);
    },
  );

  for (final mode in ['light', 'dark']) {
    testWidgets(
      'home geometry, pencil and off-mode sampling survive $mode and back',
      (t) async {
        final h = RuntimeFixture()
          ..theme.addAll({'glass': 'off', 'themeMode': mode});
        sbrTheme.restore(h.theme);
        final passes = prism.LiquidGlassHost.debugCaptures;
        await h.mount(t, height: 1500, width: 390);
        await t.pumpAndSettle();
        final toggle = find.byKey(const Key('edit-dashboard'));
        final list = find.byKey(const PageStorageKey('home'));
        final bounds = t.getRect(toggle);
        final before = t.getRect(list);
        final surfaceCount = find.byType(SbrCardFrame).evaluate().length;
        expect(surfaceCount, 9);
        expect(find.byType(prism.Switch), findsNothing);
        expect(find.byKey(const Key('connection-card')), findsOneWidget);
        expect(bounds.center.dx, greaterThan(300));
        expect(bounds.center.dy, lessThan(80));
        for (final row in ['未连接', '流量统计', '日志', '内存信息']) {
          expect(find.text(row), findsOneWidget);
        }
        await h.open(t, '内存信息');
        await tick(t);
        await h.back(t);
        await t.pumpAndSettle();
        expect(t.getRect(toggle), bounds);
        expect(t.getRect(list), before);
        expect(find.byType(SbrCardFrame), findsNWidgets(surfaceCount));
        expect(prism.LiquidGlassHost.debugCaptures, passes);
        expect(prism.LiquidGlassHost.debugHeldCaptures, 0);
        await h.finish(t);
      },
    );
  }
}
