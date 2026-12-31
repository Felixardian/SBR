package com.sbr.nativeapp

import java.net.URI
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

// This is the only subscription information exposed to Compose.
data class Subscription(val used: Long?, val total: Long?, val expire: Long?, val refreshed: Long) {
    val fraction: Float? get() = if (used != null && total != null && total > 0)
        (used.toDouble() / total).coerceIn(0.0, 1.0).toFloat() else null
    val usage get() = "已用 ${amount(used)} / 总量 ${if (total == 0L) "不限" else amount(total)}"
    fun expiry(zone: ZoneId = ZoneId.systemDefault()): String = when (expire) {
        null -> "到期时间未知"
        0L -> "长期有效"
        else -> "到期 " + DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.ofEpochSecond(expire).atZone(zone))
    }

    companion object {
        fun parse(header: String?, now: Long = System.currentTimeMillis()): Subscription {
            val values = mutableMapOf<String, Long>()
            header.orEmpty().take(8192).split(';', ',').forEach { part ->
                val key = part.substringBefore('=').trim().lowercase(Locale.ROOT)
                val n = part.substringAfter('=', "").trim().toLongOrNull()
                if (n != null && n >= 0) values[key] = n
            }
            val up = values["upload"]
            val down = values["download"]
            val used = when {
                up == null -> down
                down == null -> up
                up > Long.MAX_VALUE - down -> null
                else -> up + down
            }
            return Subscription(used, values["total"], values["expire"]?.takeIf { it <= 253402300799L }, now)
        }
    }
}

internal fun subscriptionUrl(text: String): URL {
    val uri = URI(text)
    require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null)
    require(uri.port == -1 || uri.port in 1..65535)
    return uri.toURL()
}

// Private no-backup sidecar only. Never store a source URL in the exported
// document, profile summary, preferences, navigation arguments or diagnostics.
internal class SubscriptionSource(val url: URL, val usage: Subscription) {
    fun bytes() = JSONObject().put("url", url.toExternalForm()).put("used", usage.used)
        .put("total", usage.total).put("expire", usage.expire).put("time", usage.refreshed)
        .toString().toByteArray()

    companion object {
        fun read(bytes: ByteArray): SubscriptionSource {
            val obj = JSONObject(bytes.toString(Charsets.UTF_8))
            fun value(key: String) = obj.optLong(key, -1).takeIf { it >= 0 }
            return SubscriptionSource(subscriptionUrl(obj.getString("url")),
                Subscription(value("used"), value("total"), value("expire"), obj.getLong("time")))
        }
    }
}
