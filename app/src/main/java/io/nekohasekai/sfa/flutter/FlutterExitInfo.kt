package io.nekohasekai.sfa.flutter

import android.util.Log
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Dual exit IPs by actual routing rules, ported from the compose
 * MainActivity `fetchExitInfo` (origin/rust-core): a domestic IP-echo
 * domain follows the domestic rule exit, a foreign one the foreign rule
 * exit (kernel service.fetchRouted dials through route rules, no fixed
 * selector). Each row tries several services; one service being
 * blocked/rate-limited on a datacenter exit must not blank the row.
 * Connection type from proxycheck.io; unavailable stays 未知, never
 * invented. Quality: residential & not proxy = 优, hosting/mobile &
 * not proxy = 良, proxy/VPN flagged or high risk = 差.
 *
 * A row that fails every endpoint is reported as null (the UI shows
 * 查询失败 and offers tap-to-retry) instead of failing the whole call,
 * matching the compose behaviour where either row may fail alone.
 */
internal object FlutterExitInfo {
    private data class ExitInfo(
        val ip: String,
        val country: String,
        val city: String,
        val org: String,
        val flagEmoji: String,
        val typeLabel: String,
        val qualityLabel: String,
    ) {
        fun toWire(): Map<String, Any?> = mapOf(
            "ip" to ip,
            "country" to country,
            "city" to city,
            "org" to org,
            "flagEmoji" to flagEmoji,
            "typeLabel" to typeLabel,
            "qualityLabel" to qualityLabel,
        )
    }

    suspend fun snapshot(): Map<String, Any?> = coroutineScope {
        val domestic = async { query(domestic = true) }
        val foreign = async { query(domestic = false) }
        mapOf(
            "schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION,
            "domestic" to domestic.await()?.toWire(),
            "foreign" to foreign.await()?.toWire(),
        )
    }

    private suspend fun query(domestic: Boolean): ExitInfo? =
        runCatching { fetchExitInfo(domestic) }
            .onFailure {
                Log.w(
                    "ExitInfo",
                    "exit query domestic=$domestic failed: " +
                        "${it.javaClass.simpleName}: ${it.message}",
                )
            }
            .getOrNull()

