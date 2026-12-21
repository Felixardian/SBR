package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sbr.box.BuildConfig
import io.nekohasekai.libbox.Libbox
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.13: full audit fix pass. Regression anchors for the two
 * user-visible P0s: friendlyError substring mis-mapping and config
 * parse failure silently overwriting the whole config.
 */
@RunWith(AndroidJUnit4::class)
class Compose13Test {

    @Test
    fun versionBumped() {
        assertTrue(BuildConfig.VERSION_CODE >= 14)
    }

    @Test
    fun geolocationRuleSetErrorIsNotReportedAsLocationPermission() {
        // The reported bug: default config rule-set
        // "geosite-geolocation-!cn" contains "location", so any download
        // failure was shown as 需要定位权限.
        val text = friendlyError(
            IllegalStateException("download rule-set geosite-geolocation-!cn: dial tcp: i/o timeout"),
            "启动失败",
        )
        assertFalse(text.contains("定位权限"))
        assertTrue(text.contains("geosite-geolocation-!cn"))
    }

    @Test
    fun realLocationPermissionErrorStillMapped() {
        val text = friendlyError(
            IllegalStateException("location permission denied"),
            "启动失败",
        )
        assertTrue(text.contains("定位权限"))
    }

    @Test
    fun moduleSubstringIsNotReportedAsModuleFormat() {
        val text = friendlyError(
            IllegalStateException("kernel module load failed"),
            "启动失败",
        )
        assertFalse(text.contains("模块内容格式"))
    }

    @Test
    fun friendlyErrorKeepsCause() {
        val message = friendlyError(
            IllegalStateException("outbound not found: direct"), "保存失败",
        )
        assertTrue(message.contains("保存失败"))
        assertTrue(message.contains("outbound not found: direct"))
    }

    @Test
    fun legacyProcessingSectionsStrippedAtRuntimeOnly() {
        // MitM/modules/scripts/rewrite are deleted: a legacy profile
        // keeps its saved content, but the kernel-facing copy drops
        // the four experimental sections and keeps everything else.
        val legacy = """{"experimental":{"modules":[{"enabled":true}],"mitm":{"enabled":true,"hosts":["a.example.com"]},"http_rewrite":{"enabled":true},"scripts":{"enabled":true},"clash_api":{"default_mode":"Rule"}},"outbounds":[{"type":"direct","tag":"direct"}]}"""
        val stripped = JSONObject(Libbox.stripRemovedProcessingSections(legacy))
        val experimental = stripped.getJSONObject("experimental")
        assertFalse(experimental.has("modules"))
        assertFalse(experimental.has("mitm"))
        assertFalse(experimental.has("http_rewrite"))
        assertFalse(experimental.has("scripts"))
        assertEquals("Rule", experimental.getJSONObject("clash_api").getString("default_mode"))
        assertEquals(1, stripped.getJSONArray("outbounds").length())
        // No removed sections: byte-for-byte passthrough.
        val clean = """{"experimental":{"clash_api":{}}}"""
        assertEquals(clean, Libbox.stripRemovedProcessingSections(clean))
    }

    @Test
    fun parseFailureIsMarkedNotEmptyConfig() {
        val bad = parseConfig("{not json")
        assertNotNull(bad.parseError)
        val good = parseConfig("""{"outbounds":[{"type":"direct","tag":"direct"}]}""")
        assertNull(good.parseError)
    }
}
