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
import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.flutter.BoxHost

/**
 * Isolated, read-only Prism UI route. The existing Activity remains the host:
 * BoxHost, permission launchers, service lifecycle and Compose destinations
 * stay owned by MainActivity. Leaving this route detaches and destroys only
 * the preview engine and its read-only channels.
 */
@Composable
internal fun FlutterPreviewPage(
    host: BoxHost,
    groupsViewModel: GroupsViewModel,
    onBack: () -> Unit,
) {
    val activity = LocalContext.current as? MainActivity
        ?: error("Prism preview requires MainActivity")

    BackHandler(onBack = onBack)

    val engine = remember(activity, groupsViewModel) {
        activity.obtainPrismPreviewEngine(host, groupsViewModel)
    }
    DisposableEffect(activity, engine) {
        onDispose { activity.releasePrismPreviewEngine(engine) }
    }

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