    private suspend fun fetchExitInfo(domestic: Boolean): ExitInfo {
        suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
            CommandTarget.standaloneClient().fetchRouted(url)
        }
        fun flagOf(code: String): String =
            if (code.length == 2 && code.all { it.isLetter() }) {
                code.uppercase().map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }
                    .joinToString("")
            } else "🌐"
        val ipPattern = Regex("""\d{1,3}(?:\.\d{1,3}){3}|[0-9a-fA-F]*:[0-9a-fA-F:]+""")
        var lastError: Throwable? = null
        suspend fun attempt(block: suspend () -> ExitInfo): ExitInfo? =
            runCatching { block() }
                .onFailure {
                    lastError = it
                    Log.w(
                        "ExitInfo",
                        "exit endpoint domestic=$domestic failed: " +
                            "${it.javaClass.simpleName}: ${it.message}",
                    )
                }
                .getOrNull()

        val base: ExitInfo? = if (domestic) {
            attempt {
                // myip.ipip.net: "当前 IP：1.2.3.4  来自于：中国 广东 深圳 电信"
                val body = fetch("https://myip.ipip.net")
                val ip = ipPattern.find(body)?.value ?: error("no ip in ipip response")
                val location = body.substringAfter("来自于：", "").trim()
                val parts = location.split(Regex("\\s+")).filter { it.isNotEmpty() }
                ExitInfo(
                    ip = ip,
                    country = parts.getOrNull(0).orEmpty(),
                    city = parts.drop(1).dropLast(1).joinToString(" "),
                    org = parts.lastOrNull()?.takeIf { parts.size > 2 }.orEmpty(),
                    flagEmoji = if (location.contains("中国")) flagOf("CN") else "🌐",
                    typeLabel = "类型未知", qualityLabel = "质量未知",
                )
            } ?: attempt {
                val root = JSONObject(
                    fetch("https://whois.pconline.com.cn/ipJson.jsp?json=true").trim(),
                )
                val ip = root.optString("ip").ifEmpty { error("no ip in pconline response") }
                ExitInfo(
                    ip = ip,
                    country = root.optString("pro"),
                    city = root.optString("city"),
                    org = "",
                    flagEmoji = flagOf("CN"),
                    typeLabel = "类型未知", qualityLabel = "质量未知",
                )
            } ?: attempt {
                val body = fetch("https://ip.3322.net").trim()
                val ip = ipPattern.find(body)?.value ?: error("no ip in 3322 response")
                ExitInfo(ip, "", "", "", flagOf("CN"), "类型未知", "质量未知")
            }
        } else {
            attempt {
                val root = JSONObject(fetch("https://ipwho.is/"))
                check(root.optBoolean("success", true)) { "ipwho.is lookup failed" }
                val ip = root.optString("ip").ifEmpty { error("no ip in ipwho response") }
                ExitInfo(
                    ip = ip,
                    country = root.optString("country"),
                    city = root.optString("city"),
                    org = root.optJSONObject("connection")?.optString("org").orEmpty(),
                    flagEmoji = flagOf(root.optString("country_code")),
                    typeLabel = "类型未知", qualityLabel = "质量未知",
                )
            } ?: attempt {
                val root = JSONObject(fetch("https://ipapi.co/json/"))
                val ip = root.optString("ip").ifEmpty { error("no ip in ipapi response") }
                ExitInfo(
                    ip = ip,
                    country = root.optString("country_name"),
                    city = root.optString("city"),
                    org = root.optString("org"),
                    flagEmoji = flagOf(root.optString("country_code")),
                    typeLabel = "类型未知", qualityLabel = "质量未知",
                )
            } ?: attempt {
                val root = JSONObject(fetch("https://ipinfo.io/json"))
                val ip = root.optString("ip").ifEmpty { error("no ip in ipinfo response") }
                ExitInfo(
                    ip = ip,
                    country = root.optString("country"),
                    city = root.optString("city"),
                    org = root.optString("org"),
                    flagEmoji = flagOf(root.optString("country")),
                    typeLabel = "类型未知", qualityLabel = "质量未知",
                )
            } ?: attempt {
                val root = JSONObject(fetch("https://api.ipify.org?format=json"))
                val ip = root.optString("ip").ifEmpty { error("no ip in ipify response") }
                ExitInfo(ip, "", "", "", "🌐", "类型未知", "质量未知")
            }
        }
        var info = base ?: throw (lastError ?: IllegalStateException("exit query failed"))
        // Domestic echo services (ipip/pconline) answer in GBK; the
        // kernel fetch decodes lossily, so Chinese region/ISP text
        // arrives as replacement characters (.34 device report:
        // 国内 · �交? · ??????). Never show that: when a text field
        // is garbled or empty, look the IP up on a UTF-8 JSON service
        // instead. The lookup is by IP, so which exit carries it
        // does not change the answer.
        fun garbled(value: String) = value.contains('\uFFFD')
        if (garbled(info.country) || garbled(info.city) || garbled(info.org) ||
            (info.country.isEmpty() && info.city.isEmpty())
        ) {
            runCatching {
                val root = JSONObject(fetch("https://ipwho.is/${info.ip}"))
                check(root.optBoolean("success", true)) { "ipwho.is lookup failed" }
                fun clean(value: String) = if (garbled(value)) "" else value
                info = info.copy(
                    country = root.optString("country").ifEmpty { clean(info.country) },
                    city = root.optString("city").ifEmpty { clean(info.city) },
                    org = root.optJSONObject("connection")?.optString("org")
                        ?.ifEmpty { clean(info.org) } ?: clean(info.org),
                    flagEmoji = if (info.flagEmoji == "🌐") {
                        flagOf(root.optString("country_code"))
                    } else {
                        info.flagEmoji
                    },
                )
            }.onFailure {
                Log.w("ExitInfo", "exit lookup fallback failed: ${it.message}")
                info = info.copy(
                    country = if (garbled(info.country)) "" else info.country,
                    city = if (garbled(info.city)) "" else info.city,
                    org = if (garbled(info.org)) "" else info.org,
                )
            }
        }
        var typeLabel = info.typeLabel
        var qualityLabel = info.qualityLabel
        runCatching {
            val check = JSONObject(fetch("https://proxycheck.io/v2/${info.ip}?vpn=1&risk=1"))
            val entry = check.optJSONObject(info.ip)
            if (entry != null) {
                val type = entry.optString("type")
                val proxy = entry.optString("proxy") == "yes"
                val risk = entry.optInt("risk", -1)
                typeLabel = when {
                    type.contains("Residential", true) -> "住宅"
                    type.contains("Hosting", true) || type.contains("Business", true) -> "机房"
                    type.contains("Mobile", true) || type.contains("Wireless", true) -> "移动网络"
                    type.isNotEmpty() -> type
                    else -> "类型未知"
                }
                qualityLabel = when {
                    proxy || risk >= 66 -> "差"
                    typeLabel == "住宅" -> "优"
                    typeLabel == "机房" || typeLabel == "移动网络" -> "良"
                    else -> "质量未知"
                }
            }
        }
        return info.copy(typeLabel = typeLabel, qualityLabel = qualityLabel)
    }
}
