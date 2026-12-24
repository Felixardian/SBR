package io.nekohasekai.sfa.flutter.ipc

import android.content.Intent

/** Single-process replacement: intents pass through directly, no marshalling. */
internal object IpcPayload {
    fun sanitizeIntent(source: Intent): Intent = Intent(source)
    fun marshalIntent(intent: Intent): Any = sanitizeIntent(intent)
}
