package io.nekohasekai.sfa.compose

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.flutter.embedding.android.FlutterView
import io.flutter.plugin.common.MethodChannel
import io.nekohasekai.sfa.flutter.BoxHost

/**
 * Transitional Flutter host view. The Activity owns the engine and bridge;
 * this composable only attaches/detaches the view while the root cutover is
 * completed. It does not own application state or ViewModels.
 */
@Composable
internal fun FlutterPreviewPage(
    host: BoxHost,
    onBack: () -> Unit,
) {
    val activity = LocalContext.current as? MainActivity
        ?: error("Prism preview requires MainActivity")

    val currentOnBack = androidx.compose.runtime.rememberUpdatedState(onBack)
    val engine = remember(activity, host) {
        activity.obtainPrismPreviewEngine(host)
    }
    DisposableEffect(activity, engine) {
        val channel = MethodChannel(engine.dartExecutor.binaryMessenger, "sbr/navigation")
        channel.setMethodCallHandler { call, result ->
            if (call.method == "backAtRoot") {
                currentOnBack.value()
                result.success(null)
            } else {
                result.notImplemented()
            }
        }
        onDispose {
            channel.setMethodCallHandler(null)
            // The engine belongs to MainActivity, not this transient Compose
            // destination. Detach the view above, but keep Dart state and host
            // channels alive while the legacy shell is still the root.
        }
    }
    // Compose owns the Activity back dispatcher; forward it into Flutter so
    // Flutter can unwind dialogs, scanner routes, editors and its tab stack.
    BackHandler { engine.navigationChannel.popRoute() }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { _ ->
            // FlutterView requires an Activity context for platform-view plumbing.
            FlutterView(activity, null as android.util.AttributeSet?).also { view ->
                view.attachToFlutterEngine(engine)
            }
        },
        onRelease = { view -> view.detachFromFlutterEngine() },
    )
}
