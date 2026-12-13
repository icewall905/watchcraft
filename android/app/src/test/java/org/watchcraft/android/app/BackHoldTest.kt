package org.watchcraft.android.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackHoldTest {
    @Test
    fun aShortPressNeverFiresAndIsNotSwallowed() {
        val hold = BackHold(2_000)
        assertTrue(hold.down(0))
        assertFalse(hold.poll(500))
        assertFalse(hold.up())
        assertFalse(hold.holding)
    }

    @Test
    fun aLongPressFiresOnceAndSwallowsTheRelease() {
        val hold = BackHold(2_000)
        hold.down(1_000)
        assertFalse(hold.poll(2_999))
        assertTrue(hold.poll(3_000))
        assertFalse(hold.poll(3_500))
        assertTrue(hold.swallowing)
        assertTrue(hold.up())
        assertFalse(hold.swallowing)
    }

    @Test
    fun repeatsDoNotRestartTheClock() {
        val hold = BackHold(2_000)
        assertTrue(hold.down(0))
        assertFalse(hold.down(1_000))
        assertTrue(hold.poll(2_000))
    }

    @Test
    fun pollWithoutAPressIsFalse() {
        assertFalse(BackHold().poll(10_000))
        assertEquals(2_000L, BackHold.THRESHOLD_MS)
    }

    @Test
    fun cancelForgetsTheHold() {
        val hold = BackHold(2_000)
        hold.down(0)
        hold.cancel()
        assertFalse(hold.poll(5_000))
        assertFalse(hold.up())
    }
}
