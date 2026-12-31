package com.sbr.nativeapp

import android.content.Context
import android.os.ParcelFileDescriptor
import com.sbr.box.core.SingBoxNative as Native
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.URI
import java.net.URL
import java.net.URLDecoder

internal fun httpsUrl(text: String): URL {
    require(text.length in 1..8192 && '\\' !in text && text.none { it.isISOControl() || it.isWhitespace() })
    val uri = URI(text)
    require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null)
    require(uri.port == -1 || uri.port in 1..65535)
    return uri.toURL()
}

// Return null for local payloads. Never follow another URL inside a download.
internal fun subscriptionAddress(raw: String): URL? {
    val value = raw.trim()
    if (value.startsWith("https://", true)) return httpsUrl(value.substringBefore('#'))
    require(!value.startsWith("http://", true))
    val prefix = value.substringBefore('?').lowercase()
    if (prefix !in setOf("sing-box://import-remote-profile", "clash://install-config",
            "clashmeta://install-config", "stash://install-config")) return null
    val url = URI(value).rawQuery.split('&').single { it.startsWith("url=") }
    return httpsUrl(URLDecoder.decode(url.drop(4), "UTF-8").substringBefore('#'))
}

internal class PreparedImport(val json: String, val added: Int, val skipped: Int, val target: Profile?) {
    val isConfig get() = added < 0
}

// Only in :core. The native parser handles protocol links, base64 subscriptions,
// endpoint vs outbound placement, duplicate names and detour rewrites.
internal fun parseSubscription(text: String, original: String?): Triple<String, Int, Int> {
    val parsed = JSONObject(Native.nativeUiParseNodes(text))
    val nodes = parsed.getJSONArray("nodes")
    require(nodes.length() > 0)
    val base = original ?: """{"outbounds":[{"type":"selector","tag":"proxy","outbounds":[]}],"route":{"final":"proxy"}}"""
    val result = JSONObject(Native.nativeUiAddConfigNodes(base, nodes.toString(), false))
    val added = result.getInt("added")
    require(added > 0)
    // Remove only the kernel's local-ownership comment. Profiles stay strict JSON.
    val encoded = result.getString("config")
    val raw = if (encoded.startsWith("// sbr-local-nodes: ")) encoded.substringAfter('\n') else encoded
    val root = strictObject(raw)
    // The core normally attaches new members to every group. On append, keep
    // the user's group definitions (including automatic routing) untouched.
    if (original != null) {
        val old = JSONObject(original).optJSONArray("outbounds")
        val next = root.optJSONArray("outbounds")
        if (old != null && next != null) {
            for (i in 0 until old.length()) next.put(i, old.get(i))
        }
    }
    return Triple(root.toString(), added, result.optInt("skipped") + (parsed.optJSONArray("skipped")?.length() ?: 0))
}

// Unlink before writing any bytes. Binder gets two file descriptors, never a
// subscription in a Bundle, file name or a multi-megabyte String transaction.
internal fun prepareImport(context: Context, core: ICore, raw: String, target: Profile?): PreparedImport {
    val text = raw.removePrefix("\uFEFF").trim()
    val bytes = text.toByteArray()
    require(bytes.size in 1..Config.LIMIT)
    if (text.startsWith('{')) {
        val obj = strictObject(text)
        if (obj.has("outbounds") || obj.has("endpoints")) {
            if (target == null) {
                Config.runtime(text, null)
                return PreparedImport(text, -1, 0, null)
            }
        }
    }
    val scratch = File.createTempFile("scan", null, context.cacheDir)
    RandomAccessFile(scratch, "rw").use { file ->
        check(scratch.delete())
        file.write(bytes)
        file.seek(0)
        val result = ParcelFileDescriptor.dup(file.fd).use { input ->
            ParcelFileDescriptor.dup(file.fd).use { output ->
                core.parseNodes(input, output, target?.id.orEmpty())
            }
        }
        require(result.size == 3 && result[0] in 1..Config.LIMIT)
        file.seek(bytes.size.toLong())
        val body = ByteArray(result[0])
        file.readFully(body)
        return PreparedImport(body.decodeToString(throwOnInvalidSequence = true), result[1], result[2], target)
    }
}
