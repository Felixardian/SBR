package com.sbr.nativeapp

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal fun readLimited(input: InputStream): String {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(16384)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        require(bytes.size() + n <= Config.LIMIT)
        bytes.write(buffer, 0, n)
    }
    require(bytes.size() > 0)
    return bytes.toByteArray().decodeToString(throwOnInvalidSequence = true)
}

internal fun downloadText(url: URL): String = transfer(url, null, null)

internal class HttpFailure(val code: Int) : Exception()

internal fun transfer(url: URL, auth: String?, upload: ByteArray?,
    open: (URL) -> HttpsURLConnection = { it.openConnection() as HttpsURLConnection }): String {
    require(url.protocol == "https" && url.userInfo == null)
    val connection = open(url)
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (auth != null) connection.setRequestProperty("Authorization", auth)
        if (upload != null) {
            require(upload.size in 1..Config.LIMIT)
            connection.requestMethod = "PUT"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(upload.size)
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(upload) }
        }
        val code = connection.responseCode
        if (upload != null) {
            if (code !in setOf(200, 201, 204)) throw HttpFailure(code)
            return ""
        }
        if (code != 200) throw HttpFailure(code)
        require(connection.contentLengthLong <= Config.LIMIT)
        return connection.inputStream.use(::readLimited)
    } finally { connection.disconnect() }
}
