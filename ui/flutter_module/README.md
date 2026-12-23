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
flutter pub get --enforce-lockfile
flutter analyze --fatal-infos
flutter test
```

## Integration status

The Flutter module is now included as a Gradle source subproject (`:flutter`) and the Android app has a build dependency on it. This is build-time integration only: `MainActivity` still launches Compose, no `FlutterEngine` or `FlutterView` is attached to the production activity, and no MethodChannel/EventChannel is connected to `BoxHost` or the Rust Hub.

All current Compose routes, VPN/TUN services, Android service lifecycle and FFI behavior remain untouched. Do not treat the demo switch or placeholder traffic values as real runtime state.

The isolated Kotlin host and a temporary add-to-app build of the real SBR host have passed CI. The permanent Gradle wiring is now under CI verification. The next UI step is a versioned, read-only BoxHost bridge with parity checks against the existing Compose home screen before migrating any write-capable page.
