import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/main.dart';
import 'package:sbr_flutter_ui/raster_budget.dart';
import 'package:sbr_flutter_ui/sbr_card.dart';
import 'graphics_audit.dart';
import 'runtime_fixture.dart';

void main() {
  testWidgets('GPU resource cap, one trim per background cycle and restore', (
    t,
  ) async {
    final calls = <int>[];
    final channel = SystemChannels.skia;
    final messenger = t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel, (call) async {
      expect(call.method, 'Skia.setResourceCacheMaxBytes');
      calls.add(call.arguments as int);
      return true;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    configureGraphicsMemoryCache();
    final h = RuntimeFixture();
    await h.mount(t);
    await h.lifecycle(t, AppLifecycleState.inactive);
    await h.lifecycle(t, AppLifecycleState.hidden);
    await h.lifecycle(t, AppLifecycleState.paused);
    await h.lifecycle(t, AppLifecycleState.resumed);
    expect(calls, [24 << 20, 0, 24 << 20]);
    expect(h.count('app.memoryClear'), 0);
    messenger.setMockMethodCallHandler(
      channel,
      (_) async => throw PlatformException(code: 'unsupported'),
    );
    await h.lifecycle(t, AppLifecycleState.paused);
    messenger.setMockMethodCallHandler(channel, null);
    await h.lifecycle(t, AppLifecycleState.resumed);
    expect(t.takeException(), isNull);
    await h.finish(t);
  });

  testWidgets('two shadow passes and no nested boundary per static tile', (
    t,
  ) async {
    final h = RuntimeFixture()..theme['glass'] = 'off';
    await h.mount(t, height: 3120 / 3.6, width: 400, dpr: 3.6);
    final scene = auditScene(t, dpr: 3.6);
    expect(scene['shadowPasses'], (scene['cards'] as int) * 2);
    expect(scene['insideCards'], lessThanOrEqualTo(3));
    expect(scene['layers'], lessThan(60));
    expect(scene['noCachePictures'], greaterThan(1));
    expect(SbrCardTokens.shadows.last.blurRadius, lessThan(26));
    await h.finish(t);
  });

  testWidgets(
    'QHD page admission budget survives scroll, and old layers are disposed',
    (t) async {
      final h = RuntimeFixture()..theme['glass'] = 'off';
      await h.mount(t, width: 400, height: 3120 / 3.6, dpr: 3.6);
      await t.pumpAndSettle();
      final n = prism.LiquidGlassHost.debugCaptures;
      SbrRasterBudgetLayer checkPage({bool hidden = false}) {
        final root = t.binding.renderViews.single.debugLayer!;
        final budget = root
            .depthFirstIterateChildren()
            .whereType<SbrRasterBudgetLayer>()
            .single;
        final pictures = budget
            .depthFirstIterateChildren()
            .whereType<PictureLayer>();
        expect(pictures, isNotEmpty);
        final eligible = pictures
            .where((p) => !p.willChangeHint)
            .fold<int>(0, (b, p) => b + rgba(p.canvasBounds.size, 3.6));
        expect(eligible, hidden ? equals(0) : inInclusiveRange(1, 8 << 20));
        debugPrint(
          'SBR_BUDGET hidden=$hidden pictures=${pictures.length} eligible=$eligible',
        );
        expect(pictures.any((p) => p.willChangeHint), isTrue);
        expect(prism.LiquidGlassHost.debugCaptures, n);
        return budget;
      }

      final home = checkPage();
      t.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      t.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
      checkPage(hidden: true);
      t.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
      t.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
      t.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      t.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await t.pumpAndSettle();
      checkPage();
      await t.scrollUntilVisible(
        find.text('内存信息'),
        180,
        scrollable: find.byType(Scrollable).first,
      );
      await t.pumpAndSettle();
      checkPage();
      await h.open(t, '内存信息');
      await t.pumpAndSettle();
      expect(home.debugDisposed, isTrue);
      final memory = checkPage();
      h.memory['pss'] = 96 << 20;
      await t.pump(const Duration(seconds: 2));
      await t.pump();
      checkPage();
      await h.back(t);
      await t.pumpAndSettle();
      expect(memory.debugDisposed, isTrue);
      checkPage();
      await h.finish(t);
    },
  );

  testWidgets('admission follows the viewport, not tree order', (t) async {
    // Each tile is 400x200 at DPR 3.6 (~4.1 MB RGBA): exactly two fit
    // the 8 MiB budget. Tree-order admission kept the first two cached
    // forever and replayed every lower card on each scroll frame.
    // Viewport height 590 (not a tile multiple) so cache-area tiles
    // have a nonzero distance and cannot tie with visible ones.
    // Only viewport + paint-cache tiles are painted, so assert which
    // painted pictures are admitted, not a fixed picture count.
    t.view.physicalSize = const Size(400, 590) * 3.6;
    t.view.devicePixelRatio = 3.6;
    addTearDown(t.view.reset);
    final controller = ScrollController();
    addTearDown(controller.dispose);
    await t.pumpWidget(
      MediaQuery(
        data: const MediaQueryData(
          size: Size(400, 590),
          devicePixelRatio: 3.6,
        ),
        child: Directionality(
          textDirection: TextDirection.ltr,
          child: SbrRasterBudget(
            child: ListView(
              controller: controller,
              scrollCacheExtent: const ScrollCacheExtent.pixels(10000),
              children: [
                for (var i = 0; i < 10; i++)
                  RepaintBoundary(
                    child: SizedBox(
                      height: 200,
                      child: ColoredBox(color: Color(0xff000000 + i)),
                    ),
                  ),
              ],
            ),
          ),
        ),
      ),
    );
    await t.pump();
    List<bool> admitted() {
      final root = t.binding.renderViews.single.debugLayer!;
      final budget = root
          .depthFirstIterateChildren()
          .whereType<SbrRasterBudgetLayer>()
          .single;
      return budget
          .depthFirstIterateChildren()
          .whereType<PictureLayer>()
          .map((p) => !p.willChangeHint)
          .toList();
    }

    List<int> admittedAt() => [
      for (var i = 0; i < admitted().length; i++)
        if (admitted()[i]) i,
    ];

    // Top: two admitted, both among the three visible tiles (0-2);
    // painted cache tiles below the fold get nothing.
    var at = admittedAt();
    expect(at, hasLength(2));
    expect(at.every((i) => i < 3), isTrue, reason: 'admitted $at at top');
    controller.jumpTo(controller.position.maxScrollExtent);
    await t.pump();
    // Bottom: admission moved with the viewport — two admitted among
    // the three visible bottom tiles (the last three painted), and
    // the cache tiles above them get nothing. Tree order would have
    // admitted the first painted pictures instead.
    final painted = admitted().length;
    at = admittedAt();
    expect(at, hasLength(2));
    expect(
      at.every((i) => i >= painted - 3),
      isTrue,
      reason: 'admitted $at of $painted painted at bottom',
    );
  });
}
