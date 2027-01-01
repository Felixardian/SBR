package com.sbr.nativeapp

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class MotionTest {
    @Test fun rubberBandResistsAndNeverReachesDimension() {
        assertEquals(0f, rubberBand(0f, 300f), 0f)
        assertTrue(rubberBand(60f, 300f) < 60f)
        assertTrue(rubberBand(60f, 300f) > 0f)
        assertTrue(rubberBand(100_000f, 300f) < 300f)
        assertEquals(-rubberBand(120f, 300f), rubberBand(-120f, 300f), 0.001f)
        // Each extra pull moves less than the one before.
        val first = rubberBand(50f, 300f)
        val second = rubberBand(100f, 300f) - first
        val third = rubberBand(150f, 300f) - rubberBand(100f, 300f)
        assertTrue(first > second && second > third)
    }

    @Test fun flickProjectionCarriesThrough() {
        // Let go just short of halfway with speed: still snaps forward.
        assertTrue(projected(0.42f, 2.5f) > 0.5f)
        // Let go past halfway moving back: snaps back.
        assertTrue(projected(0.58f, -2.5f) < 0.5f)
        assertEquals(1f, projected(1f, 0f), 0f)
    }

    @Test fun navigationKindsFollowStackShape() {
        val home = listOf(Page.HOME)
        val proxy = listOf(Page.HOME, Page.PROXY)
        val detail = listOf(Page.HOME, Page.PROXY, Page.NODES)
        assertEquals(NavKind.TAB, navKind(Page.HOME, Page.PROXY, home, proxy))
        assertEquals(NavKind.TAB, navKind(Page.PROXY, Page.HOME, proxy, home))
        assertEquals(NavKind.PUSH, navKind(Page.PROXY, Page.NODES, proxy, detail))
        assertEquals(NavKind.POP, navKind(Page.NODES, Page.PROXY, detail, proxy))
        assertEquals(NavKind.POP, navKind(Page.NODES, Page.HOME, detail, home))
    }

    @Test fun springConstantsStayInIosRange() {
        for (spec in listOf(IosMotion.page, IosMotion.snap, IosMotion.control)) {
            assertTrue(spec.dampingRatio in 0.7f..0.95f)
            assertTrue(spec.stiffness in 200f..500f)
        }
        assertEquals(1f, IosMotion.pressIn.dampingRatio, 0f)
        assertTrue(abs(IosMotion.pressOut.dampingRatio - 0.66f) < 0.01f)
    }
}
