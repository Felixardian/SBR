import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/tailscale_page.dart';

void main() {
  group('tailscaleErrorText', () {
    test('storage errors get a hint and keep the kernel original', () {
      const original =
          'tailscale storage: open state_directory: permission denied (os error 13)';
      final text = tailscaleErrorText(
        PlatformException(code: 'tailscale_failed', message: original),
      );
      expect(text, contains('身份状态目录不可用'));
      expect(text, contains('原文：$original'));
    });

    test('keystore seal errors get the storage hint', () {
      final text = tailscaleErrorText(
        PlatformException(
          code: 'tailscale_failed',
          message: 'host keystore seal failed',
        ),
      );
      expect(text, contains('身份存储失败'));
      expect(text, contains('原文：host keystore seal failed'));
    });

    test('login errors point at browser auth / auth key', () {
      final text = tailscaleErrorText(
        PlatformException(
          code: 'tailscale_failed',
          message: 'control: unauthorized, invalid auth_key',
        ),
      );
      expect(text, contains('需要登录'));
      expect(text, contains('原文：control: unauthorized, invalid auth_key'));
    });

    test('machine auth is not reported as a login failure', () {
      final text = tailscaleErrorText(
        PlatformException(
          code: 'tailscale_failed',
          message: 'NeedsMachineAuth',
        ),
      );
      expect(text, contains('等待管理员批准'));
    });

    test('unclassified errors pass through verbatim', () {
      expect(
        tailscaleErrorText(
          PlatformException(code: 'x', message: 'dial tcp: i/o timeout'),
        ),
        'dial tcp: i/o timeout',
      );
      expect(tailscaleErrorText(StateError('请先创建并选择一个配置。')),
          contains('请先创建并选择一个配置。'));
    });

    test('empty PlatformException message falls back to the code', () {
      expect(
        tailscaleErrorText(PlatformException(code: 'tailscale_failed')),
        'tailscale_failed',
      );
    });
  });
}
