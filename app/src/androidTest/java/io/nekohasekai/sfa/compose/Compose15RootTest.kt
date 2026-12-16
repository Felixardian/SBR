package io.nekohasekai.sfa.compose

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sbr.box.BuildConfig
import io.nekohasekai.sfa.flutter.RootCaInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.15 root CA: manager detection without su, install/remove script
 * contract (APEX tmpfs copy, original+1 count verification with rollback,
 * nsenter into init/Zygote/app namespaces, boot module, public key only).
 * Real root mounting needs a rooted device and is not exercised here.
 */
@RunWith(AndroidJUnit4::class)
class Compose15RootTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun asset(name: String): String =
        context.assets.open("mitm-ca/$name").bufferedReader().readText()

    @Test
    fun versionIs18() {
        assertTrue(BuildConfig.VERSION_CODE >= 19)
    }

    @Test
    fun detectsManagersWithoutSu() {
        assertEquals(
            RootCaInstaller.Manager.MAGISK,
            RootCaInstaller.detectManager(
                context,
                packageInstalled = { it == "com.topjohnwu.magisk" },
                pathExists = { false },
            ),
        )
        assertEquals(
            RootCaInstaller.Manager.KERNELSU,
            RootCaInstaller.detectManager(
                context,
                packageInstalled = { it == "me.weishu.kernelsu" },
                pathExists = { false },
            ),
        )
        assertEquals(
            RootCaInstaller.Manager.APATCH,
            RootCaInstaller.detectManager(
                context,
                packageInstalled = { false },
                pathExists = { it == "/data/adb/ap" },
            ),
        )
        assertEquals(
            null,
            RootCaInstaller.detectManager(
                context,
                packageInstalled = { false },
                pathExists = { false },
            ),
        )
    }

    @Test
    fun injectVerifiesCountAndRollsBack() {
        val inject = asset("inject.sh")
        assertTrue(inject.contains("/apex/com.android.conscrypt/cacerts"))
        assertTrue(inject.contains("mount -t tmpfs"))
        assertTrue(inject.contains("mount --bind"))
        assertTrue(inject.contains("original_count + 1"))
        assertTrue(inject.contains("count-mismatch"))
        assertTrue(inject.contains("umount \"\$target\""))
        assertTrue(inject.contains("nsenter --mount"))
        assertTrue(inject.contains("zygote zygote64"))
        assertTrue(inject.contains("visit_pid 1"))
        assertFalse(inject.contains("PRIVATE KEY"))
    }

    @Test
    fun installGeneratesBootModuleAndRollsBack() {
        val install = asset("install.sh")
        assertTrue(install.contains("Magisk"))
        assertTrue(install.contains("KernelSU"))
        assertTrue(install.contains("APatch"))
        assertTrue(install.contains("/data/adb/modules/sbr_mitm_ca"))
        assertTrue(install.contains("legacy=/data/adb/modules/bbox_mitm_ca"))
        assertTrue(install.contains("post-fs-data.sh"))
        assertTrue(install.contains("service.sh"))
        assertTrue(install.contains("证书数量校验失败"))
        assertTrue(install.contains("已回滚"))
        assertTrue(install.contains("PRIVATE KEY"))
        assertTrue(install.contains("SBR_ROOT_OK="))
    }

    @Test
    fun removeRestoresStores() {
        val remove = asset("remove.sh")
        assertTrue(remove.contains("legacy=/data/adb/modules/bbox_mitm_ca"))
        assertTrue(remove.contains("zygote zygote64"))
        assertTrue(remove.contains("visit_pid 1"))
        assertTrue(remove.contains("nsenter --mount"))
        assertTrue(remove.contains("mount_type"))
        assertTrue(remove.contains("tmpfs"))
        assertTrue(remove.contains("before - 1"))
        assertTrue(remove.contains("rm -rf \"\$target\""))
        assertTrue(remove.contains("SBR_ROOT_OK="))
    }

    @Test
    fun parsesSuResultsInChinese() {
        val ok = RootCaInstaller.parseResult(
            0,
            "SBR_ROOT_MANAGER=KernelSU\nsummary: ready=3\nSBR_ROOT_OK=已安装\n",
        )
        assertTrue(ok.ok)
        assertEquals("KernelSU", ok.manager)
        val denied = RootCaInstaller.parseResult(1, "Permission denied")
        assertFalse(denied.ok)
        assertTrue(denied.message.contains("su"))
        assertTrue(denied.message.contains("手动引导"))
        val mismatch = RootCaInstaller.parseResult(
            1,
            "SBR_ROOT_ERROR=证书数量校验失败（应为原证书数+1），已回滚，未安装 SBR CA\n",
        )
        assertFalse(mismatch.ok)
        assertTrue(mismatch.message.contains("回滚"))
    }
}
