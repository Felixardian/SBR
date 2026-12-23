import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

void main() => runApp(const SbrPreviewApp());

class SbrPreviewApp extends StatelessWidget {
  const SbrPreviewApp({super.key});

  @override
  Widget build(BuildContext context) {
    final theme = ThemeData(
      colorScheme: ColorScheme.fromSeed(
        seedColor: const Color(0xFF007AFF),
        style: ColorStyle.soft,
      ),
    );

    return PrismApp(
      title: 'Singbox R',
      theme: theme,
      darkTheme: theme,
      localizationsDelegates: const [SbrUiLocalizations.delegate],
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
      home: const SbrHomePreview(),
    );
  }
}

class SbrHomePreview extends StatefulWidget {
  const SbrHomePreview({super.key});

  @override
  State<SbrHomePreview> createState() => _SbrHomePreviewState();
}

class _SbrHomePreviewState extends State<SbrHomePreview> {
  bool _running = false;

  @override
  Widget build(BuildContext context) {
    final colors = context.colorScheme;

    return Surface(
      color: colors.surface,
      child: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.fromLTRB(20, 18, 20, 32),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                'Singbox R',
                style: TextStyle(fontSize: 32, fontWeight: FontWeight.w700),
              ),
              const SizedBox(height: 6),
              Text(
                '网络代理控制面板',
                style: TextStyle(color: colors.onSurfaceVariant, fontSize: 14),
              ),
              const SizedBox(height: 28),
              Text(
                '服务',
                style: TextStyle(
                  color: colors.onSurfaceVariant,
                  fontSize: 13,
                  fontWeight: FontWeight.w600,
                ),
              ),
              const SizedBox(height: 10),
              Surface(
                color: colors.surfaceContainer,
                child: ListRow(
                  title: const Text('运行状态'),
                  subtitle: Text(_running ? '运行中' : '未运行'),
                  trailing: Switch(
                    value: _running,
                    onChanged: (value) => setState(() => _running = value),
                  ),
                ),
              ),
              const SizedBox(height: 24),
              Text(
                '配置',
                style: TextStyle(
                  color: colors.onSurfaceVariant,
                  fontSize: 13,
                  fontWeight: FontWeight.w600,
                ),
              ),
              const SizedBox(height: 10),
              Surface(
                color: colors.surfaceContainer,
                child: const ListRow(
                  title: Text('当前配置'),
                  subtitle: Text('默认配置'),
                  trailing: Text('已选择'),
                ),
              ),
              const SizedBox(height: 24),
              Text(
                '运行概览',
                style: TextStyle(
                  color: colors.onSurfaceVariant,
                  fontSize: 13,
                  fontWeight: FontWeight.w600,
                ),
              ),
              const SizedBox(height: 10),
              Surface(
                color: colors.surfaceContainer,
                child: const Column(
                  children: [
                    ListRow(
                      title: Text('活动连接'),
                      trailing: Text('0'),
                    ),
                    ListRow(
                      title: Text('上行流量'),
                      trailing: Text('0 B'),
                    ),
                    ListRow(
                      title: Text('下行流量'),
                      trailing: Text('0 B'),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 18),
              Text(
                '界面预览：数据为本地演示状态，尚未连接 SBR 的 BoxHost 或 Rust Hub。',
                style: TextStyle(
                  color: colors.onSurfaceVariant,
                  fontSize: 12,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class SbrUiLocalizations extends UiLocalizations {
  const SbrUiLocalizations();

  static const delegate = _SbrUiLocalizationsDelegate();

  @override
  String get back => '返回';
  @override
  String get cancel => '取消';
  @override
  String get clearSearch => '清除搜索';
  @override
  String get close => '关闭';
  @override
  String get copy => '复制';
  @override
  String get cut => '剪切';
  @override
  String get dialog => '对话框';
  @override
  String get hidePassword => '隐藏密码';
  @override
  String get more => '更多';
  @override
  String get noSearchResults => '没有搜索结果';
  @override
  String get paste => '粘贴';
  @override
  String get reset => '重置';
  @override
  String get select => '选择';
  @override
  String get search => '搜索';
  @override
  String get selectAll => '全选';
  @override
  String get showLess => '收起';
  @override
  String get showMore => '显示更多';
  @override
  String get showPassword => '显示密码';
  @override
  String get sort => '排序';
  @override
  String get submit => '确定';
}

class _SbrUiLocalizationsDelegate
    extends LocalizationsDelegate<UiLocalizations> {
  const _SbrUiLocalizationsDelegate();

  @override
  bool isSupported(Locale locale) =>
      locale.languageCode == 'zh' || locale.languageCode == 'en';

  @override
  Future<UiLocalizations> load(Locale locale) async =>
      const SbrUiLocalizations();

  @override
  bool shouldReload(_SbrUiLocalizationsDelegate old) => false;
}
