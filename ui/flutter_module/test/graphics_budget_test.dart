import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/main.dart';

void main() {
  test(
    'glass budget uses physical pixels, including rotation and split view',
    () {
      const phone = MediaQueryData(size: Size(480, 1040), devicePixelRatio: 3);
      expect(useBackdropGlass(phone), isFalse);
      expect(
        useBackdropGlass(phone.copyWith(size: const Size(1040, 480))),
        isFalse,
      );
      expect(
        useBackdropGlass(phone.copyWith(size: const Size(480, 520))),
        isTrue,
      );
      expect(useBackdropGlass(phone.copyWith(devicePixelRatio: 2)), isTrue);
      expect(useBackdropGlass(const MediaQueryData()), isFalse);
    },
  );

  test('round up both axes and respect accessibility preferences', () {
    const edge = MediaQueryData(size: Size(1024, 768), devicePixelRatio: 2);
    expect(useBackdropGlass(edge), isTrue);
    expect(
      useBackdropGlass(edge.copyWith(size: const Size(1024.1, 768))),
      isFalse,
    );
    expect(useBackdropGlass(edge.copyWith(highContrast: true)), isFalse);
    expect(useBackdropGlass(edge.copyWith(disableAnimations: true)), isFalse);
  });
}
