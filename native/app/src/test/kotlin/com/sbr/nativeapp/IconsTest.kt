package com.sbr.nativeapp

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class IconsTest {
    @Test fun onlyPlainHttpsUrlsAreAccepted() {
        assertEquals("https://example.com/a.png", validateIconUrl(" https://example.com/a.png "))
        assertNull(validateIconUrl("http://example.com/a.png"))
        assertNull(validateIconUrl("https://user:pass@example.com/a.png"))
        assertNull(validateIconUrl("https://example.com/a b.png"))
        assertNull(validateIconUrl(""))
        assertNull(validateIconUrl("not a url"))
        assertNull(validateIconUrl("https://example.com/" + "a".repeat(2048)))
    }

    @Test fun iconSetsBuildUrlsFromNames() {
        val qure = ICON_SETS.first { it.label == "Qure Color" }
        assertEquals(
            "https://raw.githubusercontent.com/Koolson/Qure/master/IconSet/Color/Hong_Kong.png",
            iconSetUrl(qure, "Hong_Kong"))
        assertEquals(iconSetUrl(qure, "Hong_Kong"), iconSetUrl(qure, "Hong_Kong.png"))
        assertNull(iconSetUrl(qure, ""))
        assertNull(iconSetUrl(qure, "../secret"))
        assertNull(iconSetUrl(qure, "a/b"))
        assertTrue(ICON_SETS.all { iconSetUrl(it, "Netflix") != null })
    }

    @Test fun tagNamesMatchIconNames() {
        assertEquals("Hong_Kong", iconNameForTag("🇭🇰 香港 01"))
        assertEquals("Hong_Kong", iconNameForTag("HK-专线"))
        assertEquals("United_States", iconNameForTag("美国节点"))
        assertEquals("Netflix", iconNameForTag("奈飞解锁"))
        assertEquals("DomesticMedia", iconNameForTag("国内媒体"))
        assertEquals("Domestic", iconNameForTag("国内网站"))
        assertEquals("Direct", iconNameForTag("国内直连组"))
        assertEquals("Hong_Kong", iconNameForTag("Hong Kong"))
        assertEquals("My-Node_1".replace("-", "_"), iconNameForTag("My-Node_1"))
        assertNull(iconNameForTag("我的自定义组"))
        assertNull(iconNameForTag("🚀🚀"))
    }

    @Test fun groupAndNodeTagsDoNotCollide() {
        assertNotEquals(iconPrefKey(IconKind.GROUP, "proxy"), iconPrefKey(IconKind.NODE, "proxy"))
        assertEquals("group:proxy", iconPrefKey(IconKind.GROUP, "proxy"))
    }

    @Test fun memoryCacheIsByteBoundedAndLru() {
        val cache = BoundedLru<String, Int>(100) { it.toLong() }
        cache.put("a", 60)
        cache.put("b", 60)
        assertNull(cache.get("a"))
        assertEquals(60, cache.get("b"))
        assertTrue(cache.bytes() <= 100)
        // Oversize entries are never stored and do not flush others.
        cache.put("huge", 101)
        assertNull(cache.get("huge"))
        assertEquals(60, cache.get("b"))
        // Access refreshes recency.
        val lru = BoundedLru<String, Int>(100) { it.toLong() }
        lru.put("a", 40); lru.put("b", 40)
        assertEquals(40, lru.get("a"))
        lru.put("c", 40)
        assertNull(lru.get("b"))
        assertEquals(40, lru.get("a"))
        // Replacing a key re-accounts its bytes.
        lru.put("a", 10)
        assertEquals(50, lru.bytes())
    }

    @Test fun diskCachePrunesOldestFirstAndKeepsNewFile() {
        val dir = Files.createTempDirectory("icon-cache").toFile()
        try {
            val old = File(dir, "old.img").apply { writeBytes(ByteArray(60)); setLastModified(1000) }
            val mid = File(dir, "mid.img").apply { writeBytes(ByteArray(60)); setLastModified(2000) }
            val keep = File(dir, "keep.img").apply { writeBytes(ByteArray(60)); setLastModified(500) }
            pruneIconDiskCache(dir, 120, keep = keep)
            assertFalse(old.exists())
            assertTrue(mid.exists())
            assertTrue(keep.exists())
            pruneIconDiskCache(dir, 10_000)
            assertTrue(mid.exists() && keep.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun cacheFileNamesAreStableAndSafe() {
        val name = iconCacheFileName("https://example.com/a.png")
        assertEquals(name, iconCacheFileName("https://example.com/a.png"))
        assertNotEquals(name, iconCacheFileName("https://example.com/b.png"))
        assertFalse(name.contains("/"))
        assertTrue(name.endsWith(".img"))
    }

    @Test fun firstLetterFallback() {
        assertEquals("香", iconFirstLetter("香港 01"))
        assertEquals("N", iconFirstLetter("netflix"))
        assertEquals("?", iconFirstLetter("🚀"))
    }
}
