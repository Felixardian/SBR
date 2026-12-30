import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/main.dart';
import 'runtime_fixture.dart';

// Opt in with --dart-define=SBR_CAPTURE_DIR=... and SBR_CAPTURE_FONT.
void main() {
  const output = String.fromEnvironment('SBR_CAPTURE_DIR');
  const font = String.fromEnvironment('SBR_CAPTURE_FONT');
  testWidgets('render fixed synthetic home using the real SBR widget tree', (
    tester,
  ) async {
    await tester.runAsync(() async {
      final bytes = ByteData.sublistView(await File(font).readAsBytes());
      for (final family in [
        'Ahem',
        'Roboto',
        '.SF Pro Text',
        'PingFang SC',
        'SBRFixture',
      ]) {
        final loader = FontLoader(family)..addFont(Future.value(bytes));
        await loader.load();
      }
      final icons = FontLoader('MaterialIcons')
        ..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'));
      await icons.load();
    });
    final host = RuntimeFixture();
    final key = GlobalKey();
    await host.mount(
      tester,
      height: 1210,
      child: RepaintBoundary(key: key, child: const SbrApp()),
    );
    await tester.pump(const Duration(seconds: 1));
    expect(find.text('内存信息'), findsOneWidget);
    expect(tester.takeException(), isNull);
    final boundary = tester.renderObject<RenderRepaintBoundary>(
      find.byKey(key),
    );
    await tester.runAsync(() async {
      final image = await boundary.toImage(pixelRatio: 2);
      final data = await image.toByteData(format: ui.ImageByteFormat.png);
      await File('$output/home.png').writeAsBytes(data!.buffer.asUint8List());
      image.dispose();
    });
    await host.finish(tester);
  }, skip: output.isEmpty || font.isEmpty);
}
