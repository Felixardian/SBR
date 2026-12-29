# Prism UI 0.1.3 in SBR
Pinned from the existing pub.dev dependency. Upstream repository and version are in pubspec.yaml.
Original archive SHA-256 is 160540501b25d6c1d8e06d8f0e67d964f649fa5ee09ca55f31b6a988ee9a0b69.
License and upstream documentation are included. This snapshot includes the library and shader sources used to build the app.

SBR modified lib/liquid_glass.dart and lib/liquid_glass_capture.dart on 2026-12-30 to allow the standard paint shader on the selected Android Skia launch. The opt-in defaults to false. The shader, uniforms, group sampling and fallback paths are unchanged. When upgrading, recheck the original guard, render each pane and measure again before carrying this delta forward.

SBR also removed two spaces from an empty line in lib/generated/models.freezed.dart on 2026-12-30.
