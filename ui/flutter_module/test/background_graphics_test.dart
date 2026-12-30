// ignore: deprecated_member_use
import 'package:flutter/material.dart' show Icons;
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'runtime_fixture.dart';

void main() {
  for (final state in [AppLifecycleState.hidden, AppLifecycleState.paused]) {
    testWidgets('no delayed cleanup sample after $state, one timer on resume', (
      tester,
    ) async {
      final host = RuntimeFixture();
      await host.mount(tester);
      await host.open(tester, '内存信息');
      await tester.tap(find.byIcon(Icons.cleaning_services_rounded));
      await tester.pump();
      expect(host.count('app.memoryClear'), 1);
      final cache = PaintingBinding.instance.imageCache;
      final image = await tester.runAsync(
        () => createTestImage(width: 24, height: 24, cache: false),
      );
      final entry = cache.putIfAbsent(
        Object(),
        () => OneFrameImageStreamCompleter(
          Future.value(ImageInfo(image: image!)),
        ),
      )!;
      final listener = ImageStreamListener((info, _) => info.dispose());
      entry.addListener(listener);
      await tester.pump();
      expect(cache.currentSizeBytes, greaterThan(0));
      expect(cache.liveImageCount, greaterThan(0));
      final samples = host.count('app.memory');
      await host.lifecycle(tester, state);
      await tester.pump(const Duration(seconds: 10));
      await tester.pump();
      expect(host.count('app.memory'), samples);
      expect(cache.currentSizeBytes, 0);
      expect(cache.liveImageCount, 0);
      entry.removeListener(listener);
      await host.lifecycle(tester, AppLifecycleState.resumed);
      await tester.pump(const Duration(seconds: 2));
      expect(host.count('app.memory'), samples + 1);
      await tester.tap(find.byIcon(Icons.cleaning_services_rounded));
      await tester.pump();
      expect(host.count('app.memoryClear'), 2);
      await host.back(tester);
      await tester.pump(const Duration(seconds: 1));
      expect(host.count('app.memory'), samples + 1);
      await host.finish(tester);
    });
  }
}
