package io.nekohasekai.sfa.flutter

import android.content.Context
import android.content.SharedPreferences

/** Persisted theme preferences shared between the Android host and Flutter UI. */
object ThemeState {
    var mode: String = "system"
        private set
    var accentIndex: Int = 0
        private set
    var monet: Boolean = false
        private set
    var pureBlack: Boolean = true
        private set
    /** 0 = off, 1 = standard, 2 = strong. */
    var haptic: Int = 1
        private set
    /** Master blur switch for glass top/bottom bars (API 33+ capable devices). */
    var blurEnabled: Boolean = true
        private set
    /** "liquid" or "opaque". */
    var topBarStyle: String = "liquid"
        private set
    /** "floating", "liquid", or "edge". */
    var bottomBarStyle: String = "liquid"
        private set
    /** "normal" or "liquid". */
    var colorStyle: String = "vivid"
        private set
    var switchStyle: String = "liquid"
        private set
    var gradientEnabled: Boolean = false
        private set
    var gradientIndex: Int = 0
        private set

    private var prefs: SharedPreferences? = null

    fun load(context: Context) {
        prefs = context.getSharedPreferences("sbr_theme", Context.MODE_PRIVATE)
        mode = prefs?.getString("mode", "system") ?: "system"
        accentIndex = (prefs?.getInt("accent", 0) ?: 0).coerceIn(0..6)
        monet = prefs?.getBoolean("monet", false) ?: false
        pureBlack = prefs?.getBoolean("pure_black", true) ?: true
        haptic = (prefs?.getInt("haptic", 1) ?: 1).coerceIn(0..2)
        blurEnabled = prefs?.getBoolean("blur_enabled", true) ?: true

        // Preserve the established migration behavior for saved style values.
        topBarStyle = when (prefs?.getString("top_bar_style", "liquid")) {
            "opaque" -> "opaque"
            else -> "liquid"
        }
        bottomBarStyle = when (prefs?.getString("bottom_bar_style", "liquid")) {
            "edge" -> "edge"
            else -> "liquid"
        }
        prefs?.edit()
            ?.putString("top_bar_style", topBarStyle)
            ?.putString("bottom_bar_style", bottomBarStyle)
            ?.apply()
        colorStyle = prefs?.getString("color_style", "vivid")?.takeIf { it in setOf("vivid","tinted","soft","monochrome") } ?: "vivid"
        gradientEnabled = prefs?.getBoolean("gradient_enabled", false) ?: false
        gradientIndex = (prefs?.getInt("gradient_index", 0) ?: 0).coerceIn(0..6)
        switchStyle = when (prefs?.getString("switch_style", "liquid")) {
            "normal" -> "normal"
            else -> "liquid"
        }
    }

    fun updateMode(value: String) {
        require(value in setOf("system", "light", "dark"))
        mode = value
        prefs?.edit()?.putString("mode", value)?.apply()
    }

    fun setAccent(index: Int) {
        require(index in 0..6)
        accentIndex = index
        prefs?.edit()?.putInt("accent", index)?.apply()
    }

    fun updateMonet(value: Boolean) {
        monet = value
        prefs?.edit()?.putBoolean("monet", value)?.apply()
    }

    fun updatePureBlack(value: Boolean) {
        pureBlack = value
        prefs?.edit()?.putBoolean("pure_black", value)?.apply()
    }

    fun updateHaptic(value: Int) {
        require(value in 0..2)
        haptic = value
        prefs?.edit()?.putInt("haptic", value)?.apply()
    }

    fun updateBlurEnabled(value: Boolean) {
        blurEnabled = value
        prefs?.edit()?.putBoolean("blur_enabled", value)?.apply()
    }

    fun updateTopBarStyle(value: String) {
        topBarStyle = if (value == "opaque") "opaque" else "liquid"
        prefs?.edit()?.putString("top_bar_style", topBarStyle)?.apply()
    }

    fun updateBottomBarStyle(value: String) {
        bottomBarStyle = if (value in setOf("liquid", "floating", "edge")) value else "liquid"
        prefs?.edit()?.putString("bottom_bar_style", bottomBarStyle)?.apply()
    }

    fun updateSwitchStyle(value: String) {
        switchStyle = if (value == "normal") "normal" else "liquid"
        prefs?.edit()?.putString("switch_style", switchStyle)?.apply()
    }
    fun updateGradientEnabled(value: Boolean) {
        gradientEnabled = value
        prefs?.edit()?.putBoolean("gradient_enabled", value)?.apply()
    }

    fun setGradientIndex(index: Int) {
        require(index in 0..6)
        gradientIndex = index
        prefs?.edit()?.putInt("gradient_index", index)?.apply()
    }

    fun updateColorStyle(value: String) {
        require(value in setOf("vivid", "tinted", "soft", "monochrome"))
        colorStyle = value
        prefs?.edit()?.putString("color_style", value)?.apply()
    }
}

