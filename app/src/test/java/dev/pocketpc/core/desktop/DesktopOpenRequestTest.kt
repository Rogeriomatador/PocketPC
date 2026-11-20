package dev.pocketpc.core.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopOpenRequestTest {
    @Test
    fun extractsTheFirstWebAddressFromSharedText() {
        assertEquals(
            "https://example.com/a?b=1",
            firstWebAddress("Veja isto: https://example.com/a?b=1."),
        )
        assertEquals(
            "http://x.org",
            firstWebAddress("(http://x.org) e https://y.org"),
        )
    }

    @Test
    fun ignoresTextWithoutWebAddresses() {
        assertNull(firstWebAddress(null))
        assertNull(firstWebAddress("   "))
        assertNull(firstWebAddress("ftp://x.org file:///sdcard/a"))
    }
}
