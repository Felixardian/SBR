import 'package:flutter_test/flutter_test.dart';
import 'package:sbr_flutter_ui/main.dart';

void main() {
  testWidgets('home reports unavailable host data instead of fake service state', (
    tester,
  ) async {
    await tester.pumpWidget(const SbrPreviewApp());
    await tester.pumpAndSettle();

    expect(find.text('网络代理控制面板'), findsOneWidget);
    expect(find.text('只读界面：服务控制、配置切换和代理组选择仍由原生 Compose 页面负责。'), findsOneWidget);
    expect(find.text('未运行'), findsNothing);
    expect(find.text('运行中'), findsNothing);
    expect(find.text('重新连接'), findsOneWidget);
  });
}
