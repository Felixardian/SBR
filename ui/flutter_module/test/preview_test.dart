import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' show Switch;
import 'package:sbr_flutter_ui/main.dart';

void main() {
  testWidgets('preview renders and toggles its local service state', (
    tester,
  ) async {
    await tester.pumpWidget(const SbrPreviewApp());

    expect(find.text('Singbox R'), findsOneWidget);
    expect(find.text('未运行'), findsOneWidget);

    await tester.tap(find.byType(Switch));
    await tester.pumpAndSettle();

    expect(find.text('运行中'), findsOneWidget);
  });

  testWidgets('preview labels its data as disconnected demo state', (
    tester,
  ) async {
    await tester.pumpWidget(const SbrPreviewApp());

    expect(
      find.textContaining('尚未连接 SBR 的 BoxHost 或 Rust Hub'),
      findsOneWidget,
    );
  });
}
