package io.nekohasekai.sfa.flutter

import android.content.Context
import android.content.SharedPreferences

/** Typed theme.snapshot / theme.update schema. Keep existing on-disk keys. */
object ThemeState {
    private class Field(val key: String, val default: Any, val accepts: (Any?) -> Boolean)

    private fun choice(key: String, first: String, vararg others: String) =
        Field(key, first) { it is String && (it == first || it in others) }

    private val fields = mapOf(
        "accentIndex" to Field("accent", 0) { it is Int && it in 0..7 },
        "colorStyle" to choice("color_style", "vivid", "tinted", "soft", "monochrome"),
        "themeMode" to choice("theme_mode", "system", "light", "dark"),
        "pureBlack" to Field("pure_black", false) { it is Boolean },
        "customColor" to Field("custom_color", 0x0066cc) { it is Int && it in 0..0xffffff },
        "bottomBar" to choice("bottom_bar", "floating", "fixed"),
        "tabAnimation" to choice("tab_animation", "slide", "fade"),
        "glass" to choice("glass", "standard", "off", "ultra"),
        "filledIcons" to Field("filled_icons", true) { it is Boolean },
        "font" to choice("font", "system", "sans", "serif", "mono"),
        "textPercent" to Field("text_percent", 100) { it is Int && it in 80..130 },
        "followScale" to Field("follow_scale", true) { it is Boolean },
    )

    private var prefs: SharedPreferences? = null

    fun load(context: Context) = load(context.getSharedPreferences("sbr_theme", Context.MODE_PRIVATE))

    internal fun load(source: SharedPreferences) {
        prefs = source
    }

    internal fun snapshot(): Map<String, Any> {
        val stored = prefs?.all.orEmpty()
        return fields.mapValues { (_, field) ->
            stored[field.key]?.takeIf(field.accepts) ?: field.default
        }
    }

    internal fun update(values: Map<String, Any?>) {
        require(values.isNotEmpty()) { "Empty theme update" }
        val editor = checkNotNull(prefs).edit()
        values.forEach { (key, value) ->
            val field = requireNotNull(fields[key]) { "Unknown theme setting" }
            require(field.accepts(value)) { "Invalid theme value for $key" }
            when (value) {
                is String -> editor.putString(field.key, value)
                is Int -> editor.putInt(field.key, value)
                is Boolean -> editor.putBoolean(field.key, value)
                else -> error("Invalid theme type")
            }
        }
        editor.apply()
    }
}
