package org.watchcraft.android.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.player.RefreshRate.Mode

class RefreshRateTest {
    // The Chromecast with Google TV's 1080p modes on the projector, as `dumpsys display` lists them.
    private val modes = listOf(
        Mode(26, 1920, 1080, 59.94006f),
        Mode(27, 1920, 1080, 60.000004f),
        Mode(28, 1920, 1080, 50.0f),
        Mode(29, 1920, 1080, 29.97003f),
        Mode(30, 1920, 1080, 30.000002f),
        Mode(31, 1920, 1080, 25.0f),
        Mode(32, 1920, 1080, 23.976025f),
        Mode(33, 1920, 1080, 24.000002f),
        Mode(35, 1280, 720, 60.000004f),
    )
    private val sixty = modes[1]

    @Test
    fun aFilmGetsItsOwnRate() {
        assertEquals(32, RefreshRate.pick(modes, sixty, 23.976025)?.id)
        assertEquals(33, RefreshRate.pick(modes, sixty, 24.0)?.id)
    }

    @Test
    fun paleContentPrefersFiftyOverTwentyFive() {
        assertEquals(28, RefreshRate.pick(modes, sixty, 25.0)?.id)
    }

    @Test
    fun ntscVideoGoesToFiftyNineNinetyFour() {
        assertEquals(26, RefreshRate.pick(modes, sixty, 29.97)?.id)
        assertEquals(26, RefreshRate.pick(modes, sixty, 59.94)?.id)
    }

    @Test
    fun nothingChangesWhenTheCurrentModeFitsOrTheRateIsUnknown() {
        assertNull(RefreshRate.pick(modes, sixty, 30.0))
        assertNull(RefreshRate.pick(modes, sixty, 60.0))
        assertNull(RefreshRate.pick(modes, sixty, null))
        assertNull(RefreshRate.pick(modes, sixty, 0.0))
    }

    @Test
    fun theResolutionNeverChanges() {
        val hd = Mode(35, 1280, 720, 60.000004f)
        assertNull(RefreshRate.pick(modes, hd, 23.976))
    }

    @Test
    fun filmAndVideoRatesDoNotMix() {
        assertFalse(RefreshRate.fits(24.000002f, 23.976025))
        assertFalse(RefreshRate.fits(60.000004f, 23.976025))
        assertTrue(RefreshRate.fits(59.94006f, 29.97003))
    }
}
