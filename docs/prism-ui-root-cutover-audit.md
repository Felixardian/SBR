# Prism UI root cutover audit

Date: 2026-12-24
Branch: `ui/prism-ui-migration`
Audited HEAD: `32714742c9d37f0b81bc7c07e456bc18f3887f41`

## Current state

The Flutter application is still mounted as the `Dest.PrismPreview` Compose destination. `MainActivity` remains the launcher host and calls `setContent { ... App(host, externalIntents) }`. The preview route creates a FlutterEngine lazily, attaches a FlutterView, creates `FlutterReadOnlyBridge`, and destroys the engine when the route is left.

The latest CI run for the audited HEAD is green:
- Flutter validation: success
- Android validation: success
- Workflow run: https://github.com/Felixardian/SBR/actions/runs/51420707212

## Route parity snapshot

| Existing Compose destination / capability | Flutter implementation | Cutover status |
|---|---|---|
| Home, service start/stop, traffic | Flutter home and traffic views via Host Bridge | Migrated; verify lifecycle under root |
| Profiles and profile editing | Flutter profile list/editor/import flows | Migrated; verify every external entry point |
| Proxy groups and selection | Flutter proxy groups | Migrated; verify GroupViewModel event lifecycle |
| DNS, DNS rules, inbounds, route rules, general config | Flutter editors | Migrated |
| Providers, rule sets, local nodes, strategy groups | Flutter management pages | Migrated |
| Connections and logs | Flutter pages with start/stop subscriptions | Migrated; verify cleanup on Activity recreation |
| Theme and system settings | Flutter settings pages + native persistence | Migrated |
| Backup/restore, remote, diagnostics, Tailscale, WARP, about | Flutter LegacyToolPage routes backed by Host Bridge | Migrated; verify Android picker/activity handoffs |
| QR scan and node import | Flutter scanner and import confirmation | Migrated; verify camera permission and lifecycle |
| Android share sheet / ACTION_VIEW / file/content deep links | MainActivity currently forwards to `externalIntents`, consumed by Compose `App` | **Blocker: Flutter root has no equivalent event consumer** |
| Root-level Android back | Flutter currently invokes `sbr/navigation.backAtRoot`; preview Compose handler pops the preview destination | **Blocker: root host behavior must be explicitly defined and tested** |

## Required work before replacing Compose root

1. **External intent handoff**
   - Move the existing `externalIntents` flow consumer semantics into a versioned Host Bridge event/API.
   - Preserve ACTION_SEND, ACTION_SEND_MULTIPLE, ACTION_VIEW, text payloads, ClipData, URI read grants, and content/file URI reads.
   - Preserve one-time consumption across Activity recreation and `onNewIntent`.
   - Keep the ActivityResult/ContentResolver work in Android; do not pass untrusted content URIs directly to Dart without a bounded native read contract.

2. **Host lifecycle ownership**
   - Make FlutterEngine creation and ownership explicit at the Activity/root level.
   - Keep BoxHost, permission launchers, VPN authorization, SAF pickers, and service lifecycle owned by MainActivity.
   - Forward resumed/inactive/paused/detached and window-focus transitions exactly once.
   - Verify configuration changes and Activity recreation do not duplicate engines, listeners, or pending ActivityResult requests.

3. **Groups ViewModel ownership**
   - The current bridge is constructed with the Compose-owned `GroupsViewModel`.
   - Move creation/update ownership to the host layer or replace it with an equivalent bridge-owned observable API.
   - Preserve service-status updates and proxy-group selection/test behavior.

4. **Back navigation**
   - Remove the preview-only `backAtRoot` assumption.
   - Define root behavior (finish Activity / system back) and ensure nested Flutter routes, dialogs, editors, scanner, and More subpages unwind before root exit.
   - Cover Android system back, gesture back, and toolbar back in tests.

5. **Parity and regression validation**
   - Add tests for external intent delivery and duplicate suppression.
   - Add host tests for ActivityResult cancellation, process recreation, engine attach/detach, and root back.
   - Run Flutter analyze/tests, Android host build/tests, and existing app launch/instrumentation tests.
   - Only after all gates pass should `Dest.PrismPreview`, preview-only engine teardown, and Compose UI navigation be retired.

## Cutover decision

**Do not replace the Compose root in this commit.** The route surface is largely migrated, but the external-intent path and preview-specific root/back ownership are real integration gaps. The next implementation unit should be the Activity-owned Flutter root host plus the external-intent bridge, followed by lifecycle/back regression tests. Compose should remain as a rollback path until that validation is green.
