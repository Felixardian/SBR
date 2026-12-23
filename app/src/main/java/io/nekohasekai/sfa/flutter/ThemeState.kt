package io.nekohasekai.sfa.flutter

import android.content.Context

object ThemeState {
    var mode = "system")
    private set
    var accentIndex = 0)
    private set
    var monet = false)
    private set
    var pureBlack = true)
    private set
    /** 0 = off, 1 = standard, 2 = strong. */
    var haptic = 1)
    private set
    /** Master blur switch for the glass top/bottom bars (API 33+ only). */
    var blurEnabled = true)
    private set
    /** "liquid" (liquid glass) or "opaque". Old "glass" migrates. */
    var topBarStyle = "liquid")
    private set
    /** "floating" (classic), "liquid" (liquid-glass capsule,
     *  API 33+ else classic) or "edge". Old "glass" migrates to liquid. */
    var bottomBarStyle = "liquid")
    private set
    /** "normal" (Miuix Switch) or "liquid" (self-made glass switch;
     *  miuix example has no liquid Switch). */
    var switchStyle = "liquid")
    private set
    private var prefs: android.content.SharedPreferences? = null
        fun load(context: Context) {
        prefs = context.getSharedPreferences("sbr_theme", Context.MODE_PRIVATE)
        mode = prefs?.getString("mode", "system") ?: "system"
        accentIndex = prefs?.getInt("accent", 0) ?: 0
        monet = prefs?.getBoolean("monet", false) ?: false
        pureBlack = prefs?.getBoolean("pure_black", true) ?: true
        haptic = prefs?.getInt("haptic", 1) ?: 1
        blurEnabled = prefs?.getBoolean("blur_enabled", true) ?: true
        // compose.18: glass bars became liquid glass; migrate old values.
        topBarStyle = when (prefs?.getString("top_bar_style", "liquid")) {
            "opaque" -> "opaque"; else -> "liquid"
        }
        // compose.22: liquid-glass bottom bar restored (compose.21
        // forced floating; that value migrates back to liquid).
        bottomBarStyle = when (prefs?.getString("bottom_bar_style", "liquid")) {
            "edge" -> "edge"; else -> "liquid"
        }
        prefs?.edit()?.putString("top_bar_style", topBarStyle)
            ?.putString("bottom_bar_style", bottomBarStyle)?.apply()
        switchStyle = prefs?.getString("switch_style", "liquid") ?: "liquid"
    }
    fun updateMode(value: String) { mode = value; prefs?.edit()?.putString("mode", value)?.apply() }
    fun setAccent(index: Int) { accentIndex = index; prefs?.edit()?.putInt("accent", index)?.apply() }
    fun updateMonet(value: Boolean) { monet = value; prefs?.edit()?.putBoolean("monet", value)?.apply() }
    fun updatePureBlack(value: Boolean) { pureBlack = value; prefs?.edit()?.putBoolean("pure_black", value)?.apply() }
    fun updateHaptic(value: Int) { haptic = value; prefs?.edit()?.putInt("haptic", value)?.apply() }
    fun updateBlurEnabled(value: Boolean) { blurEnabled = value; prefs?.edit()?.putBoolean("blur_enabled", value)?.apply() }
    fun updateTopBarStyle(value: String) { topBarStyle = if (value == "opaque") value else "liquid"; prefs?.edit()?.putString("top_bar_style", topBarStyle)?.apply() }
    fun updateBottomBarStyle(value: String) { bottomBarStyle = if (value in setOf("liquid","floating","edge")) value else "liquid"; prefs?.edit()?.putString("bottom_bar_style", bottomBarStyle)?.apply() }
    fun updateSwitchStyle(value: String) { switchStyle = value; prefs?.edit()?.putString("switch_style", value)?.apply() }
}
