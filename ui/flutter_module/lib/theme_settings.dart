import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'bridge/sbr_bridge.dart';

final sbrTheme = ThemeSettings();

const themeFonts = <String, String>{
  'system': '系统默认',
  'sans': '紧凑无衬线',
  'serif': '衬线体',
  'mono': '等宽体',
};

String? themeFamily(String id) => switch (id) {
  'sans' => 'sans-serif-condensed',
  'serif' => 'serif',
  'mono' => 'monospace',
  _ => null,
};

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
  Future<void>? _tail;
  Object? _read(String key) {
    for (final patch in _pending.reversed) {
      if (patch.containsKey(key)) return patch[key];
    }
    return _saved[key];
  }

  prism.ThemeMode get mode => switch (_read('themeMode')) {
    'dark' => prism.ThemeMode.dark,
    'light' => prism.ThemeMode.light,
    _ => prism.ThemeMode.system,
  };

  bool get pureBlack => _read('pureBlack') == true;
  int get customColor => switch (_read('customColor')) {
    int rgb when rgb >= 0 && rgb <= 0xffffff => rgb,
    _ => 0x0066cc,
  };
  bool get custom => accent == 7;
  String get customHex =>
      customColor.toRadixString(16).padLeft(6, '0').toUpperCase();
  int get accent => switch (_read('accentIndex')) {
    int n when n >= 0 && n <= 7 => n,
    _ => 0,
  };
  prism.ColorStyle get style =>
      prism.ColorStyle.values
          .where((e) => e.name == _read('colorStyle'))
          .firstOrNull ??
      prism.ColorStyle.vivid;
  String get styleLabel => sbrColorStyles.firstWhere((e) => e.$1 == style).$2;
  String get glass => switch (_read('glass')) {
    'off' => 'off',
    'ultra' => 'ultra',
    _ => 'standard',
  };
  bool get filledIcons => _read('filledIcons') != false;
  bool get fade => _read('tabAnimation') == 'fade';
  bool get fixedBar => _read('bottomBar') == 'fixed';
  String get barLabel => fixedBar ? '固定' : '悬浮';
  String get font => themeFonts.containsKey(_read('font'))
      ? _read('font') as String
      : 'system';
  String? get family => themeFamily(font);
  String get fontLabel => themeFonts[font]!;
  bool get followScale => _read('followScale') != false;
  int get percent => switch (_read('textPercent')) {
    int n when n >= 80 && n <= 130 => n,
    _ => 100,
  };
  String get scaleLabel => followScale ? '跟随系统' : '$percent%';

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
    var committed = false;
    final result = (_tail ?? Future<void>.value()).then((_) async {
      try {
        await bridge.updateThemeSettings(patch);
        _generation++;
        _saved.addAll(patch);
        committed = true;
        return true;
      } catch (_) {
        return false;
      } finally {
        _pending.remove(patch);
        if (_pending.isEmpty) _tail = null;
        // The optimistic value already painted. Only a rollback needs
        // another rebuild and another Prism theme transition.
        if (!committed) notifyListeners();
      }
    });
    _tail = result.then((_) {});
    return result;
  }
}
