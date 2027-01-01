import 'dart:ui' as ui;
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/earth.dart';
import 'package:sbr_flutter_ui/sbr_card.dart';
import 'package:sbr_flutter_ui/theme_settings.dart';
import 'runtime_fixture.dart';

// Opt-in relative replay benchmark on flutter_tester. Includes the image
// output allocation. Do not compare these times to a device frame budget.
void main() {
  testWidgets('software replay cost of dashboard layers', (t) async {
    final h = RuntimeFixture()..theme['glass'] = 'off';
    sbrTheme.restore(h.theme);
    await t.runAsync(EarthAtlas.load);
    await h.mount(t, width: 400, height: 850, running: true, dpr: 3.6);
    for (var j = 0; j < 62; j++) {
      await t.pump(const Duration(seconds: 1));
      await t.pump();
    }
    await t.pumpAndSettle();
    const size = Size(368, 166);
    final frame = t.widget<CustomPaint>(
      find
          .descendant(
            of: find.byType(SbrCardFrame).first,
            matching: find.byType(CustomPaint),
          )
          .first,
    );
    final wave = t
        .widget<CustomPaint>(find.byKey(const Key('connection-waveform')))
        .painter!;
    final earth = t
        .widgetList<CustomPaint>(find.byType(CustomPaint))
        .map((w) => w.painter)
        .whereType<EarthPainter>()
        .single;
    expect(earth.atlas, isNotNull);
    final pictures = <String, ui.Picture>{};
    void record(String name, void Function(Canvas c) fn) {
      final rec = ui.PictureRecorder();
      final c = Canvas(rec)
        ..scale(3.6)
        ..translate(16, 16);
      fn(c);
      pictures[name] = rec.endRecording();
    }

    record('frame', (c) {
      frame.painter?.paint(c, size);
      frame.foregroundPainter?.paint(c, size);
    });
    record('clipPath', (c) {
      c.clipPath(SbrCardTokens.shape.getOuterPath(Offset.zero & size));
      c.drawColor(const Color(0xff547ab1), BlendMode.srcOver);
    });
    record('clipRSuperellipse', (c) {
      c.clipRSuperellipse(
        RSuperellipse.fromRectAndRadius(
          Offset.zero & size,
          const Radius.circular(30),
        ),
      );
      c.drawColor(const Color(0xff547ab1), BlendMode.srcOver);
    });
    record('wave', (c) => wave.paint(c, const Size(324, 36)));
    record('map', (c) => earth.paint(c, size));
    record(
      'blank',
      (c) => c.drawRect(
        Offset.zero & size,
        Paint()..color = const Color(0xff547ab1),
      ),
    );
    await t.runAsync(() async {
      for (final e in pictures.entries) {
        final timings = <int>[];
        for (var i = 0; i < 27; i++) {
          final sw = Stopwatch()..start();
          final image = await e.value.toImage(1440, 714);
          image.dispose();
          if (i >= 6) timings.add(sw.elapsedMicroseconds);
        }
        timings.sort();
        debugPrint('PROBE ${e.key} medianUs=${timings[10]} p90=${timings[18]}');
        e.value.dispose();
      }
    });
    await h.finish(t);
  });
}
