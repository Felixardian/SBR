package io.nekohasekai.sfa.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Activity-owned SAF pickers used by Flutter profile import/export operations.
 *
 * Launchers are registered during Activity construction and complete the
 * suspended bridge call with the selected URI or validated file contents.
 */
internal class ProfileDocumentPicker(
    private val activity: ComponentActivity,
) {
    private var importDeferred: CompletableDeferred<Pair<String, String>?>? = null
    private var exportDeferred: CompletableDeferred<Uri?>? = null

    private val exportLauncher = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val deferred = exportDeferred
        exportDeferred = null
        deferred?.complete(uri)
    }

    private val importLauncher = activity.registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val deferred = importDeferred
        importDeferred = null
        if (uri == null) {
            deferred?.complete(null)
        } else {
            activity.lifecycleScope.launch {
                runCatching {
                    val name = activity.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null,
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }?.takeIf { it.isNotBlank() } ?: "导入配置"
                    val content = withContext(Dispatchers.IO) {
                        activity.contentResolver.openInputStream(uri)?.use { stream ->
                            val bytes = stream.readBytes()
                            require(bytes.size <= 16 * 1024 * 1024) {
                                "配置文件过大（最大 16 MiB）"
                            }
                            bytes.decodeToString()
                        } ?: error("无法读取配置文件")
                    }
                    name to content
                }.onSuccess { deferred?.complete(it) }
                    .onFailure { deferred?.completeExceptionally(it) }
            }
        }
    }

    suspend fun pickExportFile(fileName: String): Uri? {
        check(exportDeferred == null) { "A profile export picker is already open" }
        val deferred = CompletableDeferred<Uri?>()
        exportDeferred = deferred
        exportLauncher.launch(fileName)
        return deferred.await()
    }

    suspend fun pickImportFile(): Pair<String, String>? {
        check(importDeferred == null) { "A profile file picker is already open" }
        val deferred = CompletableDeferred<Pair<String, String>?>()
        importDeferred = deferred
        importLauncher.launch(
            arrayOf("application/json", "text/plain", "application/octet-stream"),
        )
        return deferred.await()
    }
}
