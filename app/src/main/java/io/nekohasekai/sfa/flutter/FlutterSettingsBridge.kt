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
                "autoRedirect" to io.nekohasekai.sfa.database.Settings.autoRedirect,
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
                    "autoRedirect" -> settings.autoRedirect = value as? Boolean
                        ?: error("autoRedirect must be boolean")
                    else -> error("Unknown setting: $key")
                }
            }
        }
    
        internal fun themeToWire(): Map<String, Any> = mapOf(
            "mode" to ThemeState.mode,
            "accentIndex" to ThemeState.accentIndex,
            "monet" to ThemeState.monet,
            "pureBlack" to ThemeState.pureBlack,
            "haptic" to ThemeState.haptic,
            "blurEnabled" to ThemeState.blurEnabled,
            "topBarStyle" to ThemeState.topBarStyle,
            "bottomBarStyle" to ThemeState.bottomBarStyle,
            "switchStyle" to ThemeState.switchStyle,
            "colorStyle" to ThemeState.colorStyle,
            "gradientEnabled" to ThemeState.gradientEnabled,
            "gradientIndex" to ThemeState.gradientIndex,
        )
    
        internal fun applyThemeUpdate(values: Map<String, Any?>) {
            values.forEach { (key, value) ->
                when (key) {
                    "mode" -> {
                        val mode = value as? String ?: error("mode must be a string")
                        require(mode in setOf("system", "light", "dark")) { "Unsupported theme mode" }
                        ThemeState.updateMode(mode)
                    }
                    "accentIndex" -> {
                        val index = value as? Int ?: error("accentIndex must be an integer")
                        require(index in 0..6) { "Unsupported accent index" }
                        ThemeState.setAccent(index)
                    }
                    "monet" -> ThemeState.updateMonet(value as? Boolean ?: error("monet must be boolean"))
                    "pureBlack" -> ThemeState.updatePureBlack(value as? Boolean ?: error("pureBlack must be boolean"))
                    "haptic" -> {
                        val level = value as? Int ?: error("haptic must be an integer")
                        require(level in 0..2) { "Unsupported haptic level" }
                        ThemeState.updateHaptic(level)
                    }
                    "blurEnabled" -> ThemeState.updateBlurEnabled(value as? Boolean ?: error("blurEnabled must be boolean"))
                    "topBarStyle" -> {
                        val style = value as? String ?: error("topBarStyle must be a string")
                        require(style in setOf("liquid", "opaque")) { "Unsupported top bar style" }
                        ThemeState.updateTopBarStyle(style)
                    }
                    "bottomBarStyle" -> {
                        val style = value as? String ?: error("bottomBarStyle must be a string")
                        require(style in setOf("liquid", "floating", "edge")) { "Unsupported bottom bar style" }
                        ThemeState.updateBottomBarStyle(style)
                    }
                    "colorStyle" -> {
                        val style = value as? String ?: error("colorStyle must be a string")
                        require(style in setOf("vivid", "tinted", "soft", "monochrome")) { "Unsupported color style" }
                        ThemeState.updateColorStyle(style)
                    }
                    "gradientEnabled" -> ThemeState.updateGradientEnabled(value as? Boolean ?: error("gradientEnabled must be boolean"))
                    "gradientIndex" -> {
                        val index = value as? Int ?: error("gradientIndex must be an integer")
                        require(index in 0..6) { "Unsupported gradient index" }
                        ThemeState.setGradientIndex(index)
                    }
                    "switchStyle" -> {
                        val style = value as? String ?: error("switchStyle must be a string")
                        require(style in setOf("normal", "liquid")) { "Unsupported switch style" }
                        ThemeState.updateSwitchStyle(style)
                    }
                    else -> error("Unknown theme setting: $key")
                }
            }
        }
}
