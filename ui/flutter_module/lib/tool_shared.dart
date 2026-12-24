import 'package:flutter/widgets.dart';
// ignore: deprecated_member_use
import 'package:flutter/material.dart' as material;

class ToolPageScaffold extends StatelessWidget {
  const ToolPageScaffold({
    super.key,
    required this.title,
    required this.onBack,
    required this.onRefresh,
    required this.loading,
    required this.busy,
    required this.error,
    required this.children,
  });

  final String title;
  final VoidCallback onBack;
  final VoidCallback onRefresh;
  final bool loading;
  final bool busy;
  final String? error;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) => material.Scaffold(
        appBar: material.AppBar(
          title: Text(title),
          leading: material.IconButton(
            tooltip: '返回更多功能',
            onPressed: onBack,
            icon: const material.Icon(material.Icons.arrow_back),
          ),
          actions: [
            material.IconButton(
              tooltip: '刷新',
              onPressed: loading || busy ? null : onRefresh,
              icon: const material.Icon(material.Icons.refresh),
            ),
          ],
        ),
        body: loading
            ? const Center(child: material.CircularProgressIndicator())
            : material.ListView(
                padding: const EdgeInsets.fromLTRB(16, 12, 16, 28),
                children: [
                  if (error != null) ToolErrorPanel(message: error!),
                  ...children,
                ],
              ),
      );
}

class ToolErrorPanel extends StatelessWidget {
  const ToolErrorPanel({super.key, required this.message});
  final String message;

  @override
  Widget build(BuildContext context) => material.Card(
        child: Padding(
          padding: const EdgeInsets.all(14),
          child: Text(
            message,
            style: TextStyle(color: material.Theme.of(context).colorScheme.error),
          ),
        ),
      );
}

class ToolSection extends StatelessWidget {
  const ToolSection({super.key, required this.title, required this.children});
  final String title;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) => Padding(
        padding: const EdgeInsets.only(bottom: 16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Padding(
              padding: const EdgeInsets.only(left: 4, bottom: 8),
              child: Text(
                title,
                style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600),
              ),
            ),
            material.Card(child: Column(children: children)),
          ],
        ),
      );
}

void showToolMessage(BuildContext context, String message) {
  material.ScaffoldMessenger.of(context).showSnackBar(
    material.SnackBar(content: Text(message)),
  );
}
