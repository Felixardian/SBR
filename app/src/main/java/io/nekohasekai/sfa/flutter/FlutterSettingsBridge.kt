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
                "autoRedirectEnabled" to io.nekohasekai.sfa.database.Settings.autoRedirectEnabled,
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
                    "autoRedirectEnabled" -> settings.autoRedirectEnabled = value as? Boolean
                        ?: error("autoRedirectEnabled must be boolean")
                    else -> error("Unknown setting: $key")
                }
            }
        }
    
        internal fun themeToWire(): Map<String, Any> = ThemeState.snapshot()

        internal fun applyThemeUpdate(values: Map<String, Any?>) = ThemeState.update(values)
}
