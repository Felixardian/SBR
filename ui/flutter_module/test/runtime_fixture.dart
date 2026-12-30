import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/main.dart';

class RuntimeFixture {
  Map<String, int> memory = {
    'rss': 64592281,
    'pss': 48234496,
    'graphics': 0,
    'nativeHeap': 16777216,
  };
  final theme = <String, Object?>{'accentIndex': 0, 'colorStyle': 'vivid'};
  bool failThemeWrite = false;
  bool batteryIgnored = false;
  bool useTestProfile = false;
  Future<void>? documentWait;
  final calls = <String>[];
  int count(String name) => calls.where((entry) => entry == name).length;
  late MockStreamHandlerEventSink events;
  int sequence = 0;

  Future<void> mount(
    WidgetTester tester, {
    bool running = false,
    double width = 390,
    double height = 1450,
    double dpr = 1,
    Widget child = const SbrApp(),
  }) async {
    tester.view.physicalSize = Size(width, height) * dpr;
    tester.view.devicePixelRatio = dpr;
    addTearDown(tester.view.reset);
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const methods = MethodChannel(sbrMethodChannelName);
    const stream = EventChannel(sbrEventChannelName);
    messenger.setMockMethodCallHandler(methods, (call) async {
      calls.add(call.method);
      switch (call.method) {
        case 'home.snapshot':
          return {
            'schemaVersion': 1,
            'sequence': 0,
            'runtimeStatus': running ? 'Started' : 'Stopped',
            'startedAtSeconds': running
                ? DateTime.now().millisecondsSinceEpoch ~/ 1000 - 70
                : 0,
            'networkType': 'wifi',
            'groups': {'isLoading': false, 'groups': []},
            'profiles': {
              'selectedProfileId': useTestProfile ? 77 : 0,
              'selectionState': useTestProfile ? 'valid' : 'none',
              'profiles': [
                if (useTestProfile) {'id': 77, 'name': 'test', 'interval': 0},
              ],
            },
          };
        case 'profiles.overview':
          return {
            'revision': 'v1',
            'stats': {'rules': 7},
            'modes': ['Rule'],
            'groups': [],
          };
        case 'profiles.detail':
          await documentWait;
          return {
            'schemaVersion': 1,
            'document': {
              'content': '{}',
              'formatted': '{}',
              'revision': 'v1',
              'stats': {},
            },
          };
        case 'rules.metadata':
          return {'schemaVersion': 1, 'active': [], 'disabled': []};
        case 'traffic.snapshot':
          return {
            'schemaVersion': 1,
            'period': 'today',
            'available': true,
            'stats': {'totalUp': 1024, 'totalDown': 2048},
          };
        case 'traffic.todayBytes':
          return 4096 * count(call.method);
        case 'app.memory':
          return memory;
        case 'connections.snapshot':
          return {'isLoading': false, 'connections': []};
        case 'logs.snapshot':
          return {'defaultLevel': 'Info', 'logs': []};
        case 'app.batteryStatus':
        case 'app.batteryRequest':
          return batteryIgnored;
        case 'settings.snapshot':
          return <String, Object?>{};
        case 'theme.snapshot':
          return Map.of(theme);
        case 'theme.update':
          if (failThemeWrite)
            throw PlatformException(code: 'theme_update_failed');
          theme.addAll(
            Map<String, Object?>.from(call.arguments['values'] as Map),
          );
          return Map.of(theme);
        case 'connections.start':
        case 'connections.stop':
        case 'logs.start':
        case 'logs.stop':
        case 'logs.clear':
          return true;
        default:
          return null;
      }
    });
    messenger.setMockStreamHandler(
      stream,
      MockStreamHandler.inline(
        onListen: (args, sink) {
          events = sink;
        },
      ),
    );
    addTearDown(() {
      messenger.setMockMethodCallHandler(methods, null);
      messenger.setMockStreamHandler(stream, null);
    });
    await tester.pumpWidget(child);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> open(WidgetTester tester, String label) async {
    final tile = find.text(label).first;
    await tester.ensureVisible(tile);
    await tester.pump();
    await tester.tap(tile);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
  }

  Future<void> back(WidgetTester tester) async {
    await tester.binding.handlePopRoute();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
  }

  Future<void> lifecycle(WidgetTester tester, AppLifecycleState state) async {
    final observer =
        tester.state(find.byType(SbrHomePage)) as WidgetsBindingObserver;
    observer.didChangeAppLifecycleState(state);
    await tester.pump();
  }

  Future<void> finish(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
  }
}
