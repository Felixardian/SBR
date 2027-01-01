import 'dart:ui' as ui;

import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/earth.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  EarthPainter painter(
    EarthAtlas atlas, {
    double? lat = 22.15,
    double? lon = 113.51,
    Color land = const Color(0xffa7e1cf),
    Color marker = const Color(0xff2f7df6),
  }) => EarthPainter(
    atlas: atlas,
    latitude: lat,
    longitude: lon,
    sea: const Color(0xff81bffc),
    land: land,
    urban: const Color(0xff5bb6a3),
    marker: marker,
  );

  void paintOnce(EarthPainter p, Size size) {
    final recorder = ui.PictureRecorder();
    p.paint(Canvas(recorder), size);
    recorder.endRecording().dispose();
  }

  test('map picture cache hits, invalidates and stays bounded', () async {
    final atlas = await EarthAtlas.load();
    EarthPainter.debugClearPictures();
    addTearDown(EarthPainter.debugClearPictures);
    const size = Size(360, 166);

    paintOnce(painter(atlas), size);
    expect(EarthPainter.debugPictureRecords, 1);
    // Same atlas/position/size/palette: replay, no re-record.
    paintOnce(painter(atlas), size);
    expect(EarthPainter.debugPictureRecords, 1);
    // Marker colour is not part of the cached picture.
    paintOnce(painter(atlas, marker: const Color(0xffff0000)), size);
    expect(EarthPainter.debugPictureRecords, 1);
    expect(EarthPainter.debugPictureHits, 2);
    expect(EarthPainter.debugRasterRecords, 1);
    // Position, size and palette changes each re-record.
    paintOnce(painter(atlas, lat: 35.68, lon: 139.69), size);
    expect(EarthPainter.debugPictureRecords, 2);
    paintOnce(painter(atlas), const Size(320, 166));
    expect(EarthPainter.debugPictureRecords, 3);
    paintOnce(painter(atlas, land: const Color(0xff000000)), size);
    expect(EarthPainter.debugPictureRecords, 4);
    expect(EarthPainter.debugRasterRecords, 4);
    // Bounded: never more than two retained pictures.
    expect(EarthPainter.debugCachedPictures, lessThanOrEqualTo(2));
    // World view (no position) also caches.
    EarthPainter.debugClearPictures();
    paintOnce(painter(atlas, lat: null, lon: null), size);
    paintOnce(painter(atlas, lat: null, lon: null), size);
    expect(EarthPainter.debugPictureRecords, 1);
    expect(EarthPainter.debugPictureHits, 1);
    expect(EarthPainter.debugRasterRecords, 1);
    expect(atlas.cachedTiles, greaterThan(0));
    EarthAtlas.release();
    expect(atlas.cachedTiles, 0);
    expect(EarthPainter.debugCachedPictures, 0);
    paintOnce(painter(atlas, lat: null, lon: null), size);
    expect(EarthPainter.debugRasterRecords, 2);
  });
}
