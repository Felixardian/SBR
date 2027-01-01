package com.sbr.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Test

class IconsTest {
    @Test fun firstLetterFallback() {
        assertEquals("香", iconFirstLetter("香港 01"))
        assertEquals("N", iconFirstLetter("netflix"))
        assertEquals("?", iconFirstLetter("🚀"))
    }
}
