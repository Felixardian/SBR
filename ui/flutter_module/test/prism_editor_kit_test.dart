import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

void main() {
  testWidgets('left-edge right swipe goes back one level', (tester) async {
    var backs = 0;
    await tester.pumpWidget(
      Directionality(
        textDirection: TextDirection.ltr,
        child: EdgeSwipeBack(
          onBack: () => backs++,
          child: const SizedBox.expand(child: Text('page')),
        ),
      ),
    );
    // Swipe starting at the left edge, moving right: back.
    await tester.dragFrom(const Offset(8, 300), const Offset(160, 0));
    await tester.pumpAndSettle();
    expect(backs, 1);
    // Swipe starting mid-page: not a back gesture.
    await tester.dragFrom(const Offset(200, 300), const Offset(160, 0));
    await tester.pumpAndSettle();
    expect(backs, 1);
    // Short edge swipe: below threshold, no back.
    await tester.dragFrom(const Offset(8, 300), const Offset(30, 0));
    await tester.pumpAndSettle();
    expect(backs, 1);
  });
}
