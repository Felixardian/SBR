package com.sbr.nativeapp

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import android.util.JsonReader
import android.util.JsonToken
import androidx.core.content.edit
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

class Storage(private val app: Context) {
    private companion object { val writes = Any() }
    private val prefs = app.getSharedPreferences("dashboard", Context.MODE_PRIVATE)
    var selected: String
        get() = prefs.getString("profile", "").orEmpty()
        set(id) { prefs.edit().putString("profile", id).apply() }
    fun mode(id: String) = prefs.getString("mode.$id", null)
    fun setMode(id: String, mode: String) { prefs.edit().putString("mode.$id", mode).apply() }
    var cards: List<Tile>
        get() = storedCards(prefs.getString("order", null))
        set(rows) { prefs.edit().putString("order", rows.joinToString(",") { it.name }).apply() }
    var look: Appearance
        get() {
            // Until the bar styles are saved once under the new scheme,
            // ignore any stored blur/top/bottom value: an old OFF tier
            // must not keep the BoxProxy bars solid (see barStyles).
            val (blur, top, bottom) = barStyles(
                reset = !prefs.contains("bars14"),
                blur = prefs.getBoolean("blur", true),
                top = TopBarStyle.entries.getOrNull(prefs.getInt("topbar",0)) ?: TopBarStyle.GLASS,
                bottom = BottomBarStyle.entries.getOrNull(prefs.getInt("bottombar",0)) ?: BottomBarStyle.LIQUID
            )
            // Theme-page choices persisted under their own keys before
            // they had Appearance fields; keep the same keys/defaults
            // so stored values carry over unchanged.
            return Appearance(Tone.entries.getOrNull(prefs.getInt("tone",0)) ?: Tone.AUTO,
                blur, top, bottom,
                prefs.getInt("accent",0),
                prefs.getBoolean("black", false), prefs.getBoolean("filled", true),
                ColorStyle.entries.getOrNull(prefs.getInt("colorStyle",0)) ?: ColorStyle.VIVID,
                prefs.getBoolean("barFloating", true),
                TabAnimation.entries.getOrNull(prefs.getInt("tabAnimation",0)) ?: TabAnimation.SLIDE,
                prefs.getInt("font",0).coerceIn(0,3),
                prefs.getBoolean("followScale", true),
                prefs.getInt("textPercent",100).coerceIn(80,130),
                prefs.getInt("customColor",0x0066CC) and 0xFFFFFF)
        }
        set(value) {
            prefs.edit().putInt("tone",value.tone.ordinal).putBoolean("blur",value.blur)
                .putInt("topbar",value.topBar.ordinal).putInt("bottombar",value.bottomBar.ordinal)
                .putBoolean("bars14", true)
                .remove("glass")
                .putInt("accent",value.accent).putBoolean("black",value.black).putBoolean("filled",value.filled)
                .putInt("colorStyle",value.colorStyle.ordinal).putBoolean("barFloating",value.barFloating)
                .putInt("tabAnimation",value.tabAnimation.ordinal).putInt("font",value.font)
                .putBoolean("followScale",value.followScale).putInt("textPercent",value.textPercent)
                .putInt("customColor",value.customColor).apply()
        }
    private val folder get() = File(app.noBackupFilesDir, "profiles").apply { mkdirs() }
    private fun file(id: String): File {
        require(UUID.fromString(id).toString() == id)
        return File(folder, "$id.json")
    }
    private fun sidecar(id: String) = AtomicFile(File(file(id).parentFile, "$id.sub"))
    private fun source(id: String) = SubscriptionSource.read(sidecar(id).readFully())

    private fun AtomicFile.writeBytes(bytes: ByteArray) {
        val output = startWrite()
        try { output.write(bytes); finishWrite(output) }
        catch (e: Throwable) { failWrite(output); throw e }
    }

    fun runtime(id: String, mode: String?) = Config.runtime(file(id).readText(), mode)
    fun read(id: String): String = AtomicFile(file(id)).readFully().toString(Charsets.UTF_8)
    fun nodes(id: String) = Config.editorNodes(JSONObject(file(id).readText()))
    fun groups(id: String) = proxyPreview(JSONObject(file(id).readText()))
    fun rename(id: String, name: String) {
        require(file(id).isFile)
        prefs.edit { putString("label.$id", name.trim().take(48)) }
    }

    // Use the same validation IPC for drafts and imports, without sending
    // multi-megabyte documents through Binder or replacing the live file.
    private fun candidate(id: String) = File(file(id).parentFile, "$id.check")
    fun validateRuntime(id: String): String {
        val draft = candidate(id)
        return if (draft.isFile) Config.runtime(draft.readText(), null) else runtime(id, null)
    }

    fun update(id: String, modified: Long, raw: String, check: (String) -> String) {
        val text = raw.removePrefix("\uFEFF")
        val bytes = text.toByteArray()
        require(bytes.size in 1..Config.LIMIT)
        strictObject(text)
        Config.runtime(text, null)
        val target = file(id)
        val ticket = UUID.randomUUID().toString()
        val temp = candidate(ticket)
        try {
            temp.writeBytes(bytes)
            require(check(ticket).isEmpty())
            synchronized(writes) {
                check(target.isFile && target.lastModified() == modified)
                AtomicFile(target).writeBytes(bytes)
            }
        } finally {
            temp.delete()
        }
    }

