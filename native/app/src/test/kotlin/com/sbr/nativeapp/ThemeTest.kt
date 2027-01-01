package com.sbr.nativeapp

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.*
import org.junit.Test

class ThemeTest {
    private fun grey(c: Color) =
        kotlin.math.abs(c.red - c.green) < .01f && kotlin.math.abs(c.green - c.blue) < .01f

    @Test fun customColourDrivesPrimary() {
        val p = paletteFor(Appearance(accent = accents.size, customColor = 0x336699), dark = false)
        assertEquals(Color(0xFF336699), p.primary)
        // Near-white custom colours still get gradient stops below the card.
        val pale = paletteFor(Appearance(accent = accents.size, customColor = 0xFEFEFE), dark = false)
        assertTrue(pale.sky.luminance() < pale.card.luminance())
    }

    @Test fun presetAccentKeepsSeed() {
        val p = paletteFor(Appearance(accent = 0), dark = false)
        assertEquals(accents[0], p.primary)
        assertEquals(Color(0xFFC9E7F1), p.sky)
        assertEquals(Color(0xFFD9F1DF), p.sea)
    }

    @Test fun cardLighterThanPageEveryAccentAndStyle() {
        for (accent in accents.indices) for (style in ColorStyle.entries) {
            val p = paletteFor(Appearance(accent = accent, colorStyle = style), dark = false)
            assertTrue("accent=$accent style=$style",
                p.card.luminance() > p.sky.luminance())
        }
    }

    @Test fun tintedDeeperThanVividSoftPaler() {
        val vivid = paletteFor(Appearance(colorStyle = ColorStyle.VIVID), dark = false)
        val tinted = paletteFor(Appearance(colorStyle = ColorStyle.TINTED), dark = false)
        val soft = paletteFor(Appearance(colorStyle = ColorStyle.SOFT), dark = false)
        assertTrue(tinted.card.luminance() < vivid.card.luminance())
        assertTrue(soft.card.luminance() > vivid.card.luminance())
        assertTrue(tinted.sky.luminance() < vivid.sky.luminance())
        assertTrue(soft.sky.luminance() > vivid.sky.luminance())
    }

    @Test fun monochromeGreysEverything() {
        val p = paletteFor(Appearance(accent = 5, colorStyle = ColorStyle.MONOCHROME), dark = false)
        assertTrue(grey(p.primary)); assertTrue(grey(p.sky))
        assertTrue(grey(p.card)); assertTrue(grey(p.mint))
        assertTrue(grey(p.semantic(Tint.green)))
        val dark = paletteFor(Appearance(colorStyle = ColorStyle.MONOCHROME), dark = true)
        assertTrue(grey(dark.primary)); assertTrue(grey(dark.card))
    }

    @Test fun softDesaturatesSeedAndSemantic() {
        val vivid = paletteFor(Appearance(accent = 5), dark = false)
        val soft = paletteFor(Appearance(accent = 5, colorStyle = ColorStyle.SOFT), dark = false)
        fun spread(c: Color) = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
        assertTrue(spread(soft.primary) < spread(vivid.primary))
        assertTrue(spread(soft.semantic(Tint.green)) < spread(vivid.semantic(Tint.green)))
    }

    @Test fun darkPrimaryLightenedAndBlackStaysBlack() {
        val dark = paletteFor(Appearance(), dark = true)
        assertTrue(dark.primary.luminance() > accents[0].luminance())
        val black = paletteFor(Appearance(black = true), dark = true)
        assertEquals(Color.Black, black.sky)
        assertEquals(Color.Black, black.sea)
        assertTrue(black.card.luminance() > 0f)
    }
}
