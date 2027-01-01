import 'package:sbr_flutter_ui/theme_settings.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/prism_editor_kit.dart';

void main() {
  test('dedupeErrorMessage collapses repeated validation problems', () {
    const problem = 'selector member references unknown outbound: node-a';
    expect(dedupeErrorMessage('$problem; $problem; $problem'), problem);
    expect(
      dedupeErrorMessage('first problem; second problem; first problem'),
      'first problem; second problem',
    );
    expect(dedupeErrorMessage('plain error'), 'plain error');
  });

  test('theme-tint card lighter than gradient, every accent x style', () {
    final scheme = prism.seededColorScheme(
      seedColor: const Color(0xFF0066CC), brightness: Brightness.light,
    );
    for (final (style, label) in sbrColorStyles) {
      for (var i = 0; i < sbrAccentNames.length; i++) {
        sbrTheme.restore({'colorStyle': style.name, 'accentIndex': i});
        final card =
            sbrCardColor(sbrAccentSeeds[i], style, Brightness.light);
        // Never plain white: cards carry the theme tint.
        expect(card, isNot(const Color(0xFFFFFFFF)),
            reason: '$label/${sbrAccentNames[i]}');
        final deco = sbrPageDecoration(scheme);
        final gradient = deco.gradient! as LinearGradient;
        for (final stop in gradient.colors) {
          expect(card.computeLuminance(),
              greaterThan(stop.computeLuminance()),
              reason: '$label/${sbrAccentNames[i]}');
        }
        // Inset one step deeper than the card.
        expect(
            sbrInsetColor(sbrAccentSeeds[i], style, 0.84).computeLuminance(),
            lessThan(card.computeLuminance()),
            reason: '$label/${sbrAccentNames[i]} inset');
      }
    }
    sbrTheme.restore({});
  });

  testWidgets('edge swipe alone never fires back (system gesture owns it)', (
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
    // Right-edge right-to-left is the Android system back gesture;
    // the widget must not also fire, or one swipe unwinds two
    // levels and exits the app from a secondary page (.36/.37).
    await tester.dragFrom(Offset(width - 8, 300), const Offset(-160, 0));
    await tester.pumpAndSettle();
    expect(backs, 0);
    await tester.dragFrom(const Offset(8, 300), const Offset(160, 0));
    await tester.pumpAndSettle();
    expect(backs, 0);
  });

  testWidgets('system back pops editor one level, then root handler once', (
    tester,
  ) async {
    var rootBacks = 0;
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
          home: PopScope<Object?>(
            canPop: false,
            onPopInvokedWithResult: (didPop, result) {
              if (!didPop) rootBacks++;
            },
            child: Builder(
              builder: (context) => material.Scaffold(
                body: material.TextButton(
                  onPressed: () => showFullScreenEditor<void>(
                    context: context,
                    child: prism.AlertDialog(
                      title: '编辑',
                      child: const Text('字段区'),
                      actions: const [],
                    ),
                  ),
                  child: const Text('open'),
                ),
              ),
            ),
          ),
        ),
      ),
    );
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    expect(find.byType(EditorFullScreenPage), findsOneWidget);
    // One system back: only the editor route pops, root untouched.
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(find.byType(EditorFullScreenPage), findsNothing);
    expect(find.text('open'), findsOneWidget);
    expect(rootBacks, 0);
    // Next system back at the root route: handler fires exactly once.
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(rootBacks, 1);
    expect(find.text('open'), findsOneWidget);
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
    // At rest the delete layer is not in the tree at all (translucent
    // glass rows would show a resident red layer through).
    expect(find.text('删除'), findsNothing);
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

  testWidgets('select row in a group opens options and returns pick',
      (tester) async {
    String? picked;
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
          home: material.Scaffold(
            body: EditorGroup(
              rows: [
                EditorSelectRow(
                  title: '条件字段',
                  value: '域名后缀',
                  options: const ['域名后缀', 'Clash 模式'],
                  onChanged: (v) => picked = v,
                ),
                EditorRow(title: '直接行', onTap: () => picked = 'direct'),
              ],
            ),
          ),
        ),
      ),
    );
    // .39 regression: EditorSelectRow builds an EditorRow internally,
    // so EditorGroup could not extract its onTap and taps were dead.
    await tester.tap(find.text('域名后缀'));
    await tester.pumpAndSettle();
    expect(find.text('Clash 模式'), findsOneWidget);
    await tester.tap(find.text('Clash 模式'));
    await tester.pumpAndSettle();
    expect(picked, 'Clash 模式');
    await tester.tap(find.text('直接行'));
    await tester.pumpAndSettle();
    expect(picked, 'direct');
  });

  testWidgets('editor row swipe-delete fires', (tester) async {
    var deletes = 0;
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
          home: material.Scaffold(
            body: EditorGroup(
              rows: [
                EditorRow(
                  title: '规则 1',
                  onTap: () {},
                  onSwipeDelete: () => deletes++,
                ),
              ],
            ),
          ),
        ),
      ),
    );
    expect(find.text('删除'), findsNothing);
    await tester.dragFrom(const Offset(300, 26), const Offset(-140, 0));
    await tester.pumpAndSettle();
    expect(find.text('删除'), findsOneWidget);
    await tester.tap(find.text('删除'));
    await tester.pumpAndSettle();
    expect(deletes, 1);
  });
  testWidgets('group row segments build lazily and stay tappable',
      (tester) async {
    var built = 0;
    var taps = 0;
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
          home: material.Scaffold(
            body: CustomScrollView(
              slivers: [
                SliverList.builder(
                  itemCount: 100,
                  itemBuilder: (_, i) {
                    built++;
                    return SbrGroupRowSegment(
                      first: i == 0,
                      last: i == 99,
                      row: SbrPressRow(
                        onTap: () => taps++,
                        child: SizedBox(height: 52, child: Text('row $i')),
                      ),
                    );
                  },
                ),
              ],
            ),
          ),
        ),
      ),
    );
    // Only rows near the viewport exist; the other ~85 are not built.
    expect(built, lessThan(40));
    expect(find.text('row 0'), findsOneWidget);
    expect(find.text('row 99'), findsNothing);
    await tester.tap(find.text('row 0'));
    await tester.pump();
    expect(taps, 1);
  });

  _jsonCodeEditorTests();
}

