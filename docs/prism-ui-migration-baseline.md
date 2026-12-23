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


## 9. Test inventory verified from repository

The current tree contains 18 Kotlin test files (17 Android instrumentation files and one JVM unit-test file), with 68 `@Test` cases observed.

Coverage currently includes:

- Compose navigation/widget behavior: swipe-to-delete, dropdown picker, rule-condition editing and picker flows.
- Config semantics: DNS/route nested-condition round trips, invert/parallel conditions, rule import parsing, revision metadata, JSON formatting.
- Inbound and transport semantics: protocol registry, defaults, protocol-specific users/TLS, unknown-field preservation, type-switch cleanup, validation and inbound-reference rename.
- Provider/node/config transformations: host extraction/application, provider dialer overrides, detour/default semantics and group selection behavior.
- Runtime/UI regressions: startup, service power feedback, QR scanner launch, profile DB thread safety and coroutine cancellation.
- Hub transport: pending waiter completion on close, send-failure reopen/retry, timeout/cancel, reopen after close and invalidation of other waiters.

Important existing tests to carry forward or replace with equivalent Flutter + Android integration coverage:

- `MainActivityLaunchTest`: app reaches RESUMED and survives async initialization.
- `ServicePowerTest`: power action is never silent; permission/error feedback is observable.
- `QrScannerLaunchTest`: scanner route opens safely even without usable camera/ML Kit.
- `ProfileDbThreadTest`: profile create/list/get/update/select/delete are safe when entered from the main thread.
- `SaveCancellationTest`: cancellation is not misreported as a save failure; real failures remain visible.
- `HubClientTest`: Hub session and request lifecycle behavior.

These tests are not proof that every feature has end-to-end coverage. In particular, the inventory does not show a complete automated UI read/write matrix for all profile, provider, rule-set, DNS, inbound and backup flows.

## 10. AIDL UI bridge contract inspected

The actual UI AIDL files are under `app/src/main/aidl/io/nekohasekai/sfa/flutter/ipc/`:

- `IBoxUiService.openSession(IBoxUiCallback)` opens a UI session.
- `IBoxUiSession.submit(channel, ParcelFileDescriptor, requestId)`, `reply`, `replyUi`, and `close` are one-way calls.
- `IBoxUiCallback.onMessage`, `onReply`, `onUiRequest`, and `onClosed(reason, recoverable)` deliver events, replies, platform requests and session closure.

Important correction from repository-wide code search: these three AIDL interfaces are currently only declared as AIDL files. Searches for `IBoxUiService` and `IBoxUiSession` found no Kotlin/Java implementation or call sites; the only hits are the AIDL declarations themselves. The repository also has no `FlutterActivity`, `io.flutter.embedding` reference, Flutter Gradle plugin, or `pubspec.yaml`. Therefore this AIDL is a dormant interface sketch, not a functioning bridge that can be assumed reusable.

The existing `MainActivity` constructs `BoxHost` directly and passes it an Activity-owned `handleRequestUi` callback for permissions and activity results. Any embedded Flutter UI must preserve that ActivityResult ownership and the BoxHost/service lifecycle. A practical first PoC should keep `MainActivity` and `BoxHost` as the Android host, embed a FlutterEngine/view, and expose a narrow, versioned MethodChannel/EventChannel facade to Dart; do not claim that this channel or the dormant AIDL is already implemented.

Before using either transport, specify and test:
- message framing and JSON/schema versioning over the file descriptors;
- ownership/closing rules for every ParcelFileDescriptor;
- request ID uniqueness, pending-request cleanup and timeout/cancel behavior;
- reconnect/recoverable-close semantics and event replay;
- callback threading and marshaling to the Dart main isolate;
- Android Activity attachment for permission, picker, clipboard, camera and intent requests.

Do not add a second independent Hub session from Dart unless a measured design requirement justifies it.

## 11. prism_ui package gate

The package metadata currently identifies `prism_ui` 0.1.3, with Dart SDK minimum 3.10, a Flutter-only widget implementation (no native code), an unverified pub.dev uploader, and GPL-3.0 licensing. The repository's own LICENSE is also GPL-3.0-or-later, but includes an additional restriction on derivative works using the upstream application's name or implying association without consent.

Before adding the dependency:
- review the package's exact tagged source and NOTICE/third-party attribution;
- confirm the project's intended distribution/licensing posture and preserve all upstream notices;
- pin an exact version for the proof of concept rather than accepting an unconstrained future update;
- evaluate API churn and maintenance risk because the package is early-stage and publisher verification is absent.

