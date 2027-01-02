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
    final value = capture.barcodes
        .map((item) => item.rawValue)
        .whereType<String>()
        .map((item) => item.trim())
        .firstWhere((item) => item.isNotEmpty, orElse: () => '');
    if (value.isEmpty) return;
    _delivered = true;
    material.Navigator.of(context).pop(value);
  }

  @override
  material.Widget build(material.BuildContext context) => EdgeSwipeBack(
    onBack: () => material.Navigator.of(context).pop(),
    child: Stack(
      fit: StackFit.expand,
      children: [
        MobileScanner(
          controller: _controller,
          onDetect: _onDetect,
          onDetectError: (error, stackTrace) =>
              debugPrint('QR scanner detect error: $error'),
          placeholderBuilder: (_) => const ColoredBox(
            color: material.Colors.black,
            child: Center(
              child: Text(
                '正在打开相机…',
                style: TextStyle(color: material.Colors.white, fontSize: 15),
              ),
            ),
          ),
          // Default error widget is English and offers no way out;
          // a denied camera permission looked like a dead scanner.
          errorBuilder: (context, error) => ColoredBox(
            color: material.Colors.black,
            child: Center(
              child: Padding(
                padding: const EdgeInsets.all(24),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(
                      error.errorCode == MobileScannerErrorCode.permissionDenied
                          ? '相机权限被拒绝\n请在系统设置中允许 RsBox 使用相机，然后重试。'
                          : '相机打开失败：${error.errorDetails?.message ?? error.errorCode.message}',
                      textAlign: TextAlign.center,
                      style: const TextStyle(
                        color: material.Colors.white,
                        fontSize: 15,
                      ),
                    ),
                    const SizedBox(height: 16),
                    material.FilledButton(
                      onPressed: () => _controller.start(),
                      child: const Text('重试'),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
        Positioned(
          top: 0,
          left: 0,
          right: 0,
          child: SafeArea(
            child: PrismPageHeader(
              title: '扫码导入',
              onBack: () => material.Navigator.of(context).pop(),
            ),
          ),
        ),
        IgnorePointer(
          child: Center(
            child: Container(
              width: 260,
              height: 260,
              decoration: BoxDecoration(
                border: Border.all(color: material.Colors.white, width: 3),
                borderRadius: BorderRadius.circular(24),
              ),
            ),
          ),
        ),
        const Positioned(
          left: 24,
          right: 24,
          bottom: 32,
          child: SafeArea(
            child: Text(
              '将二维码放入取景框内，识别后会自动处理配置或节点链接。',
              textAlign: TextAlign.center,
              style: TextStyle(
                color: material.Colors.white,
                fontSize: 15,
                shadows: [Shadow(blurRadius: 8, color: material.Colors.black)],
              ),
            ),
          ),
        ),
      ],
    ),
  );
}

/// Graphics memory governance (.51, device Graphics 371MB):
/// the default ImageCache allows 100MB of decoded bitmaps;
/// this UI only decodes 96px app icons (~36KB each), so cap it
/// hard: 64 icons / 8MB halves the retained ceiling.
///
/// MUST ensureInitialized() first: .51 accessed
/// PaintingBinding.instance before runApp() created the
/// binding, checkInstance threw on the null instance, main()
/// died before runApp and the app would not open at all.
void configureGraphicsMemoryCache() {
  WidgetsFlutterBinding.ensureInitialized();
  final imageCache = PaintingBinding.instance.imageCache;
  imageCache.maximumSize = 64;
  imageCache.maximumSizeBytes = 8 << 20;
  SbrGpuResources.setLimit(SbrGpuResources.foregroundBytes);
}

void main(List<String> args) {
  configureGraphicsMemoryCache();
  LiquidGlassHost.allowSkiaPaintShader = args.contains('sbr-glass-paint');
  // Never leave a release build on the blank grey ErrorWidget: show
  // the failure so a grey page is diagnosable from a screenshot.
  ErrorWidget.builder = (details) => material.Material(
    color:
        WidgetsBinding.instance.platformDispatcher.platformBrightness ==
            Brightness.dark
        ? const Color(0xFF1C1C1E)
        : const Color(0xFFF2F2F7),
    child: Padding(
      padding: const EdgeInsets.all(20),
      child: Text(
        '页面出错：${details.exception}',
        style: const TextStyle(color: SbrSemantic.red, fontSize: 13),
      ),
    ),
  );
  runApp(const SbrApp());
}

ColorScheme _scheme(Brightness brightness, {bool? pureBlack}) {
  final seed = sbrSeed;
  final style = sbrTheme.style;
  if (brightness == Brightness.dark) {
    return seededColorScheme(
      seedColor: seed,
      brightness: Brightness.dark,
      style: style,
    ).copyWith(
      surface: (pureBlack ?? sbrTheme.pureBlack)
          ? const Color(0xFF000000)
          : sbrDarkSurface(seed, style, .08),
      surfaceBright: sbrCardColor(seed, style, Brightness.dark),
      surfaceContainer: sbrDarkSurface(seed, style, .11),
      surfaceContainerHigh: sbrDarkSurface(seed, style, .17),
      surfaceContainerHighest: sbrDarkSurface(seed, style, .26),
    );
  }
  return seededColorScheme(
    seedColor: seed,
    brightness: Brightness.light,
    style: style,
  ).copyWith(
    // Theme pale-tint cards (blue-mint light by default),
    // lighter than the gradient; inset blocks one step
    // deeper so card > block > inset reads on every page.
    surfaceBright: sbrCardColor(seed, style, Brightness.light),
    surfaceContainer: sbrInsetColor(seed, style, 0.84),
    surfaceContainerHigh: sbrInsetColor(seed, style, 0.78),
    surfaceContainerHighest: sbrInsetColor(seed, style, 0.70),
    outline: sbrInsetColor(seed, style, 0.55),
    outlineVariant: sbrInsetColor(seed, style, 0.72),
  );
}

class SbrApp extends StatefulWidget {
  const SbrApp({super.key});

  @override
  State<SbrApp> createState() => _SbrAppState();
}

class _SbrAppState extends State<SbrApp> {
  bool _glassReady = false;

  @override
  void initState() {
    super.initState();
    // Paint the UI immediately, but never capture the default glass scene
    // before the host has had a chance to return the persisted off setting.
    unawaited(
      sbrTheme.load(SbrBridgeClient()).then((_) {
        if (mounted) setState(() => _glassReady = true);
      }),
    );
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: sbrTheme,
      builder: (context, _) {
        return lgw.LiquidGlassWidgets.wrap(
          theme: const lgw.GlassThemeData.ios27(),
          brightnessResolver: (c) => switch (sbrTheme.mode) {
            ThemeMode.dark => Brightness.dark,
            ThemeMode.light => Brightness.light,
            ThemeMode.system => MediaQuery.platformBrightnessOf(c),
          },
          child: PrismApp(
            title: 'RsBox',
            themeMode: sbrTheme.mode,
            textScale: sbrTheme.followScale ? null : sbrTheme.percent / 100,
            theme: ThemeData(
              fontFamily: sbrTheme.family,
              colorScheme: _scheme(Brightness.light),
            ),
            darkTheme: ThemeData(
              fontFamily: sbrTheme.family,
              colorScheme: _scheme(Brightness.dark),
            ),
            // Only SbrGlassScene owns the shared panel capture.
            liquidGlass: null,
            localizationsDelegates: const [
              // ignore: deprecated_member_use
              GlobalMaterialLocalizations.delegate,
              GlobalWidgetsLocalizations.delegate,
              // ignore: deprecated_member_use
              GlobalCupertinoLocalizations.delegate,
              SbrUiLocalizations.delegate,
            ],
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
                    fontFamily: sbrTheme.family,
                    brightness: context.colorScheme.brightness,
                    colorSchemeSeed: context.colorScheme.primary,
                    snackBarTheme: const material.SnackBarThemeData(
                      behavior: material.SnackBarBehavior.floating,
                      backgroundColor: Color(0xFF2C2C2E),
                      contentTextStyle: TextStyle(
                        color: Color(0xFFFFFFFF),
                        fontSize: 15,
                      ),
                      actionTextColor: Color(0xFF64D2FF),
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.all(Radius.circular(16)),
                      ),
                    ),
                  ),
                  child: material.ScaffoldMessenger(
                    // Keep the transparent SnackBar host outside the sampled scene.
                    child: material.Scaffold(
                      backgroundColor: const Color(0x00000000),
                      body: material.Material(
                        type: material.MaterialType.transparency,
                        child: SbrGlassScene(
                          mode: _glassReady
                              ? GlassMode.values.byName(sbrTheme.glass)
                              : GlassMode.off,
                          child: child!,
                        ),
                      ),
                    ),
                  ),
                ),
              );
            },
            home: const BannerHost(
              stacked: false,
              topInset: 8,
              child: SbrGlassContent(child: SbrHomePage()),
            ),
          ),
        );
      },
    );
  }
}
