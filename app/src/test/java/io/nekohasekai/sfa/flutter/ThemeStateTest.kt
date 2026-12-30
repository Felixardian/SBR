package io.nekohasekai.sfa.flutter

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ThemeStateTest {
    private val disk = mutableMapOf<String, Any>("color_style" to "soft", "accent" to 4)

    // Simulate losing all in-memory state between loads. Only apply() persists.
    private inline fun <reified T> fake(crossinline invoke: (Any, String, Array<out Any>?) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { obj, method, args ->
            invoke(obj, method.name, args)
        } as T

    private fun preferences(): SharedPreferences = fake { _, method, _ ->
        when (method) {
            "getAll" -> disk.toMap()
            "edit" -> {
                val pending = mutableMapOf<String, Any>()
                fake<SharedPreferences.Editor> { editor, op, args ->
                    when (op) {
                        "putInt", "putString", "putBoolean" -> {
                            pending[args!![0] as String] = args[1]
                            editor
                        }
                        "apply" -> { disk.putAll(pending); null }
                        else -> error(op)
                    }
                }
            }
            else -> error(method)
        }
    }

    @Test fun restoreUpgradeAndWrite() {
        ThemeState.load(preferences())
        assertEquals(4, ThemeState.snapshot()["accentIndex"])
        assertEquals("soft", ThemeState.snapshot()["colorStyle"])
        val changes = mapOf(
            "accentIndex" to 2,
            "colorStyle" to "tinted",
            "themeMode" to "dark",
            "pureBlack" to true,
            "customColor" to 0x117733,
            "bottomBar" to "fixed",
            "tabAnimation" to "fade",
            "glass" to "ultra",
            "filledIcons" to false,
            "font" to "mono",
            "textPercent" to 125,
            "followScale" to false,
        )
        ThemeState.update(changes)
        ThemeState.load(preferences())
        assertEquals(changes, ThemeState.snapshot())
        assertEquals(2, disk["accent"])
    }

    @Test fun invalidBatchNeverPartiallyWrites() {
        ThemeState.load(preferences())
        val before = disk.toMap()
        for (invalid in listOf("unknown" to true, "themeMode" to "day", "accentIndex" to 99, "colorStyle" to 1)) {
            assertThrows(IllegalArgumentException::class.java) {
                ThemeState.update(mapOf("accentIndex" to 1, invalid))
            }
            assertEquals(before, disk)
            assertEquals(4, ThemeState.snapshot()["accentIndex"])
        }
    }
}
