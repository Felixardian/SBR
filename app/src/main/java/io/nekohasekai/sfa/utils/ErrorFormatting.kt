package io.nekohasekai.sfa.utils

import kotlinx.coroutines.CancellationException

/** Convert host-side exceptions into actionable user-facing messages. */
internal fun friendlyError(error: Throwable, fallback: String): String {
    // Cancellation is not an error to surface: the page leaving
    // composition used to produce "保存失败：The coroutine was canceled
    // because it left the composition" toasts. Blank is dropped by
    // Snack.show and renders as no error in inline error slots. This
    // is the safety net for call sites still using plain runCatching.
    var cause: Throwable? = error
    while (cause != null) {
        if (cause is CancellationException) return ""
        cause = cause.cause
    }
    val message = error.message.orEmpty()
    if (message.contains("left the composition") ||
        message.contains("coroutine was canceled") ||
        message.contains("coroutine was cancelled")
    ) return ""
    // Precise phrases / word boundaries only: bare substrings misfire on
    // config content, e.g. "geosite-geolocation-!cn" contains "location",
    // a rule-set URL may contain "permission", and core errors may mention
    // a "module" that has nothing to do with module documents.
    // Anything not matched precisely falls through to the original cause.
    fun matches(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(message)
    return when {
        matches("""\bon the main thread\b""") ->
            "$fallback：内部线程错误，请重试"
        error is java.net.UnknownHostException || error is java.net.ConnectException ||
            error is java.net.SocketTimeoutException ->
            "$fallback：网络连接失败，请检查网络后重试"
        // Our notification string ("...permission to send notifications...")
        // or an explicit notification-permission phrase; a config field or
        // script merely mentioning notifications must not land here.
        matches("""\bpermission to send notifications\b|\bnotifications?\s+permission\b|\bPOST_NOTIFICATIONS\b""") ->
            "需要通知权限才能显示实时速度通知，请授权后重试"
        // "Missiong/Missing VPN permission", "android: missing vpn permission".
        matches("""\b(missing|missiong|denied|no)\b[^.]*\bvpn\s+permission\b|\bvpn\s+permission\b[^.]*\b(missing|denied|required|not granted)\b""") ->
            "需要 VPN 权限才能启动，请授权后重试"
        message.contains("定位权限") || message.contains("位置权限") ||
            message.contains("精确位置") -> message
        // \blocation\b excludes "geolocation"; a permission context is
        // required so e.g. a missing location.json file is not misreported.
        matches("""\bACCESS_(FINE|COARSE|BACKGROUND)_LOCATION\b|\blocation\s+permission\b|\bpermission\b[^.]*\blocation\b|\blocation\b[^.]*\b(denied|not granted|is required)\b""") ->
            "需要定位权限（Wi-Fi 规则读取 SSID/BSSID）：请允许位置信息，后台读取需在系统设置中选择「始终允许」"
        matches("""^\s*Empty configuration\s*$""") ->
            "尚未选择配置，请先导入或选择配置"
        // Generic permission failures keep the original wording so the
        // user can tell root / storage / etc. apart.
        matches("""\bpermission\b[^.]*\b(denied|missing|required|not granted)\b|\b(missing|denied|no)\b[^.]*\bpermission\b""") ->
            "$fallback：缺少所需权限（${message.take(100)}）"
        // Only profile/configuration subjects; "Report/Peer/Session no
        // longer exists" must keep its own cause below.
        matches("""\b(profile|configuration)\b[^.]*\bno longer exists\b""") ->
            "$fallback：配置已不存在，请刷新后重试"
        matches("""\b(configuration|profile)\b[^.]*\bchanged; reload\b""") ->
            "$fallback：配置已被修改，请重新打开后重试"
        matches("""\bselected profile cannot be deleted\b""") ->
            "当前选中的配置不能删除，请先切换到其他配置"
        matches("""\bat least one profile\b""") ->
            "至少保留一个配置"
        matches("""\bprofile name is required\b""") ->
            "$fallback：请填写配置名称"
        matches("""\bHTTP or HTTPS URL\b""") ->
            "$fallback：链接格式不正确，需要 http/https 链接"
        // Already-Chinese messages from our own code pass through.
        message.any { it in '\u4e00'..'\u9fff' } && message.length <= 60 -> message
        // Never hide the concrete cause behind a bare fallback.
        message.isNotEmpty() -> "$fallback：${message.take(140)}"
        else -> fallback
    }
}
