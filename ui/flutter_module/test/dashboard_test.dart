import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;
import 'package:sbr_flutter_ui/earth.dart';
import 'package:sbr_flutter_ui/main.dart';
import 'package:sbr_flutter_ui/page_deck.dart';
import 'runtime_fixture.dart';

Map<String, Object> sample(
  double lat,
  double lon,
  String country,
  String isp,
) => {
  'ip': '192.0.2.38',
  'country': country,
  'org': isp,
  'city': '',
  'flagEmoji': '',
  'typeLabel': '',
  'qualityLabel': '',
  'latitude': lat,
  'longitude': lon,
};

void main() {
  test(
    'Persisted dashboard validates ids and retains intentional empty lists',
    () {
      expect(parseDashboardLayout(null), [
        'connection',
        'proxy',
        'mode',
        'network',
        'insights',
        'traffic',
        'logs',
        'memory',
      ]);
      expect(parseDashboardLayout('proxy,garbage,proxy,mode'), [
        'proxy',
        'mode',
      ]);
      expect(parseDashboardLayout(''), isEmpty);
      expect(parseDashboardLayout('obsolete'), parseDashboardLayout(null));
    },
  );

  test('Least recently used tiles are evicted after a hit', () {
    final cache = LruCache<int, String>(2);
    cache.get(1, () => 'one');
    cache.get(2, () => 'two');
    expect(cache.get(1, () => fail('lost one')), 'one');
    cache.get(3, () => 'three');
    expect(cache.get(2, () => 'new'), 'new');
    expect(cache.length, 2);
  });

  testWidgets(
    'SBR1 atlas fits budget, decodes all regions and projects exit to centre',
    (t) async {
      final atlas = (await t.runAsync(EarthAtlas.load))!;
      expect(atlas.data.lengthInBytes, lessThan(3000000));
      const size = Size(358, 166);
      for (final (lat, lon) in [
        (35.68, 139.69),
        (51.5, -.12),
        (37.77, -122.42),
        (-17.7, 179.99),
      ]) {
        final painter = EarthPainter(
          atlas: atlas,
          latitude: lat,
          longitude: lon,
          sea: const Color(0xff0000ff),
          land: const Color(0xff00ff00),
          urban: const Color(0xff888888),
          marker: const Color(0xffff0000),
        );
        expect(painter.project(size, lat, lon), const Offset(179, 83));
        expect(
          painter.project(size, lat + 0.1, lon + 0.1).dx,
          greaterThan(179),
        );
        expect(painter.project(size, lat + 0.1, lon + 0.1).dy, lessThan(83));
        if (lon < 179) {
          final tile = atlas.tile(
            1 + ((lat + 90) / 5).floor() * 72 + ((lon + 180) / 5).floor(),
          );
          expect(tile[0].getBounds().isEmpty, isFalse);
          expect(tile[2].getBounds().isEmpty, isFalse);
        }
      }
      for (var i = 0; i < 2593; i += 31) {
        atlas.tile(i);
      }
      expect(atlas.cachedTiles, 6);
    },
  );

  testWidgets(
    'Dashboard starts and stops on the entire card and proxies open local nodes',
    (t) async {
      final h = RuntimeFixture()
        ..useTestProfile = true
        ..modes = ['Direct', 'Rule', 'Global', 'custom', 'Direct'];
      await h.mount(t);
      expect(find.byType(prism.Switch), findsNothing);
      expect(find.text('总计 24'), findsOneWidget);
      expect(find.text('本地节点'), findsNothing);
      expect(find.text('状态'), findsNothing);
      expect(find.text('接口不可用'), findsNothing);
      expect(
        t.getTopLeft(find.text('规则').first).dx,
        lessThan(t.getTopLeft(find.text('直连')).dx),
      );
      await t.tapAt(
        t.getTopRight(find.byKey(const Key('connection-card'))) +
            const Offset(-35, 28),
      );
      await t.pumpAndSettle();
      expect(h.count('service.start'), 1);
      await t.tap(find.byKey(const Key('proxy-card')));
      await t.pumpAndSettle();
      expect(find.text('本地节点'), findsOneWidget);
      await h.back(t);
      expect(find.text('未连接'), findsOneWidget);
      await h.finish(t);
      final running = RuntimeFixture()
        ..exit = sample(35.68, 139.69, '日本', 'Example');
      await running.mount(t, running: true);
      expect(find.text('192.0.2.38'), findsOneWidget);
      expect(find.text('日本'), findsOneWidget);
      expect(find.text('26 ms'), findsOneWidget);
      await t.tap(find.text('192.0.2.38'));
      await t.pump();
      expect(running.count('service.stop'), 1);
      await running.finish(t);
    },
  );

  testWidgets(
    'Card editor drag, remove, save, restore and add without switching tabs',
    (t) async {
      final h = RuntimeFixture();
      await h.mount(t);
      await t.tap(find.byKey(const Key('edit-dashboard')));
      await t.pumpAndSettle();
      expect(find.byType(prism.NavigationDock), findsNothing);
      final drag = find.byKey(const Key('drag-connection'));
      final start = t.getCenter(drag);
      final gesture = await t.startGesture(start);
      await t.pump();
      for (var i = 0; i < 10; i++) {
        await gesture.moveBy(const Offset(0, 7));
        await t.pump(const Duration(milliseconds: 24));
      }
      await t.pump(const Duration(milliseconds: 300));
      await gesture.up();
      await t.pumpAndSettle();
      expect(
        t.getCenter(drag).dy,
        greaterThan(t.getCenter(find.byKey(const Key('drag-proxy'))).dy),
      );
      await t.tap(find.byTooltip('移除网络'));
      await t.pumpAndSettle();
      await t.tap(find.byKey(const Key('save-cards')));
      await t.pumpAndSettle();
      expect(
        h.savedLayout,
        'proxy,connection,mode,insights,traffic,logs,memory',
      );
      await h.finish(t);
      await h.mount(t);
      expect(find.text('网络'), findsNothing);
      expect(
        t.getTopLeft(find.byKey(const Key('proxy-card'))).dy,
        lessThan(t.getTopLeft(find.byKey(const Key('connection-card'))).dy),
      );
      await t.tap(find.byKey(const Key('edit-dashboard')));
      await t.pumpAndSettle();
      await t.tap(find.byTooltip('添加网络'));
      await t.pumpAndSettle();
      await t.tap(find.byKey(const Key('save-cards')));
      await t.pumpAndSettle();
      expect(find.text('网络'), findsOneWidget);
      expect(h.savedLayout!.endsWith(',network'), isTrue);
      await h.finish(t);
    },
  );

  testWidgets(
    'Running rule search, refresh, editor and one-level back, DNS search and real clear',
    (t) async {
      final h = RuntimeFixture()..useTestProfile = true;
      await h.mount(t, running: true);
      await t.tap(find.byKey(const Key('rules-card')));
      await t.pumpAndSettle();
      expect(find.text('运行规则'), findsOneWidget);
      await t.enterText(find.byType(EditableText).first, 'EXAMPLE');
      await t.pumpAndSettle();
      expect(find.textContaining('domain_suffix'), findsOneWidget);
      expect(find.textContaining('clash_mode'), findsNothing);
      await t.tap(find.byTooltip('刷新'));
      await t.pumpAndSettle();
      expect(h.count('dashboard.rules'), 3);
      await t.tap(find.byTooltip('编辑规则'));
      await t.pumpAndSettle();
      expect(h.count('profiles.detail'), 1);
      await h.back(t);
      expect(find.text('运行规则'), findsOneWidget);
      await h.back(t);
      await t.tap(find.byKey(const Key('dns-card')));
      await t.pumpAndSettle();
      expect(find.text('DNS 缓存'), findsOneWidget);
      await t.enterText(find.byType(EditableText).first, '2001:db8');
      await t.pumpAndSettle();
      expect(find.text('media.example.net'), findsOneWidget);
      expect(find.text('cdn.example.org'), findsNothing);
      await t.tap(find.byTooltip('清空缓存'));
      await t.pumpAndSettle();
      expect(h.count('diagnostics.execute'), 1);
      expect(h.count('dashboard.dns'), 2);
      expect(h.dns, isEmpty);
      expect(find.text('media.example.net'), findsNothing);
      await h.back(t);
      await h.finish(t);
    },
  );

  testWidgets(
    'Slide clips adjacent pages in both directions and interruption drops the oldest',
    (t) async {
      final h = RuntimeFixture()..theme['tabAnimation'] = 'slide';
      await h.mount(t, height: 844);
      Finder page(int i) => find.byKey(ValueKey('$i:null:null'));
      await t.tap(find.text('代理').last);
      await t.pump();
      for (var i = 0; i < 5; i++) {
        await t.pump(const Duration(milliseconds: 24));
        final a = t.getRect(page(0)), b = t.getRect(page(2));
        expect(a.right, closeTo(b.left, .01));
        expect(a.top, b.top);
        expect(a.left, lessThan(0));
        expect(b.left, greaterThan(0));
        // Trial GlassTabBar adds its own FadeTransitions (opacity 1);
        // page slide itself must not fade.
        for (final fade in t.widgetList<FadeTransition>(
          find.descendant(
            of: find.byType(PageDeck),
            matching: find.byType(FadeTransition),
          ),
        )) {
          expect(fade.opacity.value, 1);
        }
      }
      final x = t.getTopLeft(page(0)).dx;
      await t.tapAt(t.getCenter(find.text('首页').first));
      await t.pump();
      expect(t.getTopLeft(page(0)).dx, closeTo(x, 1));
      await t.pump(const Duration(milliseconds: 32));
      expect(t.getTopLeft(page(0)).dx, greaterThan(x));
      await t.tapAt(t.getCenter(find.text('工具').last.first));
      await t.pump();
      expect(page(2), findsNothing);
      await t.pumpAndSettle();
      expect(page(0), findsNothing);
      expect(page(3), findsOneWidget);
      await h.finish(t);
    },
  );
}
