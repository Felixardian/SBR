package io.nekohasekai.sfa.compose

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Startup smoke: the launcher activity must reach RESUMED and stay alive
 * through the first composition + async initialization. Regression test for
 * the compose.1 launch crash (Room read on the main thread during
 * composition before the data store finished initializing on IO).
 */
@RunWith(AndroidJUnit4::class)
class MainActivityLaunchTest {
    @Test
    fun mainActivityLaunchesAndStaysAlive() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // Let the first frame compose and LaunchedEffect initialization run.
            Thread.sleep(5_000)
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing)
                assertFalse(activity.isDestroyed)
            }
        }
    }
}
