import 'dart:collection';
import 'dart:io' show zlib;
import 'dart:math' as math;
import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:flutter/services.dart' show rootBundle;
import 'package:flutter/widgets.dart';

/// Natural Earth 1:10m. The index and compressed tiles are shared between
/// frames. Only intersecting tiles are inflated, never the whole planet.
class EarthAtlas {
  EarthAtlas(this.data) {
    if (data.lengthInBytes < 4 + 2594 * 4 ||
        data.getUint32(0) != 0x53425231 ||
        _offset(2593) != data.lengthInBytes) {
      throw const FormatException('Invalid SBR1 atlas');
    }
  }

  final ByteData data;
  static Future<EarthAtlas>? _pending;
  static Future<EarthAtlas> load() =>
      _pending ??= rootBundle.load('assets/earth.sbr').then(EarthAtlas.new);

  // A regional viewport intersects at most 2x2 five-degree tiles plus the
  // world tile; six entries cover pan/zoom churn without retaining paths.
  // Keep this cache separate from the atlas object so release() can drop
  // decompressed paths while a FutureBuilder still holds an old snapshot.
  static final _tiles = LruCache<(ByteData, int), List<Path>>(6);
  int get cachedTiles => _tiles.length;
  static void release() {
    _pending = null;
    _tiles.clear();
    EarthPainter._clearCache();
  }

  int _offset(int index) => data.getUint32(4 + index * 4, Endian.little);

  List<Path> tile(int id) => _tiles.get((data, id), () {
    final start = _offset(id);
    final end = _offset(id + 1);
    if (start == end) return const [];
    final compressed = Uint8List.sublistView(data, start, end);
    final raw = ByteData.sublistView(
      Uint8List.fromList(zlib.decode(compressed)),
    );
    var pos = 0;
    int short() {
      pos += 2;
      return raw.getUint16(pos - 2, Endian.little);
    }

    final layers = <Path>[];
    for (var layer = 0; layer < 3; layer++) {
      final path = Path()..fillType = PathFillType.evenOdd;
      final count = raw.getUint32(pos, Endian.little);
      pos += 4;
      for (var p = 0; p < count; p++) {
        final rings = short();
        for (var r = 0; r < rings; r++) {
          final n = short();
          path.moveTo(short().toDouble(), short().toDouble());
          for (var i = 1; i < n; i++) {
            path.lineTo(short().toDouble(), short().toDouble());
          }
          path.close();
        }
      }
      layers.add(path);
    }
    if (pos != raw.lengthInBytes)
      throw const FormatException('Bad tile length');
    return layers;
  });
}

/// Paths are independent of the app palette, pixel ratio and card size.
class LruCache<K, V extends Object> {
  LruCache(this.capacity) : assert(capacity > 0);
  final int capacity;
  final _items = LinkedHashMap<K, V>();
  int get length => _items.length;
  void clear() => _items.clear();
  V get(K key, V Function() create) {
    final value = _items.remove(key) ?? create();
    _items[key] = value;
    if (_items.length > capacity) _items.remove(_items.keys.first);
    return value;
  }
}

class ExitMap extends StatelessWidget {
  const ExitMap({
    super.key,
    this.latitude,
    this.longitude,
    required this.sea,
    required this.land,
    required this.urban,
    required this.marker,
  });
  final double? latitude, longitude;
  final Color sea, land, urban, marker;

  @override
  Widget build(BuildContext context) => RepaintBoundary(
    child: FutureBuilder<EarthAtlas>(
      future: EarthAtlas.load(),
      builder: (context, snapshot) => CustomPaint(
        // The coastline is already rasterized. Avoid a second DPR-sized
        // raster cache entry for this layer.
        willChange: true,
        painter: EarthPainter(
          pixelRatio: MediaQuery.devicePixelRatioOf(context),
          atlas: snapshot.data,
          latitude: latitude,
          longitude: longitude,
          sea: sea,
          land: land,
          urban: urban,
          marker: marker,
        ),
        size: Size.infinite,
      ),
    ),
  );
}

class EarthPainter extends CustomPainter {
  const EarthPainter({
    required this.atlas,
    this.pixelRatio = 1,
    required this.latitude,
    required this.longitude,
    required this.sea,
    required this.land,
    required this.urban,
    required this.marker,
  });
  final EarthAtlas? atlas;
  final double pixelRatio;
  final double? latitude, longitude;
  final Color sea, land, urban, marker;
  bool get regional =>
      latitude != null &&
      longitude != null &&
      latitude!.abs() <= 90 &&
      longitude!.abs() <= 180;

  // Local equirectangular projection, with east-west scale corrected at
  // the exit latitude. Longitudes are continuous across the date line.
  double get _lat => regional ? latitude! : 12;
  double get _lon => regional ? longitude! : 10;
  double _scale(Size s) => regional ? s.height / 1.55 : s.width / 365;
  double _xScale(Size s) =>
      _scale(s) *
      (regional ? math.max(.32, math.cos(_lat * math.pi / 180)) : 1);

  Offset project(Size size, double lat, double lon) => Offset(
    size.width / 2 + (lon - _lon) * _xScale(size),
    size.height / 2 - (lat - _lat) * _scale(size),
  );