This is a dependency-adoption gate, not a finding that GPL-3.0 is inherently incompatible with this repository's GPL-3.0 license.


## 12. Android add-to-app build feasibility

Further build-file inspection confirms:

- Host app uses Java 17 bytecode compatibility (CI runs JDK 21).
- Root wrapper is Gradle 9.7.0; Android Gradle Plugin is 9.3.1; Kotlin Gradle Plugin is 2.4.10.
- Existing CI installs Java/Android SDK/NDK and runs Gradle, but does not install Flutter or Dart.
- Existing CI workflow is scoped to pushes on `rust-core`; it will not automatically validate this migration branch.
- ABI splits currently target armeabi-v7a, arm64-v8a and x86_64, matching the architectures documented by Flutter add-to-app.

Flutter's official add-to-app path supports embedding a Flutter module incrementally into an existing Kotlin Android app, either as a source Gradle subproject (requires Flutter SDK in developer and CI environments) or as prebuilt AARs (requires a separately managed Flutter build and artifact publication). The official guide requires Java 17 or later, which the host already satisfies.

The current Flutter 3.50 compatibility guide states minimums of AGP 9.1.1, Gradle 9.3.1, KGP 2.4.10 when applied, and Java 17. AGP 9.3.1 requires Gradle 9.5.0 or later. SBR currently uses AGP 9.3.1, Gradle 9.7.0, KGP 2.4.10 and Java 17, so its declared versions meet the published requirements; the earlier concern that 9.7.0 was outside an explicitly validated range is withdrawn. SBR also already sets `android.newDsl=false` and `android.builtInKotlin=false`, which Flutter 3.50 requires for legacy DSL/KGP compatibility when building directly with Gradle. The host ABI splits (armeabi-v7a, arm64-v8a, x86_64) match Flutter's documented AOT architectures.

This is a compatibility assessment from published requirements, not a successful add-to-app build. The next gate remains an actual source-module host build in CI with Flutter 3.50.1 and the repository's Gradle 9.7.0 / AGP 9.3.1 / KGP 2.4.10 combination, before adding the Flutter module as a dependency of the production app.

For this repository, source-module add-to-app is likely the better development workflow once CI provisions the pinned Flutter SDK. Keep the existing Android Activity as host and use an embedded FlutterEngine/view for incremental route migration. Avoid converting the launcher Activity wholesale to FlutterActivity during the first integration.


## 13. Exact prism_ui 0.1.3 source and license review

The isolated module pins `prism_ui: 0.1.3` exactly (not a caret range). The corresponding upstream release commit was identified from the upstream Git history:

- Repository: `chen08209/prism_ui`
- Release commit: `7831ade349ede896aedb8a5757dc9c3fe88081d5`
- Commit message/date: `chore: release 0.1.3`, 2026-11-19
- The upstream repository currently advances beyond this release; its current main branch reports 0.2.0. Do not use current main as a substitute for the pinned 0.1.3 source.

The exact release commit's `pubspec.yaml` declares Dart `>=3.10.0 <4.0.0` and Flutter `>=3.47.0`. Its runtime dependencies are Flutter, collection, freezed_annotation and path_parsing. It bundles two shader sources (`liquid_glass.frag` and `ink_sparkle.frag`) and declares no Flutter platform plugin/native implementation. The pinned Flutter 3.50.1 CI SDK satisfies the declared minimums.

License and attribution findings from the exact release commit:

- The package declares GPL-3.0 and includes the GPL license text.
- `NOTICE` identifies adapted third-party code: material_color_utilities (Apache-2.0), material_new_shapes (MIT), super_sliver_list (MIT), navigator_resizable (MIT), and Flutter's ink_sparkle shader (BSD-3-Clause).
- Preserve the package's LICENSE, NOTICE, file-level third-party headers and applicable attribution in any redistributed source/binary package.
- GPL-3.0 distribution obligations, including corresponding-source and appropriate legal-notice requirements for a conveyed combined application, must be reflected in the eventual release packaging. This is a compliance checklist, not a legal opinion; confirm the complete app's license notices and source-offer/distribution process before shipping.
- pub.dev identifies the uploader as unverified. This is a provenance/maintenance risk, not proof of malicious code. The exact upstream release commit is independently identifiable, but the pub.dev archive's cryptographic digest has not yet been recorded in this repository.

