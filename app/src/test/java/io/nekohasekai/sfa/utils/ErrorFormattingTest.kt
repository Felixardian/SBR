package io.nekohasekai.sfa.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorFormattingTest {
    @Test
    fun geolocationRuleSetErrorIsNotReportedAsLocationPermission() {
        val text = friendlyError(
            IllegalStateException("download rule-set geosite-geolocation-!cn: dial tcp: i/o timeout"),
            "启动失败",
        )
        assertFalse(text.contains("定位权限"))
        assertTrue(text.contains("geosite-geolocation-!cn"))
    }

    @Test
    fun realLocationPermissionErrorStillMapped() {
        val text = friendlyError(IllegalStateException("location permission denied"), "启动失败")
        assertTrue(text.contains("定位权限"))
    }

    @Test
    fun moduleSubstringIsNotReportedAsModuleFormat() {
        val text = friendlyError(IllegalStateException("kernel module load failed"), "启动失败")
        assertFalse(text.contains("模块内容格式"))
    }

    @Test
    fun friendlyErrorKeepsCause() {
        val text = friendlyError(IllegalStateException("outbound not found: direct"), "保存失败")
        assertTrue(text.contains("保存失败"))
        assertTrue(text.contains("outbound not found: direct"))
    }
}
