part of 'main.dart';

class _QrScannerPage extends material.StatefulWidget {
  const _QrScannerPage();
  @override
  material.State<_QrScannerPage> createState() => _QrScannerPageState();
}

class _QrScannerPageState extends material.State<_QrScannerPage> {
  late final MobileScannerController _controller = MobileScannerController(
    detectionSpeed: DetectionSpeed.noDuplicates,
    formats: const [BarcodeFormat.qrCode],
  );
  bool _delivered = false;

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  void _onDetect(BarcodeCapture capture) {
    if (_delivered) return;
    final value = capture.barcodes.map((item) => item.rawValue)
        .whereType<String>().map((item) => item.trim())
        .firstWhere((item) => item.isNotEmpty, orElse: () => '');
    if (value.isEmpty) return;
    _delivered = true;
    material.Navigator.of(context).pop(value);
  }

  @override
  material.Widget build(material.BuildContext context) => EdgeSwipeBack(
    onBack: () => material.Navigator.of(context).pop(),
    child: Stack(fit: StackFit.expand, children: [
      MobileScanner(controller: _controller, onDetect: _onDetect),
      Positioned(top: 0, left: 0, right: 0, child: SafeArea(
        child: PrismPageHeader(
          title: '扫码导入',
          onBack: () => material.Navigator.of(context).pop(),
        ),
      )),
      IgnorePointer(child: Center(child: Container(
        width: 260, height: 260,
        decoration: BoxDecoration(
          border: Border.all(color: material.Colors.white, width: 3),
          borderRadius: BorderRadius.circular(24),
        ),
      ))),
      const Positioned(left: 24, right: 24, bottom: 32, child: SafeArea(
        child: Text('将二维码放入取景框内，识别后会自动处理配置或节点链接。',
          textAlign: TextAlign.center,
          style: TextStyle(color: material.Colors.white, fontSize: 14,
            shadows: [Shadow(blurRadius: 8, color: material.Colors.black)]),
        ),
      )),
    ]),
  );
}

void main() {
  // Never leave a release build on the blank grey ErrorWidget: show
  // the failure so a grey page is diagnosable from a screenshot.
  ErrorWidget.builder = (details) => material.Material(
        color: const Color(0xFFF2F2F7),
        child: Padding(
          padding: const EdgeInsets.all(20),
          child: Text('页面出错：${details.exception}',
              style: const TextStyle(color: Color(0xFFD70015), fontSize: 13)),
        ),
      );
  runApp(const SbrApp());
}

/// ColorStyle (vivid default) + accent seed, persisted host-side;
/// theme page updates these and the app rebuilds seeded schemes.
final sbrColorStyle = ValueNotifier<String>('vivid');
final sbrAccentIndex = ValueNotifier<int>(0);
const sbrAccentSeeds = [
  Color(0xFF0066CC), Color(0xFF0066CC), Color(0xFF8E2FB8),
  Color(0xFF1E7A34), Color(0xFFB25E00), Color(0xFFD70015),
  Color(0xFF007A75),
];

class SbrApp extends StatelessWidget {
  const SbrApp({super.key});

