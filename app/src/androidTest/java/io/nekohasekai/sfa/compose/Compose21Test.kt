package io.nekohasekai.sfa.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sbr.box.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** compose.22: iOS tokens, squircle 28, liquid-glass bottom bar restored. */
@RunWith(AndroidJUnit4::class)
class Compose21Test {

    @Test
    fun versionCode22() {
        // rust-core branch: independent versionCode line (1001+).
        assertEquals(1019, BuildConfig.VERSION_CODE)
    }

    @Test
    fun iosTokensMatchPreview() {
        assertEquals(28.dp, IosTokens.cardRadius)
        assertEquals(28.dp, IosTokens.tileRadius)
        assertEquals(20.dp, IosTokens.cardPadding)
        assertEquals(14.dp, IosTokens.cardSpacing)
        assertEquals(34.sp, IosTokens.largeTitle)
        assertEquals(20.sp, IosTokens.cardTitle)
        assertEquals(16.sp, IosTokens.rowTitle)
        assertEquals(13.sp, IosTokens.secondaryText)
        assertEquals(Color(0xFFF0F7FA), IosTokens.lightBackground)
        assertEquals(Color(0xCCFFFFFF), IosTokens.lightCard)
        assertEquals(Color.Black, IosTokens.darkBackground)
        assertEquals(Color(0xFF1C1C1E), IosTokens.darkCard)
    }

    @Test
    fun bottomBarLiquidRestored() {
        ThemeState.updateBottomBarStyle("liquid")
        assertEquals("liquid", ThemeState.bottomBarStyle)
        ThemeState.updateBottomBarStyle("floating")
        assertEquals("floating", ThemeState.bottomBarStyle)
        ThemeState.updateBottomBarStyle("edge")
        assertEquals("edge", ThemeState.bottomBarStyle)
        ThemeState.updateBottomBarStyle("liquid")
    }
}
