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
import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.flutter.BoxHost

/**
 * Embedded Prism UI route. The existing Activity remains the host:
 * BoxHost, permission launchers, service lifecycle and Compose destinations
 * stay owned by MainActivity. Leaving this route detaches and destroys the
 * Flutter engine and its bridge channels.
 */
@Composable
internal fun FlutterPreviewPage(
    host: BoxHost,
    groupsViewModel: GroupsViewModel,
    onBack: () -> Unit,
) {
    val activity = LocalContext.current as? MainActivity
        ?: error("Prism preview requires MainActivity")

    val currentOnBack = androidx.compose.runtime.rememberUpdatedState(onBack)
    val engine = remember(activity, groupsViewModel) {
        activity.obtainPrismPreviewEngine(host, groupsViewModel)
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
