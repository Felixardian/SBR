import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' show Switch;
import 'package:sbr_flutter_ui/main.dart';

void main() {
  testWidgets('preview renders and toggles its local service state', (
    tester,
  ) async {
    await tester.pumpWidget(const SbrPreviewApp());
    // PrismApp uses a Navigator-backed initial route. Let its first route
    // transition complete before asserting page contents.
    await tester.pumpAndSettle();

    expect(find.text('网络代理控制面板'), findsOneWidget);
    expect(find.text('未运行'), findsOneWidget);
    expect(find.byType(Switch), findsOneWidget);

    await tester.tap(find.byType(Switch));
    await tester.pumpAndSettle();

    expect(find.text('运行中'), findsOneWidget);
  });

  testWidgets('preview labels its data as disconnected demo state', (
    tester,
  ) async {
    await tester.pumpWidget(const SbrPreviewApp());
    await tester.pumpAndSettle();

    expect(find.textContaining('界面预览：数据为本地演示状态'), findsOneWidget);
  });
}
