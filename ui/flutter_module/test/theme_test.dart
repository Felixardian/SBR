import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:liquid_glass_widgets/liquid_glass_widgets.dart' as lgw;
import 'package:sbr_flutter_ui/main.dart';
import 'package:sbr_flutter_ui/theme_settings.dart';
import 'runtime_fixture.dart';

Finder target(String id) => find.byKey(ValueKey(id));

Future<void> hit(WidgetTester t, String id) async {
  final item = target(id);
  expect(item, findsOneWidget, reason: id);
  await t.ensureVisible(item);
  await t.pumpAndSettle();
  // The grouped card owns the hit target, not its inert text and padding.
  await t.tapAt(t.getCenter(item));
  await t.pumpAndSettle();
}

Future<RuntimeFixture> start(
  WidgetTester t, {
  RuntimeFixture? host,
  double width = 390,
  double height = 930,
}) async {
  final h = host ?? RuntimeFixture();
  await h.mount(t, width: width, height: height);
  await h.open(t, '工具');
  await h.open(t, '主题');
  await t.pumpAndSettle();
  return h;
}

prism.ColorScheme palette(WidgetTester t) =>
    prism.Theme.of(t.element(find.byType(SbrHomePage))).colorScheme;

void main() {
  testWidgets('01 live summary on full page restores the host palette', (
    t,
  ) async {
    final h = RuntimeFixture();
    h.theme.addAll({'colorStyle': 'tinted', 'accentIndex': 3});
    await start(t, host: h);
    expect(target('theme-phone'), findsOneWidget);
    expect(find.byType(prism.NavigationDock), findsNothing);
    expect(find.text('系统默认'), findsWidgets);
    for (final label in ['染色', '悬浮', '跟随系统']) {
      expect(
        find.descendant(
          of: target('theme-summary'),
          matching: find.text(label),
        ),
        findsOneWidget,
      );
    }
    expect(
      palette(t).primary,
      prism
          .seededColorScheme(
            seedColor: const Color(0xff1e7a34),
            brightness: Brightness.light,
            style: prism.ColorStyle.tinted,
          )
          .primary,
    );
    await h.back(t);
    expect(find.text('主题'), findsOneWidget);
    await h.finish(t);
  });

  testWidgets(
    '02 system brightness follows platform and overrides survive restart',
    (t) async {
      final h = await start(t);
      expect(target('mode-system'), findsOneWidget);
      t.platformDispatcher.platformBrightnessTestValue = Brightness.dark;
      addTearDown(t.platformDispatcher.clearPlatformBrightnessTestValue);
      await t.pumpAndSettle();
      expect(palette(t).brightness, Brightness.dark);
      await hit(t, 'mode-light');
      expect(palette(t).brightness, Brightness.light);
      await hit(t, 'mode-dark');
      expect(h.theme['themeMode'], 'dark');
      expect(palette(t).brightness, Brightness.dark);
      await h.finish(t);
      t.platformDispatcher.platformBrightnessTestValue = Brightness.light;
      await start(t, host: h);
      expect(palette(t).brightness, Brightness.dark);
      await hit(t, 'mode-system');
      expect(palette(t).brightness, Brightness.light);
      await h.finish(t);
    },
  );

  testWidgets('03 black applies only in dark and survives reload', (t) async {
    final h = await start(t);
    final light = palette(t).surface;
    await hit(t, 'black-on');
    expect(h.theme['pureBlack'], isTrue);
    expect(palette(t).surface, light);
    await hit(t, 'mode-dark');
    expect(palette(t).surface, const Color(0xff000000));
    await h.finish(t);
    await start(t, host: h);
    expect(palette(t).surface, const Color(0xff000000));
    await hit(t, 'black-off');
    expect(palette(t).surface, isNot(const Color(0xff000000)));
    await h.finish(t);
  });

  testWidgets('04 swatches, custom RGB, cancellation and write rollback', (
    t,
  ) async {
    final h = await start(t);
    final before = palette(t);
    await hit(t, 'seed-4');
    final picked = palette(t);
    expect(picked.primary, isNot(before.primary));
    expect(picked.surfaceBright, isNot(before.surfaceBright));
    expect(h.theme['accentIndex'], 4);
    await hit(t, 'custom-color');
    expect(find.text('自定义颜色'), findsOneWidget);
    await h.back(t);
    expect(h.theme['accentIndex'], 4);
    await hit(t, 'custom-color');
    await t.enterText(target('rgb'), 'AC117F');
    await t.pumpAndSettle();
    await hit(t, 'use-color');
    expect(h.theme['customColor'], 0xac117f);
    expect(h.theme['accentIndex'], 7);
    final custom = palette(t).primary;
    expect(custom, isNot(picked.primary));
    await h.finish(t);
    await start(t, host: h);
    expect(palette(t).primary, custom);
    h.failThemeWrite = true;
    await hit(t, 'seed-0');
    expect(palette(t).primary, custom);
    expect(find.textContaining('未能保存'), findsOneWidget);
    await h.finish(t);
  });

  testWidgets('05 style row aligns right and applies every ColorStyle', (
    t,
  ) async {
    final h = await start(t);
    for (final style in prism.ColorStyle.values) {
      await hit(t, 'row-colorStyle');
      expect(find.text('配色风格'), findsOneWidget);
      await hit(t, 'pick-colorStyle-${style.name}');
      expect(h.theme['colorStyle'], style.name);
      expect(t.getCenter(target('value-colorStyle')).dx, greaterThan(245));
      expect(
        palette(t).primary,
        prism
            .seededColorScheme(
              seedColor: const Color(0xff0066cc),
              brightness: Brightness.light,
              style: style,
            )
            .primary,
      );
    }
    await h.finish(t);
  });

  testWidgets('06 fixed bar spans viewport and keeps working after restart', (
    t,
  ) async {
    final h = await start(t);
    await hit(t, 'row-bottomBar');
    await hit(t, 'pick-bottomBar-fixed');
    expect(h.theme['bottomBar'], 'fixed');
    await h.back(t);
    expect(find.byType(prism.NavigationDock), findsNothing);
    expect(t.getSize(target('fixed-bar')).width, 390);
    await h.open(t, '首页');
    expect(find.text('尚未选择配置'), findsOneWidget);
    await h.finish(t);
    await start(t, host: h);
    await hit(t, 'row-bottomBar');
    await hit(t, 'pick-bottomBar-floating');
    await h.back(t);
    expect(find.byType(lgw.GlassTabBar), findsOneWidget);
    await h.finish(t);
  });

  testWidgets('07 dock honours fade and horizontal slide in settings', (
    t,
  ) async {
    final h = await start(t);
    for (final type in ['fade', 'slide']) {
      await hit(t, 'row-tabAnimation');
      await hit(t, 'pick-tabAnimation-$type');
      expect(h.theme['tabAnimation'], type);
      await h.back(t);
      await t.pumpAndSettle();
      await t.tap(find.text('首页'));
      await t.pump();
      await t.pump(const Duration(milliseconds: 60));
      final tab = target('0:null:null');
      final old = target('3:null:null');
      expect(tab, findsOneWidget);
      expect(old, findsOneWidget);
      if (type == 'fade') {
        final fade = find
            .ancestor(of: old, matching: find.byType(Opacity))
            .first;
        expect(t.widget<Opacity>(fade).opacity, inExclusiveRange(0, 1));
        expect(t.getTopLeft(tab).dx, 0);
      } else {
        expect(t.getTopLeft(tab).dx, lessThan(0));
        expect(t.getTopRight(tab).dx, closeTo(t.getTopLeft(old).dx, .01));
      }
      await t.pumpAndSettle();
      expect(old, findsNothing);
      expect(t.getTopLeft(tab).dx, 0);
      await h.open(t, '工具');
      await h.open(t, '主题');
    }
    await h.finish(t);
  });

  testWidgets(
    '08 off releases all samples, standard is local, ultra enables full quality',
    (t) async {
      final h = await start(t);
      Iterable<prism.LiquidGlassHost> active() => t
          .widgetList<prism.LiquidGlassHost>(find.byType(prism.LiquidGlassHost))
          .where((v) => v.enabled);
      expect(active().length, 1);
      for (final level in ['off', 'ultra', 'standard']) {
        await hit(t, 'row-glass');
        await hit(t, 'pick-glass-$level');
        expect(h.theme['glass'], level);
        if (level == 'off') {
          expect(active(), isEmpty);
          final passes = prism.LiquidGlassHost.debugCaptures;
          await h.back(t);
          await h.open(t, '首页');
          await t.pumpAndSettle();
          expect(prism.LiquidGlassHost.debugCaptures, passes);
          expect(prism.LiquidGlassHost.debugHeldCaptures, 0);
          await h.open(t, '工具');
          await h.open(t, '主题');
        } else {
          expect(active().length, 1);
          final host = find.byWidget(active().single);
          expect(prism.LiquidGlassScope.qualityOf(t.element(host)).name, level);
          expect(prism.LiquidGlassScope.of(t.element(host)), isFalse);
          expect(
            prism.LiquidGlassScope.of(t.element(target('theme-phone'))),
            level == 'ultra',
          );
          // Trial: chrome/cards are liquid_glass_widgets, prism panes are gone.
          expect(prism.LiquidGlassHost.debugLastCapture!.panes, isEmpty);
        }
      }
      await h.finish(t);
    },
  );

  testWidgets(
    '09 prefix fill changes visible list glyphs after returning and restarting',
    (t) async {
      final h = await start(t);
      await hit(t, 'filled-icons');
      expect(h.theme['filledIcons'], isFalse);
      await h.back(t);
      expect(target('outline-主题'), findsOneWidget);
      expect(target('filled-主题'), findsNothing);
      await h.finish(t);
      await start(t, host: h);
      await hit(t, 'filled-icons');
      expect(h.theme['filledIcons'], isTrue);
      await h.back(t);
      expect(target('filled-主题'), findsOneWidget);
      await h.finish(t);
    },
  );

  testWidgets(
    '10 font and percentage really change app text and restore on a narrow display',
    (t) async {
      final h = await start(t, width: 320, height: 740);
      await hit(t, 'row-font');
      await hit(t, 'pick-font-mono');
      expect(h.theme['font'], 'mono');
      BuildContext home() => t.element(find.byType(SbrHomePage));
      expect(prism.Theme.of(home()).fontFamily, 'monospace');
      await hit(t, 'scale-custom');
      final slider = target('scale-slider');
      await t.ensureVisible(slider);
      await t.pumpAndSettle();
      await t.drag(slider, const Offset(300, 0));
      await t.pumpAndSettle();
      expect(h.theme['textPercent'], 130);
      expect(MediaQuery.textScalerOf(home()).scale(10), 13);
      await h.finish(t);
      await start(t, host: h, width: 320, height: 740);
      expect(MediaQuery.textScalerOf(home()).scale(10), 13);
      expect(prism.Theme.of(home()).fontFamily, 'monospace');
      t.platformDispatcher.textScaleFactorTestValue = 1.15;
      addTearDown(t.platformDispatcher.clearTextScaleFactorTestValue);
      await hit(t, 'scale-system');
      expect(MediaQuery.textScalerOf(home()).scale(10), 11.5);
      await h.finish(t);
    },
  );
  testWidgets(
    'compact layouts, large system text and long font labels remain usable',
    (t) async {
      final h = RuntimeFixture();
      h.theme.addAll({
        'themeMode': 'dark',
        'font': 'sans',
        'accentIndex': 7,
        'customColor': 0xffffff,
        'bottomBar': 'fixed',
      });
      t.platformDispatcher.textScaleFactorTestValue = 1.6;
      addTearDown(t.platformDispatcher.clearTextScaleFactorTestValue);
      await start(t, host: h, width: 320, height: 710);
      expect(
        MediaQuery.textScalerOf(t.element(target('theme-phone'))).scale(10),
        16,
      );
      expect(target('theme-phone'), findsOneWidget);
      await hit(t, 'custom-color');
      await t.enterText(target('rgb'), 'bad');
      await t.pumpAndSettle();
      expect(find.text('请输入六位十六进制数'), findsOneWidget);
      await h.back(t);
      await h.finish(t);
    },
  );

  testWidgets('recreate app from cold values, with all settings non-default', (
    t,
  ) async {
    final h = RuntimeFixture();
    h.theme.addAll({
      'themeMode': 'dark',
      'font': 'mono',
      'accentIndex': 7,
      'customColor': 0x293993,
      'colorStyle': 'tinted',
      'bottomBar': 'fixed',
      'glass': 'off',
      'tabAnimation': 'fade',
      'pureBlack': true,
      'filledIcons': false,
      'textPercent': 120,
      'followScale': false,
    });
    sbrTheme.restore({});
    await start(t, host: h);
    expect(palette(t).surface, const Color(0xff000000));
    expect(sbrTheme.fixedBar && sbrTheme.fade && sbrTheme.pureBlack, isTrue);
    expect(sbrTheme.glass, 'off');
    expect(sbrTheme.filledIcons, isFalse);
    expect(sbrTheme.customHex, '293993');
    expect(sbrTheme.scaleLabel, '120%');
    expect(sbrTheme.style, prism.ColorStyle.tinted);
    expect(sbrTheme.family, 'monospace');
    expect(t.takeException(), isNull);
    await h.finish(t);
  });
}
