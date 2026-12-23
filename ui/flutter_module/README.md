# Flutter UI preview

This module is the first incremental `prism_ui` page in SBR. It is mounted as an optional, read-only Compose destination; the existing Compose application remains the production host and fallback.

## Scope

- Pinned `prism_ui` 0.1.3.
- Uses a restrained blue accent, soft surfaces and grouped rows.
- Reads the real runtime status, selected profile, proxy-group snapshot and persisted traffic totals through the versioned native bridge.
- Has no write capabilities: service controls, profile selection, proxy-group selection and all configuration editing remain in Compose.
- Shows an unavailable/retry state when the native host channel is absent; it never substitutes demo runtime state.

## Run

```sh
cd ui/flutter_module
flutter pub get --enforce-lockfile
flutter analyze --fatal-infos
flutter test
```

## Android host integration

The Tools page exposes **Prism UI preview**. Opening it lazily creates an Activity-owned `FlutterEngine` and attaches a `FlutterView` to the Compose destination. The existing `MainActivity` continues to own `BoxHost`, permission/activity-result launchers, external intents and the Android service lifecycle.

The native bridge is deliberately read-only and versioned:

- MethodChannel `sbr/host.v1`: `capabilities.get`, `home.snapshot`, `profiles.snapshot` and `traffic.snapshot` (today/week/month).
- EventChannel `sbr/events.v1`: runtime status and proxy-group snapshots.
- Profile reads use the side-effect-free `BoxProfiles.snapshot()`; opening this page does not create a default profile or repair the selected profile.
- Traffic reads query the existing `traffic.db` on an IO dispatcher and return aggregate totals only. If the database does not exist, the bridge reports unavailable instead of creating an empty database. No recorder or connection subscription is started by the preview.
- The Flutter route shares the existing `GroupsViewModel` and `BoxHost` rather than creating another service binding.

The engine and bridge collectors are released when the preview route leaves composition or the Activity is destroyed. Activity resume/pause/stop and window-focus changes are forwarded to the engine lifecycle channel. This is an incremental read-only integration, not a replacement of the Compose host.

## Frozen boundaries

No Flutter code calls the Rust Core, FFI Hub or service-control APIs directly. No write channel is registered. VPN/TUN behavior, Android service startup/shutdown, permission handling, profile editing and every existing Compose route remain owned by the native application. Do not migrate write-capable pages until their read/write parity and failure semantics have dedicated tests.


### Inbound editor

The Prism preview includes an inbound list editor with add, edit, and delete operations. It edits each inbound as a complete JSON object so protocol-specific and unknown nested fields remain intact. Saves use the existing profile revision check and reload the document after mutation. The native Compose inbound form remains available for type-specific field guidance and advanced editing until field-level parity is complete.


### Route rules editor

The Prism preview exposes a route-rules editor for the selected profile. It supports adding, editing the complete rule JSON, deleting, and reordering entries. Saves validate `route.rules`, use the existing profile revision guard, and replace only that array while retaining other root/route fields, unknown rule keys, and non-object array entries. This is a JSON editor, not parity with the native visual condition editor; disable/undo and advanced visual editing remain in the native Compose page.

Route-rules UI implementation is tracked in the migration branch; CI validates Dart analysis, widget tests, Android embedding, and the host Kotlin test suite.

The route-rules editor integration fix preserves the existing inbound editor source and uses Prism-compatible layout parameters.
