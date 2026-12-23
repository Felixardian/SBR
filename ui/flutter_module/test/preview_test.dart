import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/main.dart';

void main() {
  testWidgets('home reports unavailable host data instead of fake service state', (
    tester,
  ) async {
    // Model a host that has not registered the v1 channel. Returning null
    // exercises the same unavailable-snapshot path deterministically.
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
      const MethodChannel(sbrMethodChannelName),
      (call) async => null,
    );

    await tester.pumpWidget(const SbrPreviewApp());
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 1));

    expect(find.text('网络代理控制面板'), findsOneWidget);
    await tester.scrollUntilVisible(
      find.text('只读界面：服务控制、配置切换和代理组选择仍由原生 Compose 页面负责。'),
      300,
      scrollable: find.byType(Scrollable).first,
    );
    expect(find.text('只读界面：服务控制、配置切换和代理组选择仍由原生 Compose 页面负责。'), findsOneWidget);
    expect(find.text('未运行'), findsNothing);
    expect(find.text('运行中'), findsNothing);
    expect(find.text('重新连接'), findsOneWidget);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
      const MethodChannel(sbrMethodChannelName),
      null,
    );
  });
}
