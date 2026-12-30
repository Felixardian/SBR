part of 'main.dart';

class _ColorEditor extends StatefulWidget {
  const _ColorEditor();
  @override
  State<_ColorEditor> createState() => _ColorEditorState();
}

class _ColorEditorState extends State<_ColorEditor> {
  late int rgb = sbrTheme.customColor;
  String get hex => rgb.toRadixString(16).padLeft(6, '0').toUpperCase();
  late final field = TextEditingController(text: hex);
  bool valid = true;

  @override
  void dispose() {
    field.dispose();
    super.dispose();
  }

  void adjust(int shift, double value) => setState(() {
    rgb = (rgb & ~(255 << shift)) | (value.round() << shift);
    valid = true;
    field.value = TextEditingValue(
      text: hex,
      selection: const TextSelection.collapsed(offset: 6),
    );
  });

  @override
  Widget build(BuildContext context) {
    final c = context.colorScheme;
    final color = Color(0xff000000 | rgb);
    return EditorFullScreenPage(
      title: '自定义颜色',
      actions: [
        material.FilledButton(
          key: const ValueKey('use-color'),
          onPressed: valid ? () => Navigator.pop(context, rgb) : null,
          child: const Text('应用颜色'),
        ),
      ],
      child: SbrCard(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Container(
              height: 100,
              alignment: Alignment.center,
              decoration: BoxDecoration(
                color: color,
                borderRadius: BorderRadius.circular(18),
                border: Border.all(color: c.outlineVariant),
              ),
              child: Text(
                '#$hex',
                style: TextStyle(
                  fontSize: 21,
                  fontWeight: FontWeight.bold,
                  color: color.computeLuminance() > .18
                      ? material.Colors.black
                      : material.Colors.white,
                ),
              ),
            ),
            const SizedBox(height: 18),
            material.TextField(
              key: const ValueKey('rgb'),
              controller: field,
              autocorrect: false,
              enableSuggestions: false,
              textCapitalization: TextCapitalization.characters,
              decoration: material.InputDecoration(
                labelText: '十六进制颜色',
                prefixText: '# ',
                errorText: valid ? null : '请输入六位十六进制数',
              ),
              onChanged: (text) => setState(() {
                final digits = text.trim().replaceFirst(RegExp(r'^#'), '');
                valid = RegExp(r'^[0-9a-fA-F]{6}$').hasMatch(digits);
                if (valid) rgb = int.parse(digits, radix: 16);
              }),
            ),
            const SizedBox(height: 12),
            for (final (shift, label) in [(16, '红'), (8, '绿'), (0, '蓝')])
              Row(
                children: [
                  Text(label),
                  const SizedBox(width: 14),
                  Expanded(
                    child: Slider(
                      min: 0,
                      max: 255,
                      divisions: 255,
                      value: ((rgb >> shift) & 255).toDouble(),
                      onChanged: (v) => adjust(shift, v),
                    ),
                  ),
                  SizedBox(
                    width: 56,
                    child: Text(
                      '${(rgb >> shift) & 255}',
                      textAlign: TextAlign.end,
                    ),
                  ),
                ],
              ),
          ],
        ),
      ),
    );
  }
}
