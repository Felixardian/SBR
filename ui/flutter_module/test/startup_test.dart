import 'package:flutter/painting.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/main.dart';

void main() {
  // Regression (.51 would not open): main() touched
  // PaintingBinding.instance before the binding existed.
  // The bootstrap must initialize the binding itself and
  // apply the ImageCache caps.
  test('graphics cache bootstrap initializes binding and caps', () {
    configureGraphicsMemoryCache();
    final cache = PaintingBinding.instance.imageCache;
    expect(cache.maximumSize, 128);
    expect(cache.maximumSizeBytes, 16 << 20);
  });
}
