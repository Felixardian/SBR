// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

void main() {
  setUp(EdgeSwipeBack.resetClaimForTest);
  testWidgets('right-edge right-to-left swipe goes back one level', (
    tester,
  ) async {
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
    final width = tester.view.physicalSize.width / tester.view.devicePixelRatio;
    // Swipe starting at the right edge, moving left: back.
    await tester.dragFrom(Offset(width - 8, 300), const Offset(-160, 0));
    await tester.pumpAndSettle();
    expect(backs, 1);
    // Left-to-right swipe: not a back gesture here.
    await tester.dragFrom(const Offset(8, 300), const Offset(160, 0));
    await tester.pumpAndSettle();
    expect(backs, 1);
    // Swipe starting mid-page: not a back gesture.
    await tester.dragFrom(Offset(width - 200, 300), const Offset(-160, 0));
    await tester.pumpAndSettle();
    expect(backs, 1);
    // Short edge swipe: below threshold, no back.
    await tester.dragFrom(Offset(width - 8, 300), const Offset(-30, 0));
    await tester.pumpAndSettle();
    expect(backs, 1);
  });

  testWidgets('nested swipe layers fire back only once', (tester) async {
    var backs = 0;
    await tester.pumpWidget(
      Directionality(
        textDirection: TextDirection.ltr,
        child: EdgeSwipeBack(
          onBack: () => backs++,
          child: EdgeSwipeBack(
            onBack: () => backs++,
            child: const SizedBox.expand(child: Text('page')),
          ),
        ),
      ),
    );
    final width = tester.view.physicalSize.width / tester.view.devicePixelRatio;
    await tester.dragFrom(Offset(width - 8, 300), const Offset(-160, 0));
    await tester.pumpAndSettle();
    expect(backs, 1);
  });

  testWidgets('row swipe reveals delete, edge swipe does not', (tester) async {
    var deletes = 0;
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: Directionality(
          textDirection: TextDirection.ltr,
          child: material.Material(
            child: Align(
              alignment: Alignment.topCenter,
              child: SwipeDeleteRow(
                onDelete: () => deletes++,
                child: const SizedBox(
                  height: 56,
                  width: double.infinity,
                  child: ColoredBox(
                    color: Color(0xFFFFFFFF),
                    child: Text('row'),
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
    // Row swipe right-to-left from mid-row reveals delete.
    await tester.dragFrom(const Offset(300, 28), const Offset(-140, 0));
    await tester.pumpAndSettle();
    expect(find.text('删除'), findsOneWidget);
    await tester.tap(find.text('删除'));
    await tester.pumpAndSettle();
    expect(deletes, 1);
  });

  testWidgets('editor opens as a full-screen page and pops one level', (
    tester,
  ) async {
    String? result;
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
          home: Builder(
            builder: (context) => material.Scaffold(
              body: material.TextButton(
                onPressed: () async {
                  result = await showFullScreenEditor<String>(
                    context: context,
                    child: prism.AlertDialog(
                      title: '编辑 DNS 服务器',
                      hasFields: true,
                      child: const Text('字段区'),
                      actions: [
                        prism.TextButton(
                          onPressed: () => Navigator.pop(context),
                          child: const Text('取消'),
                        ),
                        prism.FilledButton(
                          onPressed: () => Navigator.pop(context, 'saved'),
                          child: const Text('保存'),
                        ),
                      ],
                    ),
                  );
                },
                child: const Text('open'),
              ),
            ),
          ),
        ),
      ),
    );
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    expect(find.byType(EditorFullScreenPage), findsOneWidget);
    expect(find.text('编辑 DNS 服务器'), findsOneWidget);
    await tester.tap(find.text('保存'));
    await tester.pumpAndSettle();
    expect(result, 'saved');
    expect(find.byType(EditorFullScreenPage), findsNothing);
    expect(find.text('open'), findsOneWidget);
  });
}
