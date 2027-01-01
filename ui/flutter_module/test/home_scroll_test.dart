import 'package:flutter/rendering.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/earth.dart';
import 'package:sbr_flutter_ui/raster_budget.dart';
import 'package:sbr_flutter_ui/sbr_card.dart';
import 'package:sbr_flutter_ui/theme_settings.dart';
import 'runtime_fixture.dart';

void main() {
  for (final glass in ['off', 'standard', 'ultra']) {
    testWidgets('retained dashboard through a drag and metrics ($glass)', (
      t,
    ) async {
      final h = RuntimeFixture()..theme['glass'] = glass;
      sbrTheme.restore(h.theme);
      await t.runAsync(EarthAtlas.load);
      await h.mount(t, width: 400, height: 650, dpr: 3.6, running: true);
      await t.pumpAndSettle();
      final root = t.binding.renderViews.single.debugLayer!;
      final budget = root
          .depthFirstIterateChildren()
          .whereType<SbrRasterBudgetLayer>()
          .single;
      final pos = t
          .state<ScrollableState>(find.byType(Scrollable).first)
          .position;
      final builds = <String, int>{};
      final old = debugOnRebuildDirtyWidget;
      addTearDown(() => debugOnRebuildDirtyWidget = old);
      debugOnRebuildDirtyWidget = (e, built) {
        final w = e.widget;
        if (w is SbrCard || w is ValueListenableBuilder) {
          final key = w is SbrCard ? 'card' : 'ticker';
          builds.update(key, (n) => n + 1, ifAbsent: () => 1);
        }
      };
      final hints = <PictureLayer, bool>{};
      final backgrounds = <PictureLayer>{};
      final wave = <PictureLayer>{};
      final cardPaints = <PictureLayer>{};
      final meterReads = h.count('dashboard.metrics');
      final records = EarthPainter.debugPictureRecords;
      final rasters = EarthPainter.debugRasterRecords;
      final hits = EarthPainter.debugPictureHits;
      final waveFinder = find.byKey(const Key('connection-waveform'));
      final before = t.widget<CustomPaint>(waveFinder).painter;
      final first = t.getTopLeft(waveFinder);
      expect(records, greaterThan(0));
      var flips = 0, peak = 0;
      void sample() {
        var eligible = 0;
        for (final p
            in budget.depthFirstIterateChildren().whereType<PictureLayer>()) {
          if (hints.containsKey(p) && hints[p] != p.willChangeHint) flips++;
          hints[p] = p.willChangeHint;
          final s = p.canvasBounds.size;
          if (!p.willChangeHint)
            eligible += (s.width * 3.6).ceil() * (s.height * 3.6).ceil() * 4;
          if (s.height == 36 && s.width > 250) wave.add(p);
          if (s.width == 368 && s.height >= 76) cardPaints.add(p);
        }
        if (eligible > peak) peak = eligible;
        backgrounds.addAll(
          root.depthFirstIterateChildren().whereType<PictureLayer>().where(
            (p) =>
                p.canvasBounds.size == const Size(400, 650) && p.willChangeHint,
          ),
        );
      }

      sample();
      final layers = budget
          .depthFirstIterateChildren()
          .whereType<PictureLayer>()
          .toList();
      final initial = cardPaints.length;
      expect(initial, greaterThan(0));
      final drag = pos.drag(DragStartDetails(), () {});
      for (var i = 0; i < 80; i++) {
        final delta = i % 40 < 20 ? -22.0 : 22.0;
        drag.update(
          DragUpdateDetails(
            globalPosition: Offset.zero,
            primaryDelta: delta,
            delta: Offset(0, delta),
          ),
        );
        await t.pump(const Duration(milliseconds: 40));
        sample();
        expect(
          budget.depthFirstIterateChildren().whereType<PictureLayer>(),
          orderedEquals(layers),
        );
        if (i == 19) {
          expect(t.getTopLeft(waveFinder).dy, lessThan(first.dy - 300));
        }
      }
      debugPrint(
        'PROBE $glass builds=$builds flips=$flips bg=${backgrounds.length} wave=${wave.length} pictures=${cardPaints.length}/$initial newMap=${EarthPainter.debugPictureRecords - records} reads=${h.count('dashboard.metrics') - meterReads} peak=$peak max=${pos.maxScrollExtent}',
      );
      expect(h.count('dashboard.metrics') - meterReads, 3);
      expect(builds, isEmpty);
      expect(flips, 0);
      expect(peak, inInclusiveRange(1, SbrRasterBudgetLayer.maxBytes));
      expect(backgrounds, hasLength(1));
      expect(cardPaints, hasLength(initial));
      expect(wave, hasLength(1));
      expect(t.widget<CustomPaint>(waveFinder).painter, same(before));
      expect(EarthPainter.debugPictureRecords, records);
      expect(EarthPainter.debugPictureHits, hits);
      expect(EarthPainter.debugRasterRecords, rasters);
      debugOnRebuildDirtyWidget = old;
      drag.end(DragEndDetails(primaryVelocity: 0));
      await t.pumpAndSettle();
      expect(t.widget<CustomPaint>(waveFinder).painter, isNot(same(before)));
      sample();
      expect(wave, hasLength(2));
      expect(find.textContaining('今天 4'), findsOneWidget);
      expect(backgrounds, hasLength(1));
      await h.finish(t);
    });
  }

  testWidgets('non-visual group updates preserve Home during a fling', (
    t,
  ) async {
    final h = RuntimeFixture();
    await h.mount(t, width: 400, height: 650, running: true);
    await t.pumpAndSettle();
    final card = find.byKey(const Key('connection-card'));
    final before = t.widget<SbrCard>(card);
    final pos = t
        .state<ScrollableState>(find.byType(Scrollable).first)
        .position;
    final drag = pos.drag(DragStartDetails(), () {});
    drag.update(
      DragUpdateDetails(
        globalPosition: Offset.zero,
        primaryDelta: -30,
        delta: const Offset(0, -30),
      ),
    );
    drag.end(
      DragEndDetails(
        primaryVelocity: -1450,
        velocity: const Velocity(pixelsPerSecond: Offset(0, -1450)),
      ),
    );
    await t.pump();
    expect(pos.isScrollingNotifier.value, isTrue);
    h.events.success({
      'schemaVersion': 1,
      'sequence': ++h.sequence,
      'event': 'groups.snapshot',
      'payload': {'groups': [], 'isLoading': true},
    });
    await t.pump(const Duration(milliseconds: 32));
    expect(t.widget<SbrCard>(card), same(before));
    await t.pumpAndSettle();
    expect(pos.pixels, greaterThan(30));
    await h.finish(t);
  });
}
