package io.nekohasekai.sfa.flutter

import android.content.Context
import android.content.SharedPreferences

/** Persisted theme preferences shared between the Android host and Flutter UI. */
object ThemeState {
    var accentIndex: Int = 0
        private set
    /** "vivid", "tinted", "soft", or "monochrome". */
    var colorStyle: String = "vivid"
        private set

    private var prefs: SharedPreferences? = null

    fun load(context: Context) {
        prefs = context.getSharedPreferences("sbr_theme", Context.MODE_PRIVATE)
        accentIndex = (prefs?.getInt("accent", 0) ?: 0).coerceIn(0..6)

        colorStyle = prefs?.getString("color_style", "vivid")?.takeIf { it in setOf("vivid","tinted","soft","monochrome") } ?: "vivid"
    }

    fun setAccent(index: Int) {
        require(index in 0..6)
        accentIndex = index
        prefs?.edit()?.putInt("accent", index)?.apply()
    }

    fun updateColorStyle(value: String) {
        require(value in setOf("vivid", "tinted", "soft", "monochrome"))
        colorStyle = value
        prefs?.edit()?.putString("color_style", value)?.apply()
    }
}

