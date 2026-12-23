# Prism UI Migration — Functional Baseline

Status: audit baseline (read-only inventory; no production code changed)

Target branch: `ui/prism-ui-migration`  
Baseline branch: `rust-core`  
Baseline commit: `43f7155a403f90dc150c96911e661c0e9d76efd5`

## 1. Migration contract

This branch may replace the presentation layer (navigation, widgets, layout, animation, theme and form implementation) with Flutter + `prism_ui`.

It must not remove, silently weaken, or change the observable behavior of existing user-facing read/write operations. A feature is not considered migrated merely because its data can be displayed: its create/edit/delete/import/export/apply/refresh/test actions and their error states must also work.

The existing Compose implementation remains the behavioral reference until each corresponding Flutter flow passes parity checks. Do not delete or disable Compose routes as part of the initial migration.

## 2. Hard boundaries

| Area | Rule |
|---|---|
| Rust core | No changes in this UI migration. No protocol, DNS, route, inbound/outbound, runtime or config semantic changes. |
| FFI Hub | Preserve JSON-RPC method names, params, result shapes, event names, cancellation/timeout behavior and session lifecycle. |
| Config storage | Preserve config schema, unknown-field preservation, revision checks, validation, atomic writes and profile identity semantics. |
| Android service | Keep service process/lifecycle, VPN and proxy service behavior, notification/foreground-service handling and restart/apply sequencing. |
| Platform adapter | Keep Kotlin ownership of Android permissions, VPN/TUN descriptor creation, Shizuku/root, document/clipboard/intent, camera and system integration. |
| Persistence | Preserve Room/DataStore/SharedPreferences and existing on-disk formats. |
| Compatibility | Preserve deep links, share/import intents, file associations, shortcuts, widgets, quick settings tile, boot receiver and working-directory provider. |

## 3. Existing presentation surface

### App shell and navigation

- MainActivity / App shell; explicit full-screen destination stack and one-level back behavior.
- Bottom navigation: Home, Proxies, Tools.
- Theme and appearance settings, liquid/floating/edge bottom-bar styles, light/dark presentation.
- Global status, snackbar/toast and loading/error feedback.

### Home and runtime

- Service status, start/stop, current profile and selected profile.
- Runtime proxy groups and current selections.
- Traffic summary, logs and connections entry points.
- Profile switching and configuration reload/apply.

### Proxy and configuration editor

- Local nodes: list, search, add, edit, delete, import/paste, QR scan, parse and validate.
- Proxy groups: list and edit, member/reference selection and runtime outbound selection.
- Providers: list, add/edit/delete, import/update, refresh, provider nodes/health information.
- Route rules: list, add/edit/delete, ordering, rule import/preview, enable/disable and remarks.
- Rule sets: list, add/edit/delete, remote refresh/update.
- DNS: server list, add/edit/delete, DNS rules and their editing.
- Inbounds: list, add/edit/delete and protocol-specific fields/users/TLS/transport.
- General options and structured JSON editor.
- Tailscale configuration and Warp registration/retry/discard flows.

### Profiles and data movement

- Profile list, select, add local/remote, rename, reorder and delete.
- Remote subscription update/refresh and update status.
- Profile content read/write with expected-revision conflict protection.
- Backup/export and import, file picker and document read/write.
- External URI, share and clipboard intake; intent acknowledgement/recovery.

### Observability and tools

- Traffic statistics, periods and per-app breakdown.
- Live connections, connection close and close-all.
- Logs, filtering and clear logs.
- Diagnostics actions and output.
- Remote control page and settings.
- About page.

### Android-specific user flows

- VPN permission and VPN/TUN lifecycle.
- Proxy service mode and foreground service lifecycle.
- Shizuku permission and root-backed operations.
- CameraX + ML Kit QR scanning.
- Document picker, clipboard, external intents, share sheet and app launch.
- Battery optimization permission.
- Boot/startup, notification, widget, shortcut, quick settings tile and working-directory provider.

This inventory is derived from the current Compose navigation destinations, page/form composables, BoxHost and service adapters, AndroidManifest, and build dependencies. It is a baseline, not a claim that every edge case has already been exhaustively tested.

## 4. Existing data and bridge surfaces to preserve

### Profile/configuration layer

The current Kotlin profile adapter includes (among others):

