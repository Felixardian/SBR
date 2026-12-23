package io.nekohasekai.sfa.utils

import io.nekohasekai.libbox.Libbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * Rust test package: the Go UIHTTPTask is gone, profile/subscription
 * downloads go through HttpURLConnection directly so URL import of a
 * complete config keeps working without ui_*.
 */
object HTTPClient {
    val userAgent by lazy {
        var userAgent = "SFA (sing-box "
        userAgent += Libbox.version()
        userAgent += "; language "
        userAgent += Locale.getDefault().toLanguageTag().replace("-", "_")
        userAgent += ")"
        userAgent
    }

    suspend fun getString(url: String): String = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", userAgent)
        try {
            val code = connection.responseCode
            require(code in 200..299) { "HTTP $code for $url" }
            val body = connection.inputStream.use { it.readBytes() }
            coroutineContext.ensureActive()
            body.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }
}
