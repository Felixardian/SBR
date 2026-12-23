# Flutter / prism_ui migration

This module is the Flutter UI migration target for SBR. The migration branch replaces Compose presentation in complete functional domains while retaining Kotlin as the Android host and keeping the existing Rust/JNI business layer authoritative.

## Configuration domain

- **Profiles:** list and selection, create, file import through the Android-owned OpenDocument launcher, URL and Flutter-owned camera/QR import, rename, copy, delete, remote update, general visual settings, guarded raw JSON editing, and QR node-link preview/import.
- **Providers:** native provider snapshot and runtime metadata; remote subscription import; remote subscription import/edit, local provider create/edit, inline/unknown types kept schema-safe and editable only for group membership; groups and advanced options; node listing; manual update and deletion.
- **Rule Sets:** route.rule_set list, add/edit complete JSON objects, delete, reorder, and native remote update tasks.
- Provider subscription identity, legacy migration, same-URL isolation, health-check merge, revision checks, and Rule Set worker/session validation remain implemented in Kotlin.

QR scanning and its camera lifecycle are Flutter-owned through `mobile_scanner`. The versioned Host Bridge retains profile/subscription import and uses the existing Libbox node parser and node-merge operation for QR node links; imported nodes are previewed before a revision-checked write.

## Architecture

Flutter UI -> versioned MethodChannel / EventChannel -> Kotlin Android Host -> existing profile managers / dashboard / Rule Set JNI worker -> Rust Core.

Flutter does not call Rust, JNI, service lifecycle, VPN/TUN, Android permissions, or ActivityResult APIs directly. Kotlin remains the owner of Android lifecycle, file-picker ActivityResult, and platform operations. Profile document writes use revision checks; provider and Rule Set operations delegate to existing native business logic.

## Validation

```sh
cd ui/flutter_module
flutter pub get
flutter analyze --fatal-infos
flutter test
```

The GitHub Actions migration workflow additionally builds the isolated Android add-to-app host, compiles the SBR host, and runs Kotlin unit tests.

## Migration boundary

This branch is not yet the final single-UI state. Compose remains available as a fallback for platform-owned flows and capabilities that have not reached Flutter parity. The migration is complete only after all four functional domains have parity evidence and the remaining Compose presentation can be removed without deleting Android host, service, permission, storage, or core functionality.
