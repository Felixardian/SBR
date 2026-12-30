package io.nekohasekai.sfa.flutter

import androidx.lifecycle.ViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PageModelTest {
    class Probe : ViewModel() {
        var clears = 0
        override fun onCleared() { clears++ }
    }

    @Test fun inactiveAndRepeatedStopsNeverInstantiateOrClearTwice() {
        val page = PageModel(Probe::class.java)
        page.release()
        assertNull(page.current)
        val first = page.acquire()
        assertSame(first, page.acquire())
        page.release()
        page.release()
        assertNull(page.current)
        assertEquals(1, first.clears)
        assertNotSame(first, page.acquire())
        page.release()
    }
}