  // Picture reuse avoids path recording. It still replays vector paths;
  // keep just one bounded raster for the coastline currently on screen.
  // Keyed by everything the picture depends on; the marker is drawn
  // separately and never enters the cache. Bounded to two entries
  // (current card plus one theme/size variant), evicted ones disposed.
  static final _pictures =
      LinkedHashMap<
        (EarthAtlas, double?, double?, Size, Color, Color, Color),
        ui.Picture
      >();
  static ui.Image? _raster;
  static ui.Picture? _source;
  static int debugRasterRecords = 0;
  static int debugPictureHits = 0;
  static int debugPictureRecords = 0;
  static int get debugCachedPictures => _pictures.length;
  static void debugClearPictures() {
    _clearCache();
    debugPictureRecords = debugPictureHits = debugRasterRecords = 0;
  }

  static void _clearCache() {
    _raster?.dispose();
    _raster = null;
    _source = null;
    for (final picture in _pictures.values) {
      picture.dispose();
    }
    _pictures.clear();
  }

  ui.Picture _picture(Size size) {
    final key = (atlas!, latitude, longitude, size, sea, land, urban);
    final hit = _pictures.remove(key);
    if (hit != null) {
      debugPictureHits++;
      _pictures[key] = hit;
      return hit;
    }
    debugPictureRecords++;
    final rect = Offset.zero & size;
    final recorder = ui.PictureRecorder();
    final canvas = Canvas(recorder, rect);
    final paint = Paint();
    final sx = _xScale(size), sy = _scale(size);
    final dx = size.width / (2 * sx), dy = size.height / (2 * sy);
    canvas.clipRect(rect);
    final palette = [land, sea, urban];
    void draw(int id, double left, double bottom, double span) {
      final layers = atlas!.tile(id);
      if (layers.isEmpty) return;
      final origin = project(size, bottom, left);
      canvas.save();
      canvas.translate(origin.dx, origin.dy);
      canvas.scale(sx * span / 65535, -sy * span / 65535);
      for (var i = 0; i < layers.length; i++) {
        canvas.drawPath(layers[i], paint..color = palette[i]);
      }
      canvas.restore();
    }

    if (regional) {
      for (
        int y = ((_lat - dy + 90) / 5).floor().clamp(0, 35);
        y <= ((_lat + dy + 90) / 5).floor().clamp(0, 35);
        y++
      ) {
        for (
          int x = ((_lon - dx + 180) / 5).floor();
          x <= ((_lon + dx + 180) / 5).floor();
          x++
        ) {
          draw(1 + y * 72 + x % 72, x * 5.0 - 180, y * 5.0 - 90, 5);
        }
      }
    } else {
      draw(0, -180, -90, 360);
      draw(0, 180, -90, 360);
    }
    final picture = recorder.endRecording();
    _pictures[key] = picture;
    while (_pictures.length > 2) {
      _pictures.remove(_pictures.keys.first)?.dispose();
    }
    return picture;
  }

  @override
  void paint(Canvas canvas, Size size) {
    final rect = Offset.zero & size;
    final paint = Paint()..color = sea;
    if (atlas == null ||
        size.isEmpty ||
        !size.width.isFinite ||
        !size.height.isFinite) {
      canvas.drawRect(rect, paint);
      return;
    }
    final picture = _picture(size);
    // At most 1024 x 512 RGBA (~2 MiB), even on high-density tablets.
    // The marker and labels stay at the native device resolution.
    final scale = math.min(
      math.min(pixelRatio, 2.0),
      math.min(1024 / size.width, 512 / size.height),
    );
    final w = (size.width * scale).ceil().clamp(1, 1024);
    final h = (size.height * scale).ceil().clamp(1, 512);
    if (_source != picture || _raster?.width != w || _raster?.height != h) {
      final recorder = ui.PictureRecorder();
      Canvas(recorder)
        ..scale(w / size.width, h / size.height)
        ..drawRect(rect, paint)
        ..drawPicture(picture);
      final scaled = recorder.endRecording();
      try {
        final next = scaled.toImageSync(w, h);
        _raster?.dispose();
        _raster = next;
        _source = picture;
        debugRasterRecords++;
      } finally {
        scaled.dispose();
      }
    }
    canvas.drawImageRect(
      _raster!,
      Rect.fromLTWH(0, 0, w.toDouble(), h.toDouble()),
      rect,
      Paint()..filterQuality = FilterQuality.none,
    );
    if (regional) {
      final point = project(size, _lat, _lon);
      canvas.drawCircle(
        point,
        18,
        paint..color = marker.withValues(alpha: .18),
      );
      canvas.drawCircle(point, 9, paint..color = const Color(0xffffffff));
      canvas.drawCircle(point, 6, paint..color = marker);
    }
  }

  @override
  bool shouldRepaint(EarthPainter old) =>
      old.pixelRatio != pixelRatio ||
      old.atlas != atlas ||
      old.latitude != latitude ||
      old.longitude != longitude ||
      old.sea != sea ||
      old.land != land ||
      old.urban != urban ||
      old.marker != marker;
}
