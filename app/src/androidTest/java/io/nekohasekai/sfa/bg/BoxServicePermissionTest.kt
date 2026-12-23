package io.nekohasekai.sfa.bg

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sbr.box.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Backend-only checks retained from the former Compose instrumentation suite. */
@RunWith(AndroidJUnit4::class)
class BoxServicePermissionTest {
    @Test
    fun packageRenamedToSbrBox() {
        assertEquals("com.sbr.box.rusttest", BuildConfig.APPLICATION_ID)
        assertTrue(BuildConfig.VERSION_CODE >= 1001)
    }

    @Test
    fun foregroundLocationDoesNotBlockWifiRules() {
        assertNull(BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            fineGranted = true, coarseGranted = false, backgroundGranted = false))
        assertNull(BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            fineGranted = false, coarseGranted = true, backgroundGranted = false))
        assertNull(BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            fineGranted = true, coarseGranted = true, backgroundGranted = true))
    }

    @Test
    fun missingLocationNamesTheMissingItem() {
        val none = BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            fineGranted = false, coarseGranted = false, backgroundGranted = false)
        assertNotNull(none)
        assertTrue(none!!.contains("始终允许"))
        val backgroundOnly = BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            fineGranted = false, coarseGranted = false, backgroundGranted = true)
        assertNotNull(backgroundOnly)
        assertTrue(backgroundOnly!!.contains("前台定位"))
        assertNull(BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.P, fineGranted = true,
            coarseGranted = false, backgroundGranted = false))
        assertNotNull(BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.P, fineGranted = false,
            coarseGranted = true, backgroundGranted = false))
    }
}
