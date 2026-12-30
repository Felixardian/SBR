import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';
import 'dart:ui' as ui;
import 'package:flutter_test/flutter_test.dart';

// Compare output of theme_capture.dart on the same tester, at the same DPR
// and with the same font. The split reference includes the new PSS label.
const root = String.fromEnvironment('SBR_PIXEL_ROOT');

Future<Uint8List> _load(String stage, String id) async {
  final bytes = await File('$root/$stage/$id.png').readAsBytes();
  final codec = await ui.instantiateImageCodec(bytes);
  try {
    final image = (await codec.getNextFrame()).image;
    try {
      expect([image.width, image.height], [780, 2420]);
      final data = (await image.toByteData())!;
      return data.buffer.asUint8List(data.offsetInBytes, data.lengthInBytes);
    } finally {
      image.dispose();
    }
  } finally {
    codec.dispose();
  }
}

Map<String, num> compare(Uint8List a, Uint8List b) {
  final pixels = a.length ~/ 4;
  var changed = 0, sum = 0, peak = 0, over8 = 0, header = 0, dock = 0;
  for (var i = 0; i < a.length; i += 4) {
    var error = 0;
    for (var c = 0; c < 3; c++) {
      final delta = (a[i + c] - b[i + c]).abs();
      sum += delta;
      if (delta > error) error = delta;
    }
    if (error > peak) peak = error;
    if (error > 8) over8++;
    if (error > 0) {
      changed++;
      final y = i ~/ (780 * 4);
      if (y < 120) header++;
      if (y >= 2250) dock++;
    }
  }
  return {
    'pixels': pixels,
    'changed': changed,
    'mae': sum / (3 * pixels),
    'max': peak,
    'over8': over8,
    'header': header,
    'dock': dock,
  };
}

void main() {
  for (final mode in ['light', 'dark']) {
    for (final glass in ['off', 'standard', 'ultra']) {
      final id = 'home-$mode-$glass';
      testWidgets('visual regression $id', (t) async {
        await t.runAsync(() async {
          final result = await _load('final', id);
          for (final ref in ['base', 'split']) {
            final stats = compare(await _load(ref, id), result);
            print(
              'SBR_PIXELS ${jsonEncode({'reference': ref, 'id': id, ...stats})}',
            );
            expect(stats['header'], 0);
            expect(stats['dock'], 0);
            if (ref == 'split') {
              expect(stats['mae'], lessThan(0.20));
              expect(stats['max'], lessThanOrEqualTo(24));
              expect(stats['over8']! / stats['pixels']!, lessThan(0.01));
            }
          }
        });
      }, skip: root.isEmpty);
    }
  }
}
