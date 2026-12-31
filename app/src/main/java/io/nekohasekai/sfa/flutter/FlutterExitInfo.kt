package io.nekohasekai.sfa.flutter

import com.google.common.net.InetAddresses
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Only discover the routed public address. Geography and ASN stay on-device. */
internal object FlutterExitInfo {
    suspend fun snapshot(db: ExitDatabase): Map<String, Any?> = withContext(Dispatchers.IO) {
        val client = CommandTarget.standaloneClient()
        val ip = listOf("https://api64.ipify.org?format=json", "https://api.ipify.org?format=json")
            .firstNotNullOfOrNull { endpoint ->
                runCatching {
                    // Literal parsing never invokes the platform DNS resolver.
                    InetAddresses.forString(JSONObject(client.fetchRouted(endpoint)).getString("ip"))
                }.getOrNull()
            }
        val exit = ip?.let {
            mapOf(
                "ip" to InetAddresses.toAddrString(it), "country" to "", "org" to "",
                "city" to "", "flagEmoji" to "", "typeLabel" to "", "qualityLabel" to "",
            ) + runCatching { db.lookup(it) }.getOrDefault(emptyMap())
        }
        mapOf("schemaVersion" to 1, "foreign" to exit, "domestic" to null)
    }
}
