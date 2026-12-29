package io.nekohasekai.sfa.flutter

import android.app.Activity
import android.os.Build

/** The first FlutterEngine fixes the renderer for this UI process. */
internal object FlutterRenderPolicy {
    fun startupArgs(activity: Activity): Array<String>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val bounds = activity.windowManager.currentWindowMetrics.bounds
        return select(Build.MODEL, Build.VERSION.SDK_INT, bounds.width(), bounds.height())
    }

    // Flutter 3.50.1 still accepts the deprecated Impeller opt-out. Only
    // the measured QHD+ portrait launch uses it. Recheck on engine updates.
    // Keep the normal SurfaceView and all Flutter glass shaders in both paths.
    fun select(model: String, sdk: Int, width: Int, height: Int): Array<String>? =
        if (model == "SM-S9280" && sdk == 37 && width == 1440 && height == 3120) {
            arrayOf("--enable-impeller=false")
        } else {
            null
        }
}
