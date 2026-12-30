import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'bridge/sbr_bridge.dart';

final sbrTheme = ThemeSettings();

const sbrColorStyles = [
  (prism.ColorStyle.vivid, '鲜明'),
  (prism.ColorStyle.tinted, '染色'),
  (prism.ColorStyle.soft, '柔和'),
  (prism.ColorStyle.monochrome, '单色'),
];

/// The host owns durable settings. Keep pending edits visible immediately,
/// but never let a late snapshot or rejected write overwrite a newer edit.
class ThemeSettings extends ChangeNotifier {
  WireMap _saved = {};
  final _pending = <WireMap>[];
  int _generation = 0;
  Future<void> _tail = Future.value();
  Object? _read(String key) {
    for (final patch in _pending.reversed) {
      if (patch.containsKey(key)) return patch[key];
    }
    return _saved[key];
  }

  int get accent => switch (_read('accentIndex')) {
    int n when n >= 0 && n <= 6 => n,
    _ => 0,
  };
  prism.ColorStyle get style =>
      prism.ColorStyle.values
          .where((e) => e.name == _read('colorStyle'))
          .firstOrNull ??
      prism.ColorStyle.vivid;
  String get styleLabel => sbrColorStyles.firstWhere((e) => e.$1 == style).$2;
  String get barLabel => '悬浮';
  String get fontLabel => '系统默认';
  String get scaleLabel => '跟随系统';

  void restore(WireMap snapshot) {
    _generation++;
    _saved = Map.of(snapshot);
    notifyListeners();
  }

  Future<void> load(SbrBridgeClient bridge) async {
    final ticket = ++_generation;
    try {
      final snapshot = await bridge.getThemeSettings();
      if (ticket == _generation) restore(snapshot);
    } catch (_) {
      // A preview host without the theme channel retains the defaults.
    }
  }

  Future<bool> save(SbrBridgeClient bridge, WireMap patch) {
    _pending.add(patch);
    notifyListeners();
    final result = _tail.then((_) async {
      try {
        await bridge.updateThemeSettings(patch);
        _generation++;
        _saved.addAll(patch);
        return true;
      } catch (_) {
        return false;
      } finally {
        _pending.remove(patch);
        notifyListeners();
      }
    });
    _tail = result.then((_) {});
    return result;
  }
}
