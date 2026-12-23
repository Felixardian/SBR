// ignore: deprecated_member_use
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';
import 'package:sbr_flutter_ui/legacy_tools_page.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('about page renders native application and core information', (tester) async {
    const channel = MethodChannel(sbrMethodChannelName);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      expect(call.method, 'about.snapshot');
      return {
        'schemaVersion': 1,
        'appVersion': '9.8.7',
        'coreVersion': 'sing-box test-core',
        'ui': 'Flutter + Prism UI',
        'repository': 'https://github.com/Felixardian/SBR',
      };
    });
    try {
      await tester.pumpWidget(MaterialApp(
        home: LegacyToolPage(
          route: 'about',
          bridge: SbrBridgeClient(methods: channel),
          onBack: () {},
        ),
      ));
      await tester.pumpAndSettle();
      expect(find.text('关于'), findsOneWidget);
      expect(find.text('9.8.7'), findsOneWidget);
      expect(find.text('sing-box test-core'), findsOneWidget);
      expect(find.text('Flutter + Prism UI'), findsOneWidget);
      expect(find.text('https://github.com/Felixardian/SBR'), findsOneWidget);
    } finally {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    }
  });
}
