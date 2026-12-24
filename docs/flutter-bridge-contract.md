# Flutter host bridge contract (v1 proposal)

Status: design only. No MethodChannel/EventChannel is implemented yet.

## Non-negotiable ownership boundaries

- `MainActivity` remains the Android entry point and `ComponentActivity`. Do not replace it with `FlutterActivity`.
- `BoxHost` remains the native UI host and lifecycle owner. Its source comment is explicit: native state and transactions belong to the service process, never to the Flutter PID.
- The Rust Hub, FFI, `BoxService`, VPN/TUN, Android permission launchers, ActivityResult callbacks, deep links, file/share intent handling and service lifecycle remain Kotlin/native-owned.
- Flutter must not create another `BoxHost`, `ServiceConnection`, `CommandClient`, service binding or VPN permission flow.
- The first bridge surface is read-only. No start/stop, profile mutation, group selection, configuration writes, permission prompts or external activity launches are exposed in v1.

## Existing sources of truth

### Runtime status

`BoxHost.serviceStatus` is a `MutableStateFlow<Status>`. The current status enum is exactly:

- `Stopped`
- `Starting`
- `Started`
- `Stopping`

The Flutter bridge must observe this existing flow. It must not infer status from a button tap, a cached Dart boolean or the presence of a Flutter route.

### Profiles

`BoxProfiles.get(id)`, `read(id)`, `config(id)` and `stats(id)` read the existing Room/file-backed profile state. `Profile.toWire()` currently carries:

- `id`, `name`, `remote`, `default`, `url`
- `updatedAt`, `autoUpdate`, `interval`
- `subscriptions`

Important read/write boundary findings:

- `BoxProfiles.list()` calls `ensureDefault()` before returning rows. `ensureDefault()` may create a default profile or update its display name. Therefore `list()` is not a side-effect-free read API and must not be called by a supposedly read-only bridge snapshot.
- The existing Compose `App.reload()` is also not a read-only projection: it calls `profilesApi.ensureDefault()` and, if the selected profile no longer exists, chooses the first profile and persists the new selection with `Settings.saveProfileSelection()`. Do not reuse `reload()` as the Flutter snapshot implementation.
- Add a separate side-effect-free snapshot method based on `ProfileManager.list()` and the current `Settings.selectedProfile`. If the selected ID is missing, report that mismatch in the snapshot; do not silently create, rename, select or repair a profile from the read-only bridge.

Preserve the existing `list()` and Compose reload behavior for their current callers until those callers are separately audited.

### Outbound groups

The existing `GroupsViewModel` owns a `CommandClient.ConnectionType.Groups` subscription and publishes `GroupsUiState`. A group is represented by:

- group: `tag`, `type`, `displayType`, `selectable`, `selected`, `isExpand`, `items`
- item: `tag`, `type`, `displayType`, `urlTestTime`, `urlTestDelay`

Do not create a second Groups `CommandClient` for Flutter. Reuse the same state owner/subscription that feeds Compose, or move the state to a shared native owner without changing its connect/disconnect semantics.

The current `GroupsViewModel` only connects while the app is foreground and either the local service is `Started` or a remote session is connected. It clears groups when the service stops, but preserves the last local snapshot when the UI is backgrounded while the service remains started. These are observable behaviors that the Flutter bridge must retain.

## Proposed channel envelope

Use versioned names to make future migration additive:

- MethodChannel: `sbr/host.v1`
- EventChannel: `sbr/events.v1`
- Every response/event includes `schemaVersion: 1`.
- Event envelopes include a monotonically increasing `sequence` so the client can discard stale deliveries after route/engine recreation.
- All payloads are explicit wire maps; do not expose Room entities, Libbox objects, Android `Intent` objects, or raw service binders to Dart.

### Read-only methods in v1

| Method | Purpose | Source |
|---|---|---|
| `capabilities.get` | Protocol version and supported read capabilities | Native bridge |
| `home.snapshot` | Atomic initial Home snapshot | Existing status, profile and groups state |
| `profiles.snapshot` | Side-effect-free profile list for display | New read-only projection over `ProfileManager.list()` |

No write methods are part of this version.

### Events in v1

| Event | Payload | Source |
|---|---|---|
| `runtime.status` | `status` enum string | `BoxHost.serviceStatus` |
| `groups.snapshot` | list of group/item wire maps plus loading flag | Existing `GroupsViewModel` state |
| `profile.selection` | selected profile ID and display metadata | Existing Settings/ProfileManager state |

Do not add traffic, connection, log or provider events until the corresponding existing native state owner and update cadence have been traced. Do not invent counters or poll the Rust Hub from Dart.

## Snapshot/event ordering

1. The native side attaches to the existing state owners before returning the initial snapshot.
2. The snapshot includes the current event sequence.
3. Subsequent events carry larger sequence values.
4. Dart ignores duplicate or older sequence values.
5. On engine/route recreation, Dart requests a fresh snapshot; native subscriptions are not duplicated.

This avoids the race where status or groups change between a snapshot request and event subscription.

## Activity and lifecycle rules

- Keep ActivityResult launchers registered on `MainActivity`; Flutter must call through the same host callback only after a later write-capability review.
- Keep `BoxHost.updateForeground(true/false)` driven by Activity `onResume/onPause`. A Flutter page push/pop is not an Android foreground/background transition.
- If a FlutterView is attached, the Activity owns the FlutterEngine and detaches/destroys it according to the chosen route/engine lifecycle. Do not let the engine outlive the Activity while retaining callbacks into it.
- External intents and the existing durable intent queue remain handled by `BoxHost`; the bridge must not create a second import path.

## Required parity tests before Home migration

- Status transitions `Stopped → Starting → Started → Stopping → Stopped` serialize identically to the Compose state.
- Group snapshot and loading behavior match `GroupsViewModel`, including service stop and background disconnect/reconnect.
- Profile snapshot matches the current Room ordering and `Profile.toWire()` fields without creating, renaming or selecting a profile.
- A read-only snapshot does not write profile files, update Room rows, start/stop the service, request permissions or create a second command connection.
- Engine recreation produces one live event subscription and no stale Activity callbacks.
- The Compose Home route remains available as fallback until all parity tests pass on device.

## Explicitly deferred

All profile editing/import/update/delete/reorder operations, group selection, node/provider/rule/DNS/inbound editing, VPN start/stop, permissions, logs, traffic, connections, backup/restore, QR and platform integrations remain on the existing Compose/Kotlin paths until their individual read/write contracts and negative tests are audited.
