package io.nekohasekai.sfa.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import android.util.Log
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.Application
import io.nekohasekai.libbox.CoreIpcClient
import io.nekohasekai.sfa.bg.BoxService
import io.nekohasekai.sfa.bg.CoreStateMirror
import io.nekohasekai.sfa.bg.ServiceConnection
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.Profile
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.database.TypedProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.Date

/**
 * Debug-only control channel for the emulator interop harness
 * (scripts/emulator-interop/run.py). It exists so CI can import a
 * complete profile and start/reload/stop the real VPN service
 * without UI automation, while traffic itself is generated from
 * `adb shell` (a different uid, so it really enters the TUN).
 *
 * Actions (adb shell am broadcast -n <pkg>/...EmulatorInteropReceiver):
 *  - INTEROP_APPLY  --es name <label> --es config_b64 <base64 json>
 *      Writes/updates the dedicated "emulator-interop" profile,
 *      selects it in VPN mode, then reloads the running core or
 *      starts the service. Waits for Started/Stopped.
 *  - INTEROP_STOP   stops the service and waits for Stopped.
 *  - INTEROP_STATUS reports status + native version (JNI proof).
 *
 * Every action writes <externalFilesDir>/interop-result.json and
 * logs INTEROP_RESULT, which the host script polls. The result
 * carries a per-call nonce extra so stale files cannot pass.
 */
class EmulatorInteropReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val nonce = intent.getStringExtra("nonce").orEmpty()
        val name = intent.getStringExtra("name").orEmpty()
        scope.launch {
            val result = JSONObject()
                .put("nonce", nonce)
                .put("name", name)
                .put("action", intent.action)
            try {
                // Process separation: service state/kernel live in
                // :core; bind so IPC + the state mirror are live.
                ensureBound(context)
                when (intent.action) {
                    ACTION_APPLY -> apply(context, intent, result)
                    ACTION_STOP -> {
                        BoxService.stop()
                        result.put("status", awaitStatus(Status.Stopped, 90_000).name)
                        result.put("ok", BoxService.currentStatus == Status.Stopped)
                    }
                    ACTION_STATUS -> {
                        result.put("status", BoxService.currentStatus.name)
                        result.put("ok", true)
                        // Raw kernel snapshot (traffic totals,
                        // connections, tun_inbounds) for layer
                        // attribution in the harness log.
                        runCatching {
                            result.put(
                                "native_status",
                                CoreIpcClient.executeObject("snapshotStatus"),
                            )
                        }
                    }
                    else -> {
                        result.put("ok", false)
                        result.put("error", "unknown action ${intent.action}")
                    }
                }
            } catch (error: Throwable) {
                Log.e(TAG, "interop action failed", error)
                result.put("ok", false)
                result.put("error", "${error.javaClass.simpleName}: ${error.message}")
                result.put("status", BoxService.currentStatus.name)
            }
            // Native version doubles as the JNI-load proof: Libbox
            // returns an explicit "unavailable" string instead of
            // throwing when the .so is missing/wrong-ABI.
            result.put("version", runCatching { Libbox.version() }.getOrElse { "error: ${it.message}" })
            result.put("ts", System.currentTimeMillis())
            writeResult(context, result)
            Log.i(TAG, "INTEROP_RESULT $result")
            pending.finish()
        }
    }

    private suspend fun apply(context: Context, intent: Intent, result: JSONObject) {
        val encoded = intent.getStringExtra("config_b64")
            ?: error("missing config_b64 extra")
        val config = String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
        // Validate through the kernel before touching the profile so
        // a bad config fails here, attributed to config/JNI, instead
        // of surfacing as a service-start timeout.
        Libbox.checkConfig(config)

        Settings.dataStore.initialize()
        Application.application.setupLibbox()

        val file = File(context.filesDir, "configs/emulator-interop.json")
        file.parentFile?.mkdirs()
        file.writeText(config)

        val existing = ProfileManager.list().firstOrNull { it.name == PROFILE_NAME }
        val profile = if (existing == null) {
            ProfileManager.create(
                Profile(
                    userOrder = ProfileManager.nextOrder(),
                    name = PROFILE_NAME,
                    typed = TypedProfile().apply {
                        path = file.path
                        type = TypedProfile.Type.Local
                        lastUpdated = Date()
                    },
                ),
            )
        } else {
            existing.typed.path = file.path
            existing.typed.type = TypedProfile.Type.Local
            existing.typed.lastUpdated = Date()
            check(ProfileManager.update(existing) == 1) { "interop profile vanished" }
            existing
        }
        Settings.saveProfileSelection(profile.id, ServiceMode.VPN)
        result.put("profile_id", profile.id)

        val wasStarted = BoxService.currentStatus == Status.Started
        result.put("mode", if (wasStarted) "reload" else "start")
        if (wasStarted) {
            // Same reload path the UI uses after editing a profile:
            // BoxService re-reads the selected profile file and the
            // kernel restarts in place (nativeReload).
            Libbox.newStandaloneCommandClient().serviceReload()
        } else {
            // Wait out a Stopping transition so BoxService.start()
            // is not swallowed by its own status guard.
            awaitStatus(Status.Stopped, 30_000)
            BoxService.start()
        }
        val status = awaitStatus(Status.Started, 90_000)
        result.put("status", status.name)
        result.put("ok", status == Status.Started)
        if (status != Status.Started) {
            result.put("error", "service did not reach Started (now $status)")
        }
    }

    private var connection: ServiceConnection? = null

    private suspend fun ensureBound(context: Context) {
        if (connection == null) {
            connection = ServiceConnection(
                context.applicationContext,
                object : ServiceConnection.Callback {
                    override fun onServiceStatusChanged(status: Status, generation: Long) {}
                },
            ).also { it.connect() }
        }
        val deadline = System.currentTimeMillis() + 15_000
        while (!CoreIpcClient.isBound && System.currentTimeMillis() < deadline) {
            delay(100)
        }
        CoreStateMirror.refreshBlocking()
    }

    private suspend fun awaitStatus(target: Status, timeoutMs: Long): Status {
        val deadline = System.currentTimeMillis() + timeoutMs
        var sawStarting = false
        while (System.currentTimeMillis() < deadline) {
            CoreStateMirror.refreshBlocking()
            val current = BoxService.currentStatus
            if (current == target) return current
            if (current == Status.Starting) sawStarting = true
            // A start that reached Starting and fell back to Stopped
            // will not recover on its own; report early instead of
            // burning the whole timeout per protocol. (BoxService
            // .start() is async, so Stopped before any Starting is
            // just "not launched yet", not a failure.)
            if (target == Status.Started && sawStarting && current == Status.Stopped) {
                return current
            }
            delay(250)
        }
        return BoxService.currentStatus
    }

    private fun writeResult(context: Context, result: JSONObject) {
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            dir.mkdirs()
            // Write-then-rename so the host never reads a torn file.
            val tmp = File(dir, "interop-result.json.tmp")
            tmp.writeText(result.toString())
            tmp.renameTo(File(dir, "interop-result.json"))
        }.onFailure { Log.e(TAG, "unable to write interop result", it) }
    }

    companion object {
        private const val TAG = "EmulatorInterop"
        private const val PROFILE_NAME = "emulator-interop"
        private const val ACTION_APPLY = "com.sbr.box.rusttest.INTEROP_APPLY"
        private const val ACTION_STOP = "com.sbr.box.rusttest.INTEROP_STOP"
        private const val ACTION_STATUS = "com.sbr.box.rusttest.INTEROP_STATUS"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
