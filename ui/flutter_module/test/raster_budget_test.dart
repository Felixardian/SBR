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
    expect(scene['insideCards'], lessThanOrEqualTo(2));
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
}
