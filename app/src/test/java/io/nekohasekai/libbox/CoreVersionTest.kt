package io.nekohasekai.libbox

import com.sbr.box.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreVersionTest {
    @Test fun versionReadsBuildMetadataWithoutAnInstalledNativeLibrary() {
        assertTrue(BuildConfig.CORE_VERSION_NAME.isNotBlank())
        repeat(2) { assertEquals(BuildConfig.CORE_VERSION_NAME, Libbox.version()) }
    }
}
