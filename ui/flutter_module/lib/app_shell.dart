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
  material.Widget build(material.BuildContext context) => material.Scaffold(
    appBar: material.AppBar(
      title: const Text('扫码导入'),
      leading: material.IconButton(
        tooltip: '取消', icon: const Icon(material.Icons.close),
        onPressed: () => material.Navigator.of(context).pop(),
      ),
    ),
    body: Stack(fit: StackFit.expand, children: [
      MobileScanner(controller: _controller, onDetect: _onDetect),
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

void main() => runApp(const SbrApp());

class SbrApp extends StatelessWidget {
  const SbrApp({super.key});

  @override
  Widget build(BuildContext context) {
    final lightTheme = ThemeData(
      useMaterial3: true,
      brightness: Brightness.light,
      colorScheme: ColorScheme.fromSeed(
        seedColor: const Color(0xFF2867D8),
        brightness: Brightness.light,
      ),
      scaffoldBackgroundColor: const Color(0xFFF2F2F7),
      cardTheme: CardThemeData(
        elevation: 0,
        margin: EdgeInsets.zero,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(20)),
      ),
    );
    final darkTheme = ThemeData(
      useMaterial3: true,
      brightness: Brightness.dark,
      colorScheme: ColorScheme.fromSeed(
        seedColor: const Color(0xFF78A9FF),
        brightness: Brightness.dark,
      ),
      cardTheme: CardThemeData(
        elevation: 0,
        margin: EdgeInsets.zero,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(20)),
      ),
    );

    return PrismApp(
      title: 'Singbox R',
      theme: lightTheme,
      darkTheme: darkTheme,
      // ignore: deprecated_member_use
      localizationsDelegates: const [GlobalMaterialLocalizations.delegate, GlobalWidgetsLocalizations.delegate, GlobalCupertinoLocalizations.delegate, SbrUiLocalizations.delegate],
      supportedLocales: const [Locale('zh', 'CN'), Locale('en', 'US')],
      debugShowCheckedModeBanner: false,
      builder: (context, child) {
        final size = MediaQuery.sizeOf(context);
        return ViewScope(
          size: size,
          isMobile: size.width < 600,
          child: child!,
        );
      },
      home: const SbrHomePage(),
    );
  }
}
