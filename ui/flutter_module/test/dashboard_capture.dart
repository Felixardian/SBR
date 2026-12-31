import 'dart:io';
import 'dart:ui' as ui;
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/main.dart';
import 'package:sbr_flutter_ui/earth.dart';
import 'runtime_fixture.dart';

void main() {
  const output = String.fromEnvironment('SBR_CAPTURE_DIR');
  const font = String.fromEnvironment('SBR_CAPTURE_FONT');
  testWidgets(
    'Capture dashboard with documentation-only addresses and synthetic data',
    (t) async {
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
        await EarthAtlas.load();
      });
      final key = GlobalKey();
      const regions = [
        ('tokyo', 35.681, 139.768, '日本', 'Hinode Network'),
        ('london', 51.508, -.128, '英国', 'Thames Telecom'),
        ('bay', 37.79, -122.404, '美国', 'Pacific Fiber'),
      ];
      Future<void> capture(String id, {bool map = false}) async {
        final boundary = t.renderObject<RenderRepaintBoundary>(find.byKey(key));
        final crop = map
            ? t.getRect(find.byKey(const Key('proxy-card')))
            : null;
        await t.runAsync(() async {
          final image = await boundary.toImage(pixelRatio: 2);
          ui.Image result = image;
          if (crop != null) {
            final recorder = ui.PictureRecorder();
            final canvas = Canvas(recorder);
            canvas.drawImage(image, -crop.topLeft * 2, Paint());
            final picture = recorder.endRecording();
            result = await picture.toImage(
              (crop.width * 2).round(),
              (crop.height * 2).round(),
            );
            picture.dispose();
          }
          final data = await result.toByteData(format: ui.ImageByteFormat.png);
          final file = File('$output/$id.png');
          await file.parent.create(recursive: true);
          await file.writeAsBytes(data!.buffer.asUint8List());
          if (result != image) result.dispose();
          image.dispose();
        });
        expect(t.takeException(), isNull);
      }

      Future<RuntimeFixture> open(
        int index, {
        double height = 1210,
        bool dark = false,
      }) async {
        final region = regions[index < 0 ? 0 : index];
        final h = RuntimeFixture()
          ..useTestProfile = true
          ..name = '薄荷 · 日常'
          ..demo = true
          ..modes = ['Rule', 'Global', 'Direct']
          ..edition = '2026-12'
          ..rules = List.generate(
            236,
            (i) => 'domain_suffix=sample$i.example · outbound=Direct',
          )
          ..exit = {
            'ip': '203.0.113.42',
            'country': region.$4,
            'org': region.$5,
            'city': '',
            'flagEmoji': '',
            'typeLabel': '',
            'qualityLabel': '',
            'latitude': region.$2,
            'longitude': region.$3,
          };
        h.theme.addAll({
          'tabAnimation': 'slide',
          'themeMode': dark ? 'dark' : 'light',
          'glass': 'standard',
        });
        h.dns = List.generate(
          128,
          (i) => {
            'name': 'host$i.example',
            'type': 1,
            'ttl': 300,
            'transport': 'DNS',
            'rcode': 0,
            'answers': ['192.0.2.7'],
          },
        );
        await h.mount(
          t,
          running: index >= 0,
          height: height,
          dpr: 2,
          child: RepaintBoundary(key: key, child: const SbrApp()),
        );
        await t.pump(const Duration(milliseconds: 1100));
        await t.pump();
        if (index >= 0) expect(find.text(region.$4), findsOneWidget);
        if (height > 1000) expect(find.text('内存信息'), findsOneWidget);
        return h;
      }

      for (var i = -1; i < regions.length; i++) {
        final h = await open(i);
        if (i < 1) await capture(i < 0 ? 'home-off' : 'home-on');
        if (i >= 0) await capture('maps/${regions[i].$1}', map: true);
        if (i == 0) {
          await t.tap(find.byKey(const Key('edit-dashboard')));
          await t.pumpAndSettle();
          await capture('layout');
        }
        await h.finish(t);
      }
      final dark = await open(1, dark: true);
      await capture('home-dark');
      await dark.finish(t);
      final h = await open(-1, height: 844);
      final lines = [
        'direction,frame,time_ms,old_x,new_x,old_y,new_y,width,overlap_px,gap_px',
      ];
      for (final right in [true, false]) {
        final prefix = right ? 'right' : 'left';
        final old = find.byKey(ValueKey('${right ? 0 : 3}:null:null'));
        final next = find.byKey(ValueKey('${right ? 3 : 0}:null:null'));
        await t.tap(find.text(right ? '工具' : '首页').last);
        await t.pump();
        for (var i = 0; i <= 16; i++) {
          if (i > 0) await t.pump(const Duration(microseconds: 17500));
          final a = i == 16 ? null : t.getRect(old);
          final b = t.getRect(next);
          final diff = a == null
              ? 0.0
              : right
              ? a.right - b.left
              : b.right - a.left;
          if (a != null) {
            expect(diff.abs(), lessThan(.001));
            expect(a.top, b.top);
          }
          if (i == 8) expect(b.left, closeTo(right ? 195 : -195, 1));
          if (i == 16) {
            expect(b.left, 0);
            expect(old, findsNothing);
          }
          lines.add(
            [
              prefix,
              i,
              i * 17.5,
              a?.left ?? '',
              b.left,
              a?.top ?? '',
              b.top,
              b.width,
              diff > 0 ? diff : 0,
              diff < 0 ? -diff : 0,
            ].join(','),
          );
          await capture('frames/$prefix-${i.toString().padLeft(2, '0')}');
        }
        await t.pumpAndSettle();
      }
      await t.runAsync(() async {
        await File('$output/motion.csv').writeAsString(lines.join('\n') + '\n');
      });
      await h.finish(t);
    },
    skip: output.isEmpty || font.isEmpty,
    timeout: const Timeout(Duration(minutes: 5)),
  );
}
