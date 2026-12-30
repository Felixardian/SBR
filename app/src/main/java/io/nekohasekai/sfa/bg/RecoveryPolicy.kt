package io.nekohasekai.sfa.bg

internal object RecoveryPolicy {
    class Blocked(message: String) : IllegalStateException(message)

    fun canStart(requested: Boolean, selected: Long, vpn: Boolean, authorized: () -> Boolean): Boolean {
        if (!requested) return false
        if (selected <= 0L) throw Blocked("请打开应用选择配置")
        if (vpn && !authorized()) throw Blocked("请打开应用重新授权 VPN")
        return true
    }
}
