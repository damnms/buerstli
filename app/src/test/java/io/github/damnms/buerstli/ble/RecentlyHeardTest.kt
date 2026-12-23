package io.github.damnms.buerstli.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentlyHeardTest {
    private val recent = RecentlyHeard(forMs = 10_000)

    @Test
    fun `what is repeated all the time is new only once`() {
        assertTrue(recent.isNew("a", 0))
        for (t in 1_000L..60_000L step 1_000L) assertFalse(recent.isNew("a", t))
    }

    @Test
    fun `switching back and forth isn't new`() {
        assertTrue(recent.isNew("a", 0))
        assertTrue(recent.isNew("b", 100))
        assertFalse(recent.isNew("a", 200))
        assertFalse(recent.isNew("b", 300))
    }

    @Test
    fun `after a while it is new again`() {
        assertTrue(recent.isNew("a", 0))
        assertTrue(recent.isNew("b", 5_000))
        assertTrue(recent.isNew("a", 10_001))
    }
}
