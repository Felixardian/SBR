part of 'main.dart';

class _BottomNavigation extends StatelessWidget {
  const _BottomNavigation({
    required this.destinations,
    required this.selectedIndex,
    required this.onSelected,
  });
  final List<NavigationDockDestination> destinations;
  final int selectedIndex;
  final ValueChanged<int> onSelected;

  @override
  Widget build(BuildContext context) {
    if (SbrLiquid.enabled) {
      return Padding(
        key: sbrTheme.fixedBar ? const ValueKey('fixed-bar') : null,
        padding: sbrTheme.fixedBar
            ? EdgeInsets.zero
            : const EdgeInsets.fromLTRB(16, 0, 16, 8),
        child: lgw.GlassTabBar.bottom(
          quality: SbrLiquid.chrome,
          selectedIndex: selectedIndex,
          onTabSelected: onSelected,
          tabs: [
            for (final item in destinations)
              lgw.GlassTab(
                icon: GlyphIcon(item.glyph, size: 24),
                label: item.label,
              ),
          ],
        ),
      );
    }
    if (!sbrTheme.fixedBar) {
      return SbrGlassControl.dock(
        child: NavigationDock(
          destinations: destinations,
          selectedIndex: selectedIndex,
          onSelected: onSelected,
        ),
      );
    }
    final c = context.colorScheme;
    return DecoratedBox(
      key: const ValueKey('fixed-bar'),
      decoration: BoxDecoration(
        color: c.surfaceBright,
        border: Border(top: BorderSide(color: c.outlineVariant, width: .5)),
      ),
      child: Row(
        children: [
          for (final (i, item) in destinations.indexed)
            Expanded(
              child: Semantics(
                button: true,
                selected: i == selectedIndex,
                child: GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: () => onSelected(i),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(vertical: 8),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Container(
                          width: 54,
                          height: 31,
                          alignment: Alignment.center,
                          decoration: BoxDecoration(
                            color: i == selectedIndex
                                ? c.primary.withValues(alpha: .14)
                                : null,
                            borderRadius: BorderRadius.circular(20),
                          ),
                          child: GlyphIcon(
                            item.glyph,
                            size: 25,
                            fill: i == selectedIndex ? 1 : 0,
                            color: i == selectedIndex
                                ? c.primary
                                : c.onSurfaceVariant,
                          ),
                        ),
                        const SizedBox(height: 3),
                        Text(
                          item.label,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(
                            fontSize: 12,
                            fontWeight: i == selectedIndex
                                ? FontWeight.w600
                                : FontWeight.w400,
                            color: i == selectedIndex
                                ? c.primary
                                : c.onSurfaceVariant,
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }
}