Reproducibility gap (closed on 2026-12-23): the initial module commit lacked a lockfile. CI resolved the exact dependency graph under Flutter 3.50.1, exported the generated lockfile as artifact `prism-ui-pubspec-lock` (artifact digest `sha256:520fd4be28c84b77abaf65771547a0b5d3e0694f1b85f2a978c005a241ec4048`), and that exact generated `ui/flutter_module/pubspec.lock` was committed. The lock records `prism_ui 0.1.3` archive SHA-256 `160540501b25d6c1d8e06d8f0e67d964f649fa5ee09ca55f31b6a988ee9a0b69` and all transitive versions/hashes. The CI now runs `flutter pub get --enforce-lockfile`, so dependency drift fails the job rather than silently rewriting the lock.

Decision: keep `prism_ui 0.1.3` pinned for the isolated proof of concept; do not upgrade to 0.2.0 or float the dependency during the host-integration gate. The package review does not authorize changing the Android host or replacing any Compose route.


## 14. Flutter Gradle repository policy discovered by the add-to-app smoke build

The first isolated source-module host build reached Flutter's Gradle plugin, then failed because the smoke host used `RepositoriesMode.FAIL_ON_PROJECT_REPOS`. Flutter 3.50.1's `FlutterPlugin.kt` adds the engine Maven repository through `rootProject.allprojects { repositories.maven { ... } }`; this conflicts with the strict host policy even when the Flutter Maven endpoint is also declared in settings.

The official add-to-app setup documents `RepositoriesMode.PREFER_SETTINGS` and explicitly declares `https://storage.googleapis.com/download.flutter.io` in `dependencyResolutionManagement.repositories`. This still keeps dependency resolution centralized in settings; project-level repositories are ignored in favor of the settings repositories. The isolated fixture now follows that documented mode. The production root `settings.gradle.kts` remains unchanged until the fixture build proves the source-module integration.

Validation update (2026-12-23):
- Isolated add-to-app fixture CI run `51306131549` passed. Logs show `:flutter:compileFlutterBuildDebug`, `:app:compileDebugKotlin`, and `:app:assembleDebug` all succeeded with Gradle 9.7.0 / AGP 9.3.1 / KGP 2.4.10.
- Full SBR host probe CI run `51306974557` passed using temporary wiring. Logs show `:flutter:compileFlutterBuildDebug`, `:app:compileOtherDebugKotlin`, and `:app:testOtherDebugUnitTest` succeeded; the restore step then verified no changes remained in the production Gradle files.
- With that real-host evidence, production wiring is now committed: `settings.gradle.kts` changes to `PREFER_SETTINGS`, declares Flutter's engine Maven endpoint in settings, and includes `ui/flutter_module/.android/include_flutter.groovy` (commit `665ca0e`); `app/build.gradle.kts` adds `implementation(project(":flutter"))` (commit `aa4f271`). The Prism UI workflow now compiles the real SBR host and runs its unit tests against this committed wiring. The permanent-wiring CI run is the final check for this stage.

A read-only scan of the current root `build.gradle.kts`, `app/build.gradle.kts`, and `interop-fetch/build.gradle.kts` found no project-level `repositories { }` blocks. Therefore changing the production repository mode to `PREFER_SETTINGS` should not discard an existing project-level repository declaration, but it remains gated on the fixture build result and a full host build.

References:
- Flutter 3.50.1 plugin implementation: `packages/flutter_tools/gradle/src/main/kotlin/FlutterPlugin.kt` in `flutter/flutter`.
- Official add-to-app repository setup: https://docs.flutter.dev/add-to-app/android/project-setup


## 15. Read-only bridge contract and side-effect boundary

The v1 proposal is recorded in `docs/flutter-bridge-contract.md`. It keeps `MainActivity`, `BoxHost`, the existing service process, `GroupsViewModel` and Kotlin ActivityResult handling as the owners of native state and lifecycle. The initial bridge is read-only and uses versioned MethodChannel/EventChannel envelopes.

The boundary audit found that both `BoxProfiles.list()` and the Compose `App.reload()` path can mutate state while appearing to load data: they may create/rename the default profile or repair/persist a missing selected profile. A Flutter snapshot must not call either path. It needs a separate side-effect-free profile projection and must report a missing selected ID without silently repairing it. No bridge implementation or page migration has been committed yet.