  @override
  Widget build(BuildContext context) {
    // Reference palette (user 2026-12-24): light blue-to-mint
    // gradient backdrop with a top-right glow (painted in main),
    // translucent white glass cards, light blue/mint inner blocks,
    // deep blue text. Dark stays pure black + deep-grey cards.
    // Explicit schemes so seeded colours cannot drift surfaces.
    final lightTheme = ThemeData(colorScheme: const ColorScheme(
      brightness: Brightness.light,
      primary: Color(0xFF0066CC), onPrimary: Color(0xFFFFFFFF),
      primaryContainer: Color(0xFFD6EEF7), onPrimaryContainer: Color(0xFF0B4A7A),
      secondary: Color(0xFF3F5D70), onSecondary: Color(0xFFFFFFFF),
      tertiary: Color(0xFFB25E00), onTertiary: Color(0xFFFFFFFF),
      error: Color(0xFFD70015), onError: Color(0xFFFFFFFF),
      surface: Color(0xFFF2F2F7), onSurface: Color(0xFF12365E),
      // Prism Card fills from surfaceBright in light mode; translucent
      // white so the gradient/glow shows through as glass.
      surfaceBright: Color(0xFFFFFFFF), surfaceDim: Color(0xFFE5E5EA),
      surfaceContainerLowest: Color(0xFFFFFFFF),
      surfaceContainerLow: Color(0xFFFFFFFF),
      // Prism block level (mode capsules, segmented track inset):
      // light blue / mint inner blocks.
      surfaceContainer: Color(0xFFE9E9EE),
      surfaceContainerHigh: Color(0xFFDEDEE3),
      surfaceContainerHighest: Color(0xFFD1D1D6),
      onSurfaceVariant: Color(0xFF3F5D70),
      outline: Color(0xFF8E8E93), outlineVariant: Color(0xFFC7C7CC),
    ));
    final darkTheme = ThemeData(colorScheme: const ColorScheme(
      brightness: Brightness.dark,
      primary: Color(0xFF0066CC), onPrimary: Color(0xFFFFFFFF),
      primaryContainer: Color(0xFF12365C), onPrimaryContainer: Color(0xFFB9D8FF),
      secondary: Color(0xFF98989F), onSecondary: Color(0xFF000000),
      tertiary: Color(0xFFFF9F0A), onTertiary: Color(0xFF000000),
      error: Color(0xFFFF453A), onError: Color(0xFFFFFFFF),
      surface: Color(0xFF000000), onSurface: Color(0xFFFFFFFF),
      surfaceBright: Color(0xFF1C1C1E), surfaceDim: Color(0xFF000000),
      surfaceContainerLowest: Color(0xFF1C1C1E),
      surfaceContainerLow: Color(0xFF1C1C1E),
      surfaceContainer: Color(0xFF1C1C1E),
      surfaceContainerHigh: Color(0xFF2C2C2E),
      surfaceContainerHighest: Color(0xFF3A3A3C),
      onSurfaceVariant: Color(0xFF98989F),
      outline: Color(0xFF48484A), outlineVariant: Color(0xFF2C2C2E),
    ));

    return ValueListenableBuilder<String>(
      valueListenable: sbrColorStyle,
      builder: (context, styleName, _) => ValueListenableBuilder<int>(
        valueListenable: sbrAccentIndex,
        builder: (context, accent, _) {
          final style = ColorStyle.values.firstWhere(
            (e) => e.name == styleName,
            orElse: () => ColorStyle.vivid,
          );
          final seed = sbrAccentSeeds[accent.clamp(0, 6)];
          return PrismApp(
      title: 'Singbox R',
      theme: ThemeData(colorScheme: seededColorScheme(
        seedColor: seed, brightness: Brightness.light, style: style)),
      darkTheme: ThemeData(colorScheme: seededColorScheme(
        seedColor: seed, brightness: Brightness.dark, style: style)),
      // Null would draw no glass at all; standard enables the
      // liquid-glass treatment (dock lens, switches) at the
      // cheaper quality tier.
      liquidGlass: (WidgetsBinding.instance.platformDispatcher
                .accessibilityFeatures.highContrast ||
            WidgetsBinding.instance.platformDispatcher
                .accessibilityFeatures.disableAnimations)
        ? null
        : LiquidGlassQuality.standard,
      // ignore: deprecated_member_use
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN'), Locale('en', 'US')],
      debugShowCheckedModeBanner: false,
      builder: (context, child) {
        final size = MediaQuery.sizeOf(context);
        return ViewScope(
          size: size,
          isMobile: size.width < 600,
          // PrismApp provides no Material/ScaffoldMessenger ancestor;
          // material pages (rule sets, groups, nodes, editors) need
          // both, otherwise they throw and render as a grey page.
          child: material.Theme(
            data: material.ThemeData(
              snackBarTheme: const material.SnackBarThemeData(
                behavior: material.SnackBarBehavior.floating,
                backgroundColor: Color(0xFF2C2C2E),
                contentTextStyle: TextStyle(color: Color(0xFFFFFFFF), fontSize: 15),
                actionTextColor: Color(0xFF64D2FF),
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.all(Radius.circular(16)),
                ),
              ),
            ),
            child: material.ScaffoldMessenger(
            // Transparent Scaffold so SnackBars (undo-delete etc.)
            // still have a host now that pages are prism, not
            // material Scaffolds.
            child: material.Scaffold(
              backgroundColor: const Color(0x00000000),
              body: material.Material(
                type: material.MaterialType.transparency,
                child: child!,
              ),
            ),
            ),
          ),
        );
      },
      home: const SbrHomePage(),
          );
        },
      ),
    );
  }
}
