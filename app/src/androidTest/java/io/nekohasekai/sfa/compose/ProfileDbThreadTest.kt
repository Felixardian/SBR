package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.nekohasekai.sfa.database.Profile
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.database.TypedProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

/**
 * Regression test for "Cannot access database on the main thread" on
 * profile import (file / URL / QR all funnel into the same save path:
 * ProfileManager.create/update + Settings.saveProfileSelection).
 * The DAO methods are blocking, so ProfileManager must switch to IO
 * internally; calling every entry point from the main thread here must
 * not throw. (The full BoxProfiles.save also validates via the native
 * libbox, which is arm64-only and cannot load on the x86_64 emulator,
 * so this tests the database layer the three import entries share.)
 */
@RunWith(AndroidJUnit4::class)
class ProfileDbThreadTest {
    @Test
    fun profileDbCallsFromMainThreadDoNotThrow() = runBlocking {
        Settings.dataStore.initialize()
        val previousSelection = Settings.selectedProfile
        val created = withContext(Dispatchers.Main) {
            // create (file/URL/QR import), list, get, nextOrder
            val profile = ProfileManager.create(
                Profile(
                    userOrder = ProfileManager.nextOrder(),
                    name = "thread-test",
                    typed = TypedProfile().apply {
                        path = "/tmp/thread-test.json"
                        type = TypedProfile.Type.Local
                        lastUpdated = Date()
                    },
                ),
            )
            assertTrue(profile.id != 0L)
            assertNotNull(ProfileManager.get(profile.id))
            assertTrue(ProfileManager.list().any { it.id == profile.id })
            // update (rename / re-save imported profile)
            profile.name = "thread-test-renamed"
            assertEquals(1, ProfileManager.update(profile))
            // select (selection write used by switch + first import)
            Settings.saveProfileSelection(profile.id)
            assertEquals(profile.id, Settings.selectedProfile)
            profile
        }
        withContext(Dispatchers.Main) {
            // delete + restore previous selection
            Settings.saveProfileSelection(previousSelection)
            assertEquals(1, ProfileManager.delete(created))
            assertTrue(ProfileManager.list().none { it.id == created.id })
        }
    }
}