- `list`, `read`, `config`, `stats`
- `writeContent`, `setNode`, `removeNode`, `setLanProxy`
- `select`, `save`, `savePrepared`
- `prepareUpdate`, `downloadUpdate`, `commitUpdate`, `update`
- `delete`, `rename`, `reorder`, `decode`

Writes use a mutex and expected revision where applicable. Keep conflict detection and stale-edit protection; never convert these into blind last-write-wins UI writes.

### Subscription/provider layer

The current adapter includes:

- list and provider snapshots
- import prepare/download/commit
- update prepare/download/commit
- provider save/delete/update/refresh and health-check paths
- preservation/merge of existing provider metadata and config fields

The Flutter UI must preserve progress, cancellation, retry, stale-revision and failure reporting.

### Runtime FFI surface

The existing Kotlin wrapper exposes operations including:

- service create/start/stop/reload/destroy/status
- select outbound, URL test, Clash mode
- groups, outbounds, providers, rule sets, connections
- refresh provider/rule set, close connection(s), clear logs
- host environment/default interface/working directory/VPN lifecycle
- UI config transforms, node parsing/import/merge, provider transforms and profile decoding
- Warp task lifecycle and adopted FD/TUN handles

Do not invent a second, divergent set of core semantics in Dart. First map the Flutter bridge to the existing Hub contract.

### Existing Hub and Android IPC

- `SingBoxNative` speaks JSON Hub messages through `HubClient`.
- Hub requests are correlated, bounded by timeouts, cancellable and session-aware.
- AIDL UI IPC exists separately from the stable VPN service Binder interface:
  `IBoxUiService`, `IBoxUiSession`, `IBoxUiCallback`.
- `BoxHost` owns native service state and UI requests; document picker, clipboard, permissions, activity launch and Shizuku requests cross this boundary.

The fact that some Kotlin files live under a `flutter` package does not prove a Flutter engine or Dart API is already wired into the app. Verify actual Gradle/plugin/engine integration before choosing the Dart-to-Kotlin transport.

## 5. Platform dependencies observed

The Android app currently enables AIDL and Compose. Dependencies include Compose + Miuix, CameraX, ML Kit barcode scanning, Room, WorkManager, Lifecycle/ViewModel, Shizuku and libsu. The manifest declares VPN/proxy services and multiple Android integration components.

A Flutter migration must retain these capabilities through a tested Kotlin platform adapter or an explicitly verified replacement. Do not move privileged Android operations into Dart.

## 6. Required parity checklist for every migrated flow

For each feature, record old route, old read source, old write/action source, Flutter screen, bridge method, tests and status.

- [ ] Initial read matches the old UI and selected profile.
- [ ] Create/add works, including validation and duplicate handling.
- [ ] Edit preserves fields not represented by the visible form.
- [ ] Delete has the same confirmation and reference-cleanup behavior.
- [ ] Save failure is visible and is never reported as success.
- [ ] Save then re-read returns the committed value.
- [ ] Revision conflicts/stale profile changes are surfaced, not overwritten.
- [ ] Reload/restart/apply has the same semantics and service-state gating.
- [ ] Loading, empty, permission-denied, cancellation and error states are handled.
- [ ] Leaving/re-entering a page does not discard committed data or commit stale drafts.
- [ ] App process recreation/restart preserves durable settings and profiles.
- [ ] Existing Android intents, file import/export and platform flows still work.

## 7. Suggested migration order

1. Verify Flutter engine/Gradle integration and choose one bridge path (AIDL/Platform Channels or a deliberately designed Dart FFI layer). Document thread, lifecycle, serialization and error contracts.
2. Add a read-only bridge contract test against current Kotlin/Hub behavior.
3. Build a small visual proof of concept for Home, Proxies, Node details and Settings without removing Compose.
4. Migrate one read-only page, then one complete read/write vertical slice (for example node add/edit/delete + reload/re-read).
5. Migrate remaining pages by feature domain, retaining Compose fallback until parity is green.
6. Run Android instrumentation and real-device checks for VPN/TUN, QR, file import/export, service start/stop and app process recreation.
7. Remove Compose only in a later, separately reviewed change after all routes and parity checks are complete.

## 8. Current decision

No production Kotlin, Rust, AIDL, manifest or Gradle files are changed by this baseline commit. This commit only records the functional contract and audit map. Flutter/prism_ui dependencies and new UI code should not be added until bridge feasibility, package licensing and the four-page proof of concept have been reviewed.
