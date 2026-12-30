import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/main.dart';
import 'package:sbr_flutter_ui/theme_settings.dart';
import 'runtime_fixture.dart';

// Opt-in. Runs entirely on flutter_tester, with no Android device or accounts.
void main() {
  const out = String.fromEnvironment('SBR_CAPTURE_DIR');
  const font = String.fromEnvironment('SBR_CAPTURE_FONT');
  testWidgets('render synthetic SBR navigation and theme matrix', (t) async {
    await t.runAsync(() async {
      final bytes = ByteData.sublistView(await File(font).readAsBytes());
      for (final family in [
        'Ahem',
        'Roboto',
        '.SF Pro Text',
        'PingFang SC',
        'SBRFixture',
      ]) {
        await (FontLoader(family)..addFont(Future.value(bytes))).load();
      }
      await (FontLoader(
        'MaterialIcons',
      )..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'))).load();
    });
    final h = RuntimeFixture();
    final key = GlobalKey();
    prism.LiquidGlassHost.allowSkiaPaintShader = true;
    addTearDown(() => prism.LiquidGlassHost.allowSkiaPaintShader = false);
    await h.mount(
      t,
      height: 1210,
      child: RepaintBoundary(key: key, child: const SbrApp()),
    );
    await t.runAsync(() async {
      await ui.FragmentProgram.fromAsset(
        'packages/prism_ui/shaders/liquid_glass.frag',
      );
    });

    Future<void> draw(String id, Map<String, Object?> prefs) async {
      sbrTheme.restore(prefs);
      await t.pumpAndSettle();
      await t.pump(const Duration(milliseconds: 800));
      expect(t.takeException(), isNull, reason: id);
      final boundary = t.renderObject<RenderRepaintBoundary>(find.byKey(key));
      final off = prefs['glass'] == 'off';
      final held = prism.LiquidGlassHost.debugHeldCaptures;
      final panes = off
          ? 0
          : prism.LiquidGlassHost.debugLastCapture!.panes.length;
      if (off) expect(held, 0);
      if (!off) expect(panes, greaterThan(0));
      debugPrint('raster $id panes=$panes held=$held');
      await t.runAsync(() async {
        final image = await boundary.toImage(pixelRatio: 2);
        try {
          final bytes = await image.toByteData(format: ui.ImageByteFormat.png);
          await File('$out/$id.png').writeAsBytes(
            bytes!.buffer.asUint8List(bytes.offsetInBytes, bytes.lengthInBytes),
          );
        } finally {
          image.dispose();
        }
      });
    }

    for (final mode in ['light', 'dark']) {
      for (final glass in ['off', 'standard', 'ultra']) {
        await draw('home-$mode-$glass', {'themeMode': mode, 'glass': glass});
      }
      await draw('home-$mode-violet', {
        'themeMode': mode,
        'customColor': 0x9933cc,
        'accentIndex': 7,
      });
    }
    await draw('home-black', {'themeMode': 'dark', 'pureBlack': true});
    await draw('home-fixed', {'bottomBar': 'fixed'});
    await draw('home-repeat', {'themeMode': 'light', 'glass': 'standard'});
    // The detail shots deliberately use a synthetic breakdown and a moving
    // adjusted curve. Do not infer device counters from these fixtures.
    sbrTheme.restore({'themeMode': 'light', 'glass': 'off'});
    await t.pumpAndSettle();
    h.memory.addAll({
      'rss': 245 << 20,
      'pss': 350 << 20,
      'graphics': 200 << 20,
      'pssNative': 40 << 20,
      'pssDalvik': 10 << 20,
      'pssOther': 300 << 20,
      'rssAnon': 140 << 20,
      'rssFile': 101 << 20,
      'rssShmem': 4 << 20,
      'swap': 8 << 20,
      'nativeHeap': 32 << 20,
      'cpuMs': 740,
      'core_rss': 90 << 20,
      'core_pss': 58 << 20,
      'core_cpuMs': 280,
    });
    await h.open(t, '内存信息');
    await t.pumpAndSettle();
    for (final value in [340, 359, 342, 353, 350]) {
      h.memory['pss'] = value << 20;
      h.memory['pssOther'] = (value - 50) << 20;
      await t.pump(const Duration(seconds: 2));
      await t.pump();
    }
    t.view.physicalSize = const Size(390, 1900);
    for (final mode in ['light', 'dark']) {
      await draw('detail-$mode-off', {'themeMode': mode, 'glass': 'off'});
      expect(find.text('150.0 MB', findRichText: true), findsNWidgets(2));
    }
    await h.back(t);
    t.view.physicalSize = const Size(390, 1210);
    await t.pumpAndSettle();
    await h.open(t, '工具');
    await h.open(t, '主题');
    t.view.physicalSize = const Size(390, 1550);
    await draw('theme-light', {'themeMode': 'light'});
    await draw('theme-dark', {
      'themeMode': 'dark',
      'accentIndex': 7,
      'customColor': 0x43DB9D,
      'colorStyle': 'tinted',
      'bottomBar': 'fixed',
      'glass': 'ultra',
      'tabAnimation': 'fade',
      'filledIcons': false,
      'textPercent': 110,
      'followScale': false,
    });
    await t.ensureVisible(find.byKey(const ValueKey('custom-color')));
    await t.tap(find.byKey(const ValueKey('custom-color')));
    await t.pumpAndSettle();
    t.view.physicalSize = const Size(390, 844);
    await draw('custom-color', {
      'themeMode': 'dark',
      'accentIndex': 7,
      'customColor': 0x43DB9D,
    });
    await h.finish(t);
  }, skip: out.isEmpty || font.isEmpty);
}
