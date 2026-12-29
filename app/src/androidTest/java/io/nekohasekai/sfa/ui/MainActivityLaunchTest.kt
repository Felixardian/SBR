package io.nekohasekai.sfa.ui

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.flutter.embedding.android.RenderMode
import io.flutter.embedding.android.TransparencyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** The launcher must start the Flutter root and remain alive after initial setup. */
@RunWith(AndroidJUnit4::class)
class MainActivityLaunchTest {
    @Test
    fun mainActivityLaunchesAndStaysAlive() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            Thread.sleep(5_000)
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing)
                assertFalse(activity.isDestroyed)
                // Exactly one FlutterFragment/engine: a second
                // auto-created fragment stacked two full-screen
                // surfaces (Graphics 300+MB at cold start).
                val flutterFragments = activity.supportFragmentManager.fragments
                    .filterIsInstance<io.flutter.embedding.android.FlutterFragment>()
                assertEquals(1, flutterFragments.size)
                val root = flutterFragments.single()
                assertEquals(RenderMode.surface, root.renderMode)
                assertEquals(TransparencyMode.opaque, root.transparencyMode)
            }
        }
    }
}
