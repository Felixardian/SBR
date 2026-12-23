import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/bridge/sbr_bridge.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('system settings use the versioned native host snapshot and update methods', () async {
    const channel = MethodChannel(sbrMethodChannelName);
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      if (call.method == 'settings.snapshot' || call.method == 'settings.update') {
        return {
          'serviceMode': 'vpn',
          'dynamicNotification': true,
          'systemProxyEnabled': false,
          'allowBypass': false,
          'autoRedirect': true,
        };
      }
      throw MissingPluginException(call.method);
    });
    try {
      final bridge = SbrBridgeClient(methods: channel);
      final initial = await bridge.getSystemSettings();
      expect(initial['serviceMode'], 'vpn');
      expect(initial['dynamicNotification'], true);
      final updated = await bridge.updateSystemSettings({'systemProxyEnabled': false});
      expect(updated['systemProxyEnabled'], false);
      expect(calls.map((call) => call.method), ['settings.snapshot', 'settings.update']);
      expect(calls.last.arguments, {'values': {'systemProxyEnabled': false}});
    } finally {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    }
  });
}