void _jsonCodeEditorTests() {
  testWidgets('json code editor: line numbers, format, search', (tester) async {
    final controller = JsonHighlightController(text: '{"a":1,"b":[2,3]}');
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
          home: material.Scaffold(body: JsonCodeEditor(controller: controller)),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('1'), findsOneWidget);
    await tester.tap(find.byIcon(material.Icons.format_align_left_rounded));
    await tester.pumpAndSettle();
    expect(controller.text, contains('\n  "a": 1,'));
    expect(find.text('2'), findsOneWidget);
    await tester.tap(find.byIcon(material.Icons.search_rounded));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(prism.TextField).first, '"b"');
    await tester.tap(find.byIcon(material.Icons.keyboard_arrow_down_rounded));
    await tester.pumpAndSettle();
    expect(find.text('1/1'), findsOneWidget);
    expect(controller.selection.baseOffset, controller.text.indexOf('"b"'));
  });

  testWidgets('json code editor: wrapped line keeps numbers aligned',
      (tester) async {
    // Line 1 wraps several times at this width; line 2's number must
    // sit below all of line 1's visual rows, not one row down.
    final controller = JsonHighlightController(
      text: '{"long":"${'x' * 200}"}\n{"b":2}',
    );
    await tester.pumpWidget(
      prism.Theme(
        data: prism.ThemeData(),
        child: material.MaterialApp(
          home: material.Scaffold(
            body: SizedBox(
              width: 320,
              height: 400,
              child: JsonCodeEditor(controller: controller),
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    final one = tester.getTopLeft(find.text('1'));
    final two = tester.getTopLeft(find.text('2'));
    // One visual row is 12 * 1.45 = 17.4; a wrapped first line spans
    // well over three rows at 320 wide.
    expect(two.dy - one.dy, greaterThan(17.4 * 3));
  });
}
