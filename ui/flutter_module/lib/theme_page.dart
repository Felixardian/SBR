part of 'main.dart';

class _ThemePage extends StatelessWidget {
  const _ThemePage({required this.bridge, required this.onBack});
  final SbrBridgeClient bridge;
  final VoidCallback onBack;

  Future<void> save(BuildContext context, WireMap patch) async {
    if (!await sbrTheme.save(bridge, patch) && context.mounted) {
      material.ScaffoldMessenger.of(
        context,
      ).showSnackBar(const material.SnackBar(content: Text('主题未能保存，已恢复上次选择')));
    }
  }

  SbrPressRow _setting(
    BuildContext context,
    String field,
    String label,
    String value,
    Map<String, String> options,
  ) {
    final c = context.colorScheme;
    return SbrPressRow(
      onTap: () async {
        final choice = await _themeRoute<String>(
          context,
          _ThemeOptions(
            field: field,
            label: label,
            value: value,
            options: options,
          ),
        );
        if (choice != null && context.mounted) {
          await save(context, {field: choice});
        }
      },
      child: Padding(
        key: ValueKey('row-$field'),
        padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 17),
        child: Row(
          children: [
            Expanded(child: Text(label, style: const TextStyle(fontSize: 16))),
            const SizedBox(width: 8),
            Flexible(
              child: Align(
                alignment: Alignment.centerRight,
                child: Text(
                  options[value]!,
                  key: ValueKey('value-$field'),
                  textAlign: TextAlign.end,
                  style: TextStyle(fontSize: 15, color: c.onSurfaceVariant),
                ),
              ),
            ),
            const SizedBox(width: 4),
            Icon(
              material.Icons.chevron_right_rounded,
              size: 18,
              color: c.onSurfaceVariant,
            ),
          ],
        ),
      ),
    );
  }

  Widget _swatch(
    BuildContext context,
    int index,
    String name,
    Color color,
    VoidCallback onTap,
  ) {
    final selected = index == sbrTheme.accent;
    final c = context.colorScheme;
    final custom = index == 7;
    final fill = custom && !selected ? c.surfaceContainerHigh : color;
    return Expanded(
      child: Semantics(
        label: name,
        button: true,
        selected: selected,
        child: GestureDetector(
          key: ValueKey(custom ? 'custom-color' : 'seed-$index'),
          behavior: HitTestBehavior.opaque,
          onTap: onTap,
          child: SizedBox(
            height: 44,
            child: Center(
              child: Container(
                constraints: const BoxConstraints(maxWidth: 36, maxHeight: 36),
                decoration: BoxDecoration(
                  shape: BoxShape.circle,
                  border: Border.all(
                    color: selected ? c.primary : const Color(0),
                    width: 2,
                  ),
                ),
                padding: const EdgeInsets.all(2),
                child: DecoratedBox(
                  decoration: BoxDecoration(
                    color: fill,
                    shape: BoxShape.circle,
                  ),
                  child: Center(
                    child: custom || selected
                        ? Icon(
                            custom
                                ? material.Icons.colorize_rounded
                                : material.Icons.check_rounded,
                            size: 16,
                            color: fill.computeLuminance() > .18
                                ? const Color(0xff111111)
                                : const Color(0xffffffff),
                          )
                        : null,
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _heading(String title) => Padding(
    padding: const EdgeInsets.only(bottom: 14),
    child: Text(
      title,
      style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
    ),
  );

  Widget _modePhone(ThemeMode mode) {
    final light = _Phone(_scheme(Brightness.light));
    final dark = _Phone(_scheme(Brightness.dark));
    return switch (mode) {
      ThemeMode.light => light,
      ThemeMode.dark => dark,
      ThemeMode.system => Stack(
        fit: StackFit.expand,
        children: [
          light,
          ClipRect(clipper: const _RightHalf(), child: dark),
        ],
      ),
    };
  }

  Widget _choice(
    BuildContext context, {
    required String id,
    required String label,
    required bool selected,
    required Widget thumb,
    required WireMap patch,
  }) {
    final c = context.colorScheme;
    return Expanded(
      child: Semantics(
        button: true,
        selected: selected,
        child: GestureDetector(
          key: ValueKey(id),
          behavior: HitTestBehavior.opaque,
          onTap: () => save(context, patch),
          child: Column(
            children: [
              Container(
                width: 72,
                height: 99,
                padding: const EdgeInsets.all(6),
                decoration: BoxDecoration(
                  borderRadius: BorderRadius.circular(19),
                  color: selected ? c.primary.withValues(alpha: .09) : null,
                  border: Border.all(
                    width: 2,
                    color: selected ? c.primary : const Color(0x00000000),
                  ),
                ),
                child: Stack(
                  fit: StackFit.expand,
                  clipBehavior: Clip.none,
                  children: [
                    thumb,
                    if (selected)
                      Positioned(
                        right: -5,
                        bottom: -4,
                        child: DecoratedBox(
                          decoration: BoxDecoration(
                            shape: BoxShape.circle,
                            color: c.primary,
                            border: Border.all(
                              color: c.surfaceBright,
                              width: 2,
                            ),
                          ),
                          child: Padding(
                            padding: const EdgeInsets.all(2),
                            child: Icon(
                              material.Icons.check_rounded,
                              color: c.onPrimary,
                              size: 15,
                            ),
                          ),
                        ),
                      ),
                  ],
                ),
              ),
              const SizedBox(height: 6),
              Text(
                label,
                style: TextStyle(
                  fontSize: 14,
                  color: selected ? c.primary : c.onSurface,
                  fontWeight: selected ? FontWeight.w600 : FontWeight.normal,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final colors = context.colorScheme;
    return Column(
      children: [
        PrismPageHeader(title: '主题', onBack: onBack),
        Expanded(
          child: SingleChildScrollView(
            padding: const EdgeInsets.fromLTRB(16, 8, 16, 32),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                _Summary(colors),
                const SizedBox(height: 20),
                SbrCard(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      _heading('主题模式'),
                      Row(
                        children: [
                          for (final (mode, label) in [
                            (ThemeMode.system, '自动'),
                            (ThemeMode.light, '浅色'),
                            (ThemeMode.dark, '深色'),
                          ])
                            _choice(
                              context,
                              id: 'mode-${mode.name}',
                              label: label,
                              selected: sbrTheme.mode == mode,
                              thumb: _modePhone(mode),
                              patch: {'themeMode': mode.name},
                            ),
                        ],
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 16),
                SbrCard(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      _heading('纯黑模式'),
                      Row(
                        children: [
                          for (final black in [false, true])
                            _choice(
                              context,
                              id: black ? 'black-on' : 'black-off',
                              label: black ? '纯黑' : '标准',
                              selected: sbrTheme.pureBlack == black,
                              thumb: _Phone(
                                _scheme(Brightness.dark, pureBlack: black),
                              ),
                              patch: {'pureBlack': black},
                            ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      Text(
                        '仅在深色模式下生效',
                        style: TextStyle(
                          fontSize: 12,
                          color: colors.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 16),
                SbrCard(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Expanded(child: _heading('主题色彩')),
                          Padding(
                            padding: const EdgeInsets.only(bottom: 14),
                            child: Text(
                              sbrSeedLabel,
                              style: TextStyle(
                                color: colors.onSurfaceVariant,
                                fontSize: 13,
                              ),
                            ),
                          ),
                        ],
                      ),
                      Row(
                        children: [
                          for (final (index, name) in sbrAccentNames.indexed)
                            _swatch(
                              context,
                              index,
                              name,
                              sbrAccentSeeds[index],
                              () => save(context, {'accentIndex': index}),
                            ),
                          _swatch(
                            context,
                            7,
                            '自定义颜色',
                            Color(0xff000000 | sbrTheme.customColor),
                            () async {
                              final rgb = await _themeRoute<int>(
                                context,
                                const _ColorEditor(),
                              );
                              if (rgb != null && context.mounted) {
                                await save(context, {
                                  'accentIndex': 7,
                                  'customColor': rgb,
                                });
                              }
                            },
                          ),
                        ],
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 16),
                SbrGroupCard(
                  rows: [
                    _setting(
                      context,
                      'colorStyle',
                      '配色风格',
                      sbrTheme.style.name,
                      {
                        for (final (value, label) in sbrColorStyles)
                          value.name: label,
                      },
                    ),
                    _setting(
                      context,
                      'bottomBar',
                      '底栏',
                      sbrTheme.fixedBar ? 'fixed' : 'floating',
                      const {'floating': '悬浮', 'fixed': '固定'},
                    ),
                    _setting(
                      context,
                      'tabAnimation',
                      '选项卡动画',
                      sbrTheme.fade ? 'fade' : 'slide',
                      const {'slide': '滑动', 'fade': '淡入'},
                    ),
                    _setting(context, 'glass', '液态玻璃', sbrTheme.glass, const {
                      'off': '无',
                      'standard': '标准',
                      'ultra': '极致',
                    }),
                    Padding(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 18,
                        vertical: 12,
                      ),
                      child: Row(
                        children: [
                          Expanded(
                            child: Text(
                              '填充列表图标',
                              style: const TextStyle(fontSize: 16),
                            ),
                          ),
                          const SizedBox(width: 10),
                          SbrGlassControl.toggle(
                            child: Switch(
                              key: const ValueKey('filled-icons'),
                              semanticLabel: '填充列表图标',
                              value: sbrTheme.filledIcons,
                              onChanged: (enabled) =>
                                  save(context, {'filledIcons': enabled}),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 16),
                SbrGroupCard(
                  rows: [
                    _setting(context, 'font', '字体', sbrTheme.font, themeFonts),
                    Padding(
                      padding: const EdgeInsets.fromLTRB(18, 14, 18, 16),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Row(
                            children: [
                              const Expanded(
                                child: Text(
                                  '文本缩放',
                                  style: TextStyle(fontSize: 16),
                                ),
                              ),
                              const SizedBox(width: 10),
                              Flexible(
                                child: Text(
                                  sbrTheme.scaleLabel,
                                  textAlign: TextAlign.end,
                                  style: TextStyle(
                                    color: colors.onSurfaceVariant,
                                    fontSize: 15,
                                  ),
                                ),
                              ),
                            ],
                          ),
                          const SizedBox(height: 14),
                          Wrap(
                            spacing: 8,
                            runSpacing: 8,
                            children: [
                              for (final system in [true, false])
                                Chip(
                                  key: ValueKey(
                                    system ? 'scale-system' : 'scale-custom',
                                  ),
                                  label: system ? '跟随系统' : '自定义',
                                  selected: system == sbrTheme.followScale,
                                  onPressed: () =>
                                      save(context, {'followScale': system}),
                                ),
                            ],
                          ),
                          if (!sbrTheme.followScale) ...[
                            const SizedBox(height: 12),
                            Slider(
                              key: const ValueKey('scale-slider'),
                              value: sbrTheme.percent.toDouble(),
                              min: 80,
                              max: 130,
                              divisions: 10,
                              label: sbrTheme.scaleLabel,
                              onChanged: (v) {
                                if (v.round() != sbrTheme.percent)
                                  save(context, {'textPercent': v.round()});
                              },
                            ),
                            const Row(
                              mainAxisAlignment: MainAxisAlignment.spaceBetween,
                              children: [Text('80%'), Text('130%')],
                            ),
                          ],
                        ],
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ],
    );
  }
}

class _Summary extends StatelessWidget {
  const _Summary(this.colors);
  final ColorScheme colors;
  @override
  Widget build(BuildContext context) => Row(
    key: const ValueKey('theme-summary'),
    children: [
      const SizedBox(width: 10),
      SizedBox(
        width: 91,
        height: 166,
        child: _Phone(colors, key: const ValueKey('theme-phone')),
      ),
      const SizedBox(width: 22),
      Expanded(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              sbrTheme.fontLabel,
              style: TextStyle(
                fontSize: 21,
                fontWeight: FontWeight.w700,
                color: colors.onSurface,
              ),
            ),
            const SizedBox(height: 12),
            Wrap(
              spacing: 6,
              runSpacing: 7,
              children: [
                for (final (icon, label) in [
                  (material.Icons.palette_outlined, sbrTheme.styleLabel),
                  (material.Icons.dock_rounded, sbrTheme.barLabel),
                  (material.Icons.text_fields_rounded, sbrTheme.scaleLabel),
                ])
                  DecoratedBox(
                    decoration: BoxDecoration(
                      color: colors.surfaceBright.withValues(alpha: .84),
                      borderRadius: BorderRadius.circular(32),
                    ),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 11,
                        vertical: 6,
                      ),
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(icon, size: 15, color: colors.primary),
                          const SizedBox(width: 5),
                          Flexible(
                            child: Text(
                              label,
                              style: TextStyle(
                                fontSize: 13,
                                color: colors.onSurface,
                                fontWeight: FontWeight.w500,
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
              ],
            ),
          ],
        ),
      ),
    ],
  );
}

/// A synthetic sketch. It never mirrors the screen or requests user data.
class _Phone extends StatelessWidget {
  const _Phone(this.colors, {super.key});
  final ColorScheme colors;
  @override
  Widget build(BuildContext context) => ExcludeSemantics(
    child: FittedBox(
      child: Container(
        width: 96,
        height: 176,
        decoration: BoxDecoration(
          borderRadius: BorderRadius.circular(20),
          color: colors.onSurface.withValues(alpha: .65),
          boxShadow: const [
            BoxShadow(
              color: Color(0x24000000),
              blurRadius: 12,
              offset: Offset(0, 5),
            ),
          ],
        ),
        padding: const EdgeInsets.all(3),
        child: ClipRRect(
          borderRadius: BorderRadius.circular(17),
          child: DecoratedBox(
            decoration: sbrPageDecoration(colors),
            child: CustomPaint(painter: _Sketch(colors)),
          ),
        ),
      ),
    ),
  );
}

class _Sketch extends CustomPainter {
  const _Sketch(this.c);
  final ColorScheme c;
  @override
  void paint(Canvas canvas, Size size) {
    void pill(
      double x,
      double y,
      double w,
      double h,
      Color color, [
      double radius = 12,
    ]) {
      canvas.drawRRect(
        RRect.fromRectAndRadius(
          Rect.fromLTWH(x, y, w, h),
          Radius.circular(radius),
        ),
        Paint()..color = color,
      );
    }

    final text = c.onSurface.withValues(alpha: .6);
    final faint = c.onSurface.withValues(alpha: .18);
    pill(34, 4, 22, 5, const Color(0xff15171c));
    pill(7, 15, 37, 11, c.surfaceBright);
    pill(12, 19, 23, 3, text);
    pill(64, 15, 19, 11, c.primary);
    pill(73, 16.5, 8, 8, c.onPrimary);
    pill(6, 32, 78, 44, c.surfaceBright);
    pill(12, 40, 18, 6, c.primary);
    pill(12, 53, 42, 3, text);
    pill(12, 61, 54, 3, faint);
    pill(6, 81, 78, 50, c.surfaceBright);
    pill(12, 89, 24, 4, text);
    final chart = Path()
      ..moveTo(13, 118)
      ..lineTo(25, 111)
      ..lineTo(36, 114)
      ..lineTo(51, 101)
      ..lineTo(61, 108)
      ..lineTo(76, 98);
    canvas.drawPath(
      chart,
      Paint()
        ..color = c.primary
        ..style = PaintingStyle.stroke
        ..strokeWidth = 2.2
        ..strokeJoin = StrokeJoin.round,
    );
    chart
      ..lineTo(76, 122)
      ..lineTo(13, 122)
      ..close();
    canvas.drawPath(chart, Paint()..color = c.primary.withValues(alpha: .12));
    if (sbrTheme.fixedBar) {
      pill(0, 136, 90, 34, c.surfaceBright, 0);
    } else {
      pill(9, 139, 72, 21, c.surfaceBright);
    }
    pill(14, 143, 20, 13, c.primary.withValues(alpha: .2));
    for (var i = 0; i < 3; i++) {
      pill(21 + i * 21, 146, 7, 7, i == 0 ? c.primary : text);
    }
  }

  @override
  bool shouldRepaint(_Sketch old) => old.c != c;
}

class _RightHalf extends CustomClipper<Rect> {
  const _RightHalf();
  @override
  Rect getClip(Size size) =>
      Rect.fromLTWH(size.width / 2, 0, size.width / 2, size.height);
  @override
  bool shouldReclip(_RightHalf oldClipper) => false;
}

// Theme pickers occupy a full route, including on compact handsets.
Future<T?> _themeRoute<T>(BuildContext context, Widget page) =>
    Navigator.of(context).push<T>(
      PageRouteBuilder<T>(
        pageBuilder: (_, _, _) => SbrGlassContent(child: page),
        transitionDuration: MediaQuery.disableAnimationsOf(context)
            ? Duration.zero
            : SbrTokens.motionFast,
        transitionsBuilder: (_, animation, _, child) =>
            SlideTransition(
              position: animation.drive(
                Tween<Offset>(begin: const Offset(0, .02), end: Offset.zero),
              ),
              child: child,
            ),
      ),
    );

class _ThemeOptions extends StatelessWidget {
  const _ThemeOptions({
    required this.field,
    required this.label,
    required this.value,
    required this.options,
  });
  final String field, label, value;
  final Map<String, String> options;
  @override
  Widget build(BuildContext context) {
    final c = context.colorScheme;
    return EditorFullScreenPage(
      title: label,
      child: SbrGroupCard(
        rows: [
          for (final entry in options.entries)
            SbrPressRow(
              onTap: () => Navigator.pop(context, entry.key),
              child: Semantics(
                selected: entry.key == value,
                button: true,
                child: Padding(
                  key: ValueKey('pick-$field-${entry.key}'),
                  padding: const EdgeInsets.symmetric(
                    horizontal: 20,
                    vertical: 18,
                  ),
                  child: Row(
                    children: [
                      Expanded(
                        child: Text(
                          field == 'font'
                              ? '${entry.value}  Aa 123'
                              : entry.value,
                          style: TextStyle(
                            fontFamily: field == 'font'
                                ? themeFamily(entry.key)
                                : null,
                            color: entry.key == value ? c.primary : c.onSurface,
                            fontSize: 16,
                          ),
                        ),
                      ),
                      if (entry.key == value)
                        Icon(
                          material.Icons.check_rounded,
                          size: 21,
                          color: c.primary,
                        ),
                    ],
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }
}
