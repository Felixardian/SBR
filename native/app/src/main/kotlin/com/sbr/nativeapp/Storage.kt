package com.sbr.nativeapp

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import androidx.core.content.edit
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

class Storage(private val app: Context) {
    private val prefs = app.getSharedPreferences("dashboard", Context.MODE_PRIVATE)
    var selected: String
        get() = prefs.getString("profile", "").orEmpty()
        set(id) { prefs.edit().putString("profile", id).apply() }
    fun mode(id: String) = prefs.getString("mode.$id", null)
    fun setMode(id: String, mode: String) { prefs.edit().putString("mode.$id", mode).apply() }
    var cards: List<Tile>
        get() = Tile.restore(prefs.getString("order", null))
        set(rows) { prefs.edit().putString("order", rows.joinToString(",") { it.name }).apply() }
    var look: Appearance
        get() = Appearance(Tone.entries.getOrNull(prefs.getInt("tone",0)) ?: Tone.AUTO,
            Glass.entries.getOrNull(prefs.getInt("glass",1)) ?: Glass.FROST, prefs.getInt("accent",0),
            prefs.getBoolean("black", false), prefs.getBoolean("filled", true))
        set(value) {
            prefs.edit().putInt("tone",value.tone.ordinal).putInt("glass",value.glass.ordinal)
                .putInt("accent",value.accent).putBoolean("black",value.black).putBoolean("filled",value.filled).apply()
        }
    private val folder get() = File(app.noBackupFilesDir, "profiles").apply { mkdirs() }
    private fun file(id: String): File {
        require(UUID.fromString(id).toString() == id)
        return File(folder, "$id.json")
    }
    fun runtime(id: String, mode: String?) = Config.runtime(file(id).readText(), mode)
    fun nodes(id: String) = Config.editorNodes(JSONObject(file(id).readText()))
    fun groups(id: String) = proxyPreview(JSONObject(file(id).readText()))
    fun rename(id: String, name: String) {
        require(file(id).isFile)
        prefs.edit { putString("label.$id", name.trim().take(48)) }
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
                    Config.summarize(JSONObject(file(id).readText())), f.lastModified())
            }.getOrNull()
        }

    fun importProfile(uri: Uri, check: (String) -> String): String {
        require(uri.scheme == "content")
        val resolver = app.contentResolver
        val label = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }?.substringBeforeLast('.')?.replace(Regex("[\\p{Cc}\\p{Cf}]"), "")?.take(48)
        val bytes = ByteArrayOutputStream()
        requireNotNull(resolver.openInputStream(uri)).use { input ->
            val buffer = ByteArray(16384)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(bytes.size() + n <= Config.LIMIT)
                bytes.write(buffer, 0, n)
            }
        }
        val raw = bytes.toString("UTF-8").removePrefix("\uFEFF")
        return store(raw, label, check)
    }

    private fun store(raw: String, label: String?, check: (String) -> String): String {
        Config.runtime(raw, null)
        val id = UUID.randomUUID().toString()
        val out = AtomicFile(file(id))
        val stream = out.startWrite()
        try {
            stream.write(raw.toByteArray())
            out.finishWrite(stream)
        } catch (e: Throwable) {
            out.failWrite(stream)
            throw e
        }
        try {
            require(check(id).isEmpty())
        } catch (e: Throwable) {
            out.delete()
            throw e
        }
        prefs.edit().putString("label.$id", label?.takeIf(String::isNotBlank) ?: "本地配置").apply()
        selected = id
        return id
    }
    fun delete(id: String) {
        check(file(id).delete())
        prefs.edit().remove("label.$id").remove("mode.$id").apply()
        if (selected == id) selected = all().firstOrNull()?.id.orEmpty()
    }
}
