# Flutter UI preview

This directory is an isolated proof of concept for the `prism_ui` design system.

## Scope

- Pinned `prism_ui` 0.1.3.
- Demonstrates the intended quiet iOS-style visual language: restrained blue accent, soft surfaces, grouped rows and light/dark-aware theme primitives.
- Includes a widget test for the preview's local switch state.
- Explicitly uses demo-only values. It does not call `BoxHost`, `BoxProfiles`, `BoxNodeSubscriptions`, `SingBoxNative`, the Rust Hub, or Android platform services.

## Run

```sh
cd ui/flutter_module
flutter pub get
flutter analyze --fatal-infos
flutter test
```

## Integration status

This is not yet attached to the Android app. Compose remains the only production UI and all current Android routes remain unchanged. Do not treat the demo switch or placeholder traffic values as real runtime state.

The next integration gate is a pinned Flutter add-to-app toolchain and CI build against the Android host. Only after that should a narrow, read-only BoxHost bridge be introduced and compared with the existing Compose home screen.
