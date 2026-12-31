import 'package:flutter/widgets.dart';

/// Only tab destinations share this transition. The dock and background do
/// not move. Detail routes and card reorder gestures have their own owners.
class PageDeck extends StatefulWidget {
  const PageDeck({
    super.key,
    required this.index,
    required this.fade,
    required this.reduced,
    required this.child,
  });
  final int index;
  final bool fade, reduced;
  final Widget child;
  @override
  State<PageDeck> createState() => _PageDeckState();
}

class _PageDeckState extends State<PageDeck>
    with SingleTickerProviderStateMixin {
  late final AnimationController motion =
      AnimationController(
        vsync: this,
        duration: const Duration(milliseconds: 280),
        value: 1,
      )..addStatusListener((status) {
        if (status == AnimationStatus.completed && previous != null) {
          setState(() => previous = null);
        }
      });
  Widget? previous;
  double direction = 1;

  @override
  void didUpdateWidget(PageDeck old) {
    super.didUpdateWidget(old);
    if (widget.reduced ||
        old.fade != widget.fade ||
        (widget.index == old.index && old.child.key != widget.child.key)) {
      previous = null;
      motion.stop();
    } else if (widget.index != old.index) {
      // An immediate reversal takes the exact same two surfaces back.
      // A third destination never accumulates a stack of outgoing pages.
      final reverse = previous?.key == widget.child.key && previous != null;
      final start = reverse ? 1 - motion.value : 0.0;
      previous = old.child;
      direction = widget.index > old.index ? 1 : -1;
      motion.forward(from: start);
    }
  }

  @override
  void dispose() {
    motion.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final ratio = MediaQuery.devicePixelRatioOf(context);
    return ClipRect(
      child: LayoutBuilder(
        builder: (_, bounds) => AnimatedBuilder(
          animation: motion,
          builder: (_, child) {
            final last = motion.value >= 1 ? null : previous;
            final t = last == null
                ? 1.0
                : Curves.easeInOut.transform(motion.value);
            final width = bounds.maxWidth;
            // Both pages meet on one physical pixel boundary. The second offset
            // is derived from the first, never from a separate animation.
            final seam = (width * t * ratio).round() / ratio;
            Widget page(Widget content, bool incoming) {
              final dx = widget.fade || last == null
                  ? 0.0
                  : direction * ((incoming ? width : 0) - seam);
              // Fade through the page background. Never paint two sets of text
              // in the same pixels, even at half time.
              final opacity = widget.fade
                  ? (incoming ? 2 * t - 1 : 1 - 2 * t).clamp(0.0, 1.0)
                  : 1.0;
              return KeyedSubtree(
                key: ValueKey<Key?>(content.key),
                child: Transform.translate(
                  offset: Offset(dx, 0),
                  child: ClipRect(
                    child: IgnorePointer(
                      ignoring: !incoming,
                      child: ExcludeSemantics(
                        excluding: !incoming,
                        child: TickerMode(
                          enabled: incoming,
                          child: widget.fade
                              ? Opacity(opacity: opacity, child: content)
                              : content,
                        ),
                      ),
                    ),
                  ),
                ),
              );
            }

            return Stack(
              fit: StackFit.expand,
              children: [
                if (last != null) page(last, false),
                page(widget.child, true),
              ],
            );
          },
        ),
      ),
    );
  }
}
