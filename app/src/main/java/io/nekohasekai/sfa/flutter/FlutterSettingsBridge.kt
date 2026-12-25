package io.nekohasekai.sfa.flutter

/**
 * Settings and theme preference operations exposed by the Flutter Host Bridge.
 *
 * Validation rules and persisted keys remain owned by the native Settings and
 * ThemeState implementations; this object only adapts their stable wire shape.
 */
internal object FlutterSettingsBridge {
        internal suspend fun settingsToWire(): Map<String, Any> {
            io.nekohasekai.sfa.database.Settings.dataStore.initialize()
            return mapOf(
                "serviceMode" to io.nekohasekai.sfa.database.Settings.detectServiceMode(),
                "dynamicNotification" to io.nekohasekai.sfa.database.Settings.dynamicNotification,
                "systemProxyEnabled" to io.nekohasekai.sfa.database.Settings.systemProxyEnabled,
                "allowBypass" to io.nekohasekai.sfa.database.Settings.allowBypass,
            )
        }
    
        internal suspend fun applySettingsUpdate(values: Map<String, Any?>) {
            val settings = io.nekohasekai.sfa.database.Settings
            require(values.isNotEmpty()) { "No settings supplied" }
            values.forEach { (key, value) ->
                when (key) {
                    "dynamicNotification" -> settings.dynamicNotification = value as? Boolean
                        ?: error("dynamicNotification must be boolean")
                    "systemProxyEnabled" -> settings.systemProxyEnabled = value as? Boolean
                        ?: error("systemProxyEnabled must be boolean")
                    "allowBypass" -> settings.allowBypass = value as? Boolean
                        ?: error("allowBypass must be boolean")
                    else -> error("Unknown setting: $key")
                }
            }
        }
    
        // Only accentIndex/colorStyle are consumed by the Flutter UI;
        // the former mode/monet/pureBlack/haptic/blur/top/bottom-bar/
        // switch keys were sent but never read, so they are gone.
        internal fun themeToWire(): Map<String, Any> = mapOf(
            "accentIndex" to ThemeState.accentIndex,
            "colorStyle" to ThemeState.colorStyle,
        )
    
        internal fun applyThemeUpdate(values: Map<String, Any?>) {
            values.forEach { (key, value) ->
                when (key) {
                    "accentIndex" -> {
                        val index = value as? Int ?: error("accentIndex must be an integer")
                        require(index in 0..6) { "Unsupported accent index" }
                        ThemeState.setAccent(index)
                    }
                    "colorStyle" -> {
                        val style = value as? String ?: error("colorStyle must be a string")
                        require(style in setOf("vivid", "tinted", "soft", "monochrome")) { "Unsupported color style" }
                        ThemeState.updateColorStyle(style)
                    }
                    else -> error("Unknown theme setting: $key")
                }
            }
        }
}
