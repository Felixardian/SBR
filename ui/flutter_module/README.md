# Flutter UI preview

This module is the first incremental `prism_ui` page in SBR. It is mounted as an optional, read-only Compose destination; the existing Compose application remains the production host and fallback.

## Scope

- Pinned `prism_ui` 0.1.3.
- Uses a restrained blue accent, soft surfaces and grouped rows.
- Reads the real runtime status, selected profile, proxy-group snapshot and persisted traffic totals through the versioned native bridge.
- Uses narrow, versioned host operations for profile CRUD, proxy-group selection and guarded profile-document edits; service lifecycle controls remain in Compose.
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

The native bridge is versioned and deliberately narrow:

- MethodChannel `sbr/host.v1`: snapshots, profile operations, proxy-group selection, guarded profile-document writes, DNS server/options mutations and traffic snapshots (today/week/month).
- EventChannel `sbr/events.v1`: runtime status and proxy-group snapshots.
- Profile reads use the side-effect-free `BoxProfiles.snapshot()`; opening this page does not create a default profile or repair the selected profile.
- Traffic reads query the existing `traffic.db` on an IO dispatcher and return aggregate totals only. If the database does not exist, the bridge reports unavailable instead of creating an empty database. No recorder or connection subscription is started by the preview.
- The Flutter route shares the existing `GroupsViewModel` and `BoxHost` rather than creating another service binding.

The engine and bridge collectors are released when the preview route leaves composition or the Activity is destroyed. Activity resume/pause/stop and window-focus changes are forwarded to the engine lifecycle channel. This is an incremental read-only integration, not a replacement of the Compose host.

## Frozen boundaries

No Flutter code calls the Rust Core, FFI Hub or service-control APIs directly. All mutations pass through validated host operations and profile revision guards; Flutter never owns VPN/TUN behavior, Android service startup/shutdown, permission handling or ActivityResult launchers. Native Compose remains the fallback for capabilities that have not reached parity.


### Inbound editor

The Prism preview includes an inbound list editor with add, edit, and delete operations. It edits each inbound as a complete JSON object so protocol-specific and unknown nested fields remain intact. Saves use the existing profile revision check and reload the document after mutation. The native Compose inbound form remains available for type-specific field guidance and advanced editing until field-level parity is complete.


### Route rules editor

The Prism preview exposes a route-rules editor for the selected profile. It supports adding, editing the complete rule JSON, deleting, and reordering entries. Saves validate `route.rules`, use the existing profile revision guard, and replace only that array while retaining other root/route fields, unknown rule keys, and non-object array entries. Route conditions are edited with a nested visual condition tree supporting AND/OR groups and inversion. Unknown fields and non-object array entries are retained. Disable/undo and advanced native-only controls remain in the Compose page.

Route-rules UI implementation is tracked in the migration branch; CI validates Dart analysis, widget tests, Android embedding, and the host Kotlin test suite.

The route-rules editor integration fix preserves the existing inbound editor source and uses Prism-compatible layout parameters.


The route condition tree uses typed controls for common sing-box route matchers and JSON literals for matcher values, preserving unrecognized rule properties rather than dropping them. The native Compose route editor remains the fallback for features outside the Prism editor's declared matcher set.
