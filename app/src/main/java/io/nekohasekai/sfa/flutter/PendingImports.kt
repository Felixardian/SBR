package io.nekohasekai.sfa.flutter

/** Called under the owner's monitor. Reject overflow before taking ownership. */
internal fun MutableList<Map<String, String?>>.offerImport(payload: Map<String, String?>) {
    check(size < 32) { "Too many pending imports" }
    add(payload)
}
