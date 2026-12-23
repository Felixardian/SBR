package io.nekohasekai.sbr.flutter.smoke

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup
import io.flutter.embedding.android.FlutterView
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.dart.DartExecutor

/**
 * Compile-only add-to-app fixture. It proves that a Kotlin Activity can own
 * a FlutterEngine and attach a FlutterView without converting the production
 * MainActivity or changing any SBR service lifecycle.
 */
class SmokeActivity : Activity() {
    private var engine: FlutterEngine? = null
    private var flutterView: FlutterView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val flutterEngine = FlutterEngine(this)
        engine = flutterEngine
        flutterEngine.dartExecutor.executeDartEntrypoint(
            DartExecutor.DartEntrypoint.createDefault(),
        )

        val view = FlutterView(this)
        view.attachToFlutterEngine(flutterEngine)
        flutterView = view
        setContentView(
            view,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    override fun onDestroy() {
        flutterView?.detachFromFlutterEngine()
        flutterView = null
        engine?.destroy()
        engine = null
        super.onDestroy()
    }
}