    fun duplicate(id: String?, label: String, check: (String) -> String) {
        val content = if (id == null) """{"outbounds":[
            {"type":"selector","tag":"proxy","outbounds":["direct"],"default":"direct"},
            {"type":"direct","tag":"direct"},{"type":"block","tag":"block"}
        ],"route":{"final":"proxy"}}""" else file(id).readText()
        store(content, label, check)
    }
    fun all() = folder.listFiles().orEmpty().filter { it.extension == "json" }
        .sortedByDescending { it.lastModified() }.mapNotNull { f ->
            runCatching {
                val id = f.nameWithoutExtension
                Profile(id, prefs.getString("label.$id", null) ?: "本地配置",
                    Config.summarize(JSONObject(read(id))), f.lastModified(),
                    runCatching { source(id).usage }.getOrNull())
            }.getOrNull()
        }

    fun importProfile(uri: Uri, check: (String) -> String): String {
        require(uri.scheme == "content")
        val resolver = app.contentResolver
        val label = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }?.substringBeforeLast('.')?.replace(Regex("[\\p{Cc}\\p{Cf}]"), "")?.take(48)
        return store(requireNotNull(resolver.openInputStream(uri)).use(::readInput), label, check)
    }

    fun importJson(body: String, label: String?, check: (String) -> String): String {
        val raw = body.removePrefix("\uFEFF")
        strictObject(raw)
        return store(raw, label, check)
    }

    private fun fetch(url: java.net.URL): Pair<String, SubscriptionSource> {
        val safe = subscriptionUrl(url.toExternalForm())
        val connection = safe.openConnection() as javax.net.ssl.HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            require(connection.responseCode == 200 && connection.contentLengthLong <= Config.LIMIT)
            val header = connection.getHeaderField("subscription-userinfo")
            val text = connection.inputStream.use { readInput(it, strict = false) }
            return text to SubscriptionSource(safe, Subscription.parse(header))
        } finally { connection.disconnect() }
    }

    fun download(url: java.net.URL, label: String, check: (String) -> String,
                 prepare: (String) -> String = { it }): String {
        val (text, source) = fetch(url)
        return store(prepare(text), label, check, source)
    }

    fun refresh(profile: Profile, check: (String) -> String, prepare: (String) -> String = { it }) {
        val id = profile.id
        val previous = source(id)
        require(profile.subscription == previous.usage)
        val (text, next) = fetch(previous.url)
        synchronized(writes) {
            check(file(id).lastModified() == profile.modified && source(id).usage == previous.usage)
            val old = read(id)
            update(id, profile.modified, prepare(text), check)
            try {
                sidecar(id).writeBytes(next.bytes())
            } catch (e: Throwable) {
                AtomicFile(file(id)).writeBytes(old.toByteArray())
                throw e
            }
        }
    }

    private fun readInput(input: java.io.InputStream, strict: Boolean = true): String {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(bytes.size() + n <= Config.LIMIT)
            bytes.write(buffer, 0, n)
        }
        val raw = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray()))
            .toString().removePrefix("\uFEFF")
        if (strict) strictObject(raw)
        return raw
    }

    private fun store(raw: String, label: String?, check: (String) -> String, source: SubscriptionSource? = null): String {
        Config.runtime(raw, null)
        val id = UUID.randomUUID().toString()
        val draft = candidate(id)
        try {
            draft.writeText(raw)
            require(check(id).isEmpty())
            if (source != null) sidecar(id).writeBytes(source.bytes())
            check(draft.renameTo(file(id)))
        } catch (error: Throwable) {
            sidecar(id).delete()
            throw error
        } finally {
            draft.delete()
        }
        prefs.edit().putString("label.$id", label?.takeIf(String::isNotBlank) ?: "本地配置").apply()
        selected = id
        return id
    }
    fun delete(id: String) {
        synchronized(writes) {
            check(file(id).delete())
            sidecar(id).delete()
        }
        prefs.edit().remove("label.$id").remove("mode.$id").apply()
        if (selected == id) selected = all().firstOrNull()?.id.orEmpty()
    }
}

// A stored empty string means the user deleted every card: keep the
// dashboard empty instead of restoring the default set. Only a
// never-saved value (null) or one with no recognised card at all
// falls back to the defaults inside Tile.restore.
internal fun storedCards(raw: String?): List<Tile> =
    if (raw == "") emptyList() else Tile.restore(raw)

// Android JSONObject accepts comments, bare names and trailing content.
// Reject those and duplicate keys before formatting or changing a document.
internal fun strictObject(text: String): JSONObject {
    require(text.toByteArray().size in 1..Config.LIMIT)
    JsonReader(text.reader()).use { reader ->
        reader.isLenient = false
        fun value(depth: Int) {
            require(depth <= 64)
            when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    reader.beginObject()
                    val seen = HashSet<String>()
                    while (reader.hasNext()) {
                        require(seen.add(reader.nextName()))
                        value(depth + 1)
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> {
                    reader.beginArray()
                    while (reader.hasNext()) value(depth + 1)
                    reader.endArray()
                }
                JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
                JsonToken.BOOLEAN -> reader.nextBoolean()
                JsonToken.NULL -> reader.nextNull()
                else -> error("Invalid JSON")
            }
        }
        require(reader.peek() == JsonToken.BEGIN_OBJECT)
        value(0)
        require(reader.peek() == JsonToken.END_DOCUMENT)
    }
    return JSONObject(text)
}
