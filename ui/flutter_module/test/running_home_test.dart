import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/main.dart';

// .34 device regression: service running but proxy page had no groups,
// uptime/network showed host-missing placeholders, and the outbound
// row still said 轻点右上角开关连接.
void main() {
  testWidgets('Running home: groups, uptime, network, outbound row', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(390, 844);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final startedAt =
        DateTime.now().millisecondsSinceEpoch ~/ 1000 - 65;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(const MethodChannel(sbrMethodChannelName), (
          call,
        ) async {
          switch (call.method) {
            case 'home.snapshot':
              return {
                'schemaVersion': 1,
                'sequence': 0,
                'runtimeStatus': 'Started',
                'startedAtSeconds': startedAt,
                'networkType': 'wifi',
                'groups': {
                  'isLoading': false,
                  'groups': [
                    {
                      'tag': '国外代理',
                      'type': 'selector',
                      'displayType': 'selector',
                      'selectable': true,
                      'selected': '节点A',
                      'isExpand': false,
                      'items': [
                        {
                          'tag': '节点A',
                          'type': 'vless',
                          'displayType': 'VLESS',
                          'urlTestTime': 0,
                          'urlTestDelay': 0,
                        },
                      ],
                    },
                  ],
                },
                'profiles': {
                  'selectedProfileId': -1,
                  'selectionState': 'none',
                  'profiles': [],
                },
              };
            case 'dashboard.exitInfo':
              return {'schemaVersion': 1, 'domestic': null, 'foreign': null};
            case 'theme.snapshot':
              return {'mode': 'system'};
            case 'traffic.snapshot':
              return {
                'schemaVersion': 1,
                'period': 'today',
                'available': false,
                'stats': null,
              };
            default:
              return null;
          }
        });

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockStreamHandler(
          const EventChannel(sbrEventChannelName),
          MockStreamHandler.inline(onListen: (args, sink) {}),
        );
    await tester.pumpWidget(const SbrApp());
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 1));

    expect(find.text('运行中'), findsWidgets);
    expect(find.text('国外代理 → 节点A'), findsOneWidget);
    expect(find.text('轻点右上角开关连接'), findsNothing);
    expect(find.text('—（宿主未提供）'), findsNothing);
    // 65s uptime renders as 01:05 (allow the tick to advance it).
    expect(
      find.byWidgetPredicate(
        (w) => w is Text && RegExp(r'^01:0[5-9]$').hasMatch(w.data ?? ''),
      ),
      findsOneWidget,
    );
    expect(find.text('Wi-Fi · 运行中'), findsOneWidget);

    await tester.tap(find.text('代理').last);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.text('国外代理'), findsOneWidget);
    expect(find.text('服务运行中，但未收到代理组'), findsNothing);
    expect(tester.takeException(), isNull);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel(sbrMethodChannelName),
          null,
        );
  });
}
