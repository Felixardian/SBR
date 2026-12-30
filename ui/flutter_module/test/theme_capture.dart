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
