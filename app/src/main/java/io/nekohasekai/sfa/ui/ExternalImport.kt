package io.nekohasekai.sfa.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import io.nekohasekai.sfa.utils.runCatchingNotCancelled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun displayNameForUri(context: android.content.Context, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
    }?.substringAfterLast('/')?.trim()
        ?.removeSuffix(".json")?.removeSuffix(".bpf")
        ?.takeIf { it.isNotBlank() && !it.contains(':') && it.length <= 80 }

/**
 * Create a profile whose provider really points at [url]: default
 * template + remote provider entry, so the subscription link is saved
 * in the config instead of being dropped after creating an empty shell.
 */

/** Read share/file intents on Android before passing their content to Dart. */
internal suspend fun handleExternalImport(
    context: android.content.Context, intent: Intent,
    onSharedContent: (text: String, nameHint: String?) -> Unit,
    onError: (Throwable) -> Unit,
) {
    val data = intent.data
    when {
        data?.scheme == "sing-box" -> {
            // sing-box://import-remote-profile?url=<encoded>&name=<name>
            // (name may also ride in the fragment).
            val url = data.getQueryParameter("url")?.trim().orEmpty()
            val name = data.getQueryParameter("name")?.trim()?.ifEmpty { null }
                ?: data.fragment?.trim()?.ifEmpty { null }
            if (url.isNotEmpty()) onSharedContent(url, name)
            else onError(IllegalArgumentException("深链缺少 url 参数，未导入"))
        }
        intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE -> {
            val uris = when (intent.action) {
                Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(
                    intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                else -> listOfNotNull(IntentCompat.getParcelableExtra(
                    intent, Intent.EXTRA_STREAM, Uri::class.java))
            }.ifEmpty {
                intent.clipData?.let { clip ->
                    (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
                } ?: emptyList()
            }
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            if (uris.isEmpty() && text.isNullOrBlank()) {
                onError(IllegalArgumentException("分享内容为空，未导入")); return
            }
            uris.forEach { uri ->
                runCatchingNotCancelled {
                    val name = displayNameForUri(context, uri)
                    val content = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            val bytes = stream.readBytes()
                            require(bytes.size <= 16 * 1024 * 1024) { "文件过大" }
                            bytes.decodeToString()
                        } ?: error("无法读取分享文件")
                    }
                    onSharedContent(content, name)
                }.onFailure(onError)
            }
            if (!text.isNullOrBlank()) {
                onSharedContent(text, null)
            }
        }
        data != null && data.scheme in setOf("file", "content") -> {
            runCatchingNotCancelled {
                val name = displayNameForUri(context, data)
                val content = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(data)?.use { stream ->
                        val bytes = stream.readBytes()
                        require(bytes.size <= 16 * 1024 * 1024) { "文件过大" }
                        bytes.decodeToString()
                    } ?: error("无法读取文件")
                }
                onSharedContent(content, name)
            }.onFailure(onError)
        }
    }
}
