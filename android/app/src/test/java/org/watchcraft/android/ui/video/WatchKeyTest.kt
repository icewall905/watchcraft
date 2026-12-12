package org.watchcraft.android.ui.video

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The watch screen's key map, one assertion per row of the table in `WatchScreen.kt` — which is the ticket's
 * acceptance line: "all remote keys (DPAD, media keys, Back hides overlay then exits)".
 *
 * Back is not here on purpose: it never reaches a key handler (the `OnBackPressedDispatcher` takes it first), so
 * its order — menu, details, overlay, exit — is `WatchScreen`'s `BackHandler` and is exercised on the device.
 */
class WatchKeyTest {

    private val surface = WatchInput(overlay = false, focus = WatchFocus.SURFACE)
    private val controls = WatchInput(overlay = true, focus = WatchFocus.CONTROLS)
    private val scrubber = WatchInput(overlay = true, focus = WatchFocus.SCRUBBER)

    // ---- the remote's codes map onto the map's keys ------------------------------------------------

    @Test
    fun `the d-pad and enter map to their keys`() {
        assertEquals(WatchKey.ENTER, WatchKey.of(KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(WatchKey.ENTER, WatchKey.of(KeyEvent.KEYCODE_ENTER))
        assertEquals(WatchKey.ENTER, WatchKey.of(KeyEvent.KEYCODE_NUMPAD_ENTER))
        assertEquals(WatchKey.LEFT, WatchKey.of(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(WatchKey.RIGHT, WatchKey.of(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(WatchKey.UP, WatchKey.of(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(WatchKey.DOWN, WatchKey.of(KeyEvent.KEYCODE_DPAD_DOWN))
    }

    @Test
    fun `every media key the ticket names maps to its key`() {
        assertEquals(WatchKey.PLAY_PAUSE, WatchKey.of(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(WatchKey.PLAY_PAUSE, WatchKey.of(KeyEvent.KEYCODE_MEDIA_PLAY))
        assertEquals(WatchKey.PLAY_PAUSE, WatchKey.of(KeyEvent.KEYCODE_MEDIA_PAUSE))
        assertEquals(WatchKey.PLAY_PAUSE, WatchKey.of(KeyEvent.KEYCODE_HEADSETHOOK))
        assertEquals(WatchKey.FAST_FORWARD, WatchKey.of(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
        assertEquals(WatchKey.REWIND, WatchKey.of(KeyEvent.KEYCODE_MEDIA_REWIND))
        assertEquals(WatchKey.NEXT, WatchKey.of(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertEquals(WatchKey.PREVIOUS, WatchKey.of(KeyEvent.KEYCODE_MEDIA_PREVIOUS))
    }

    @Test
    fun `an unmapped key is left to the system`() {
        assertNull(WatchKey.of(KeyEvent.KEYCODE_VOLUME_UP))
        assertNull(WatchKey.of(KeyEvent.KEYCODE_A))
        assertNull(WatchKey.of(KeyEvent.KEYCODE_TV_INPUT))
    }

    // ---- with the overlay hidden, the surface is the remote ---------------------------------------

    @Test
    fun `OK on a bare surface is play or pause`() {
        assertEquals(WatchAction.TogglePlay, WatchKeys.action(WatchKey.ENTER, surface))
    }

    @Test
    fun `left and right seek ten seconds and bring the controls back`() {
        assertEquals(WatchAction.SeekBy(-WatchKeys.SEEK_STEP_MS), WatchKeys.action(WatchKey.LEFT, surface))
        assertEquals(WatchAction.SeekBy(WatchKeys.SEEK_STEP_MS), WatchKeys.action(WatchKey.RIGHT, surface))
    }

    @Test
    fun `up and down only wake the controls`() {
        assertEquals(WatchAction.ShowOverlay, WatchKeys.action(WatchKey.UP, surface))
        assertEquals(WatchAction.ShowOverlay, WatchKeys.action(WatchKey.DOWN, surface))
    }

    // ---- with the overlay shown, the focused control is the remote --------------------------------

    @Test
    fun `OK belongs to the focused control once the controls are up`() {
        assertNull(WatchKeys.action(WatchKey.ENTER, controls))
    }

    @Test
    fun `up and down are focus traversal once the controls are up`() {
        assertNull(WatchKeys.action(WatchKey.UP, controls))
        assertNull(WatchKeys.action(WatchKey.DOWN, controls))
    }

    @Test
    fun `left and right still seek ten seconds from a button`() {
        assertEquals(WatchAction.SeekBy(-WatchKeys.SEEK_STEP_MS), WatchKeys.action(WatchKey.LEFT, controls))
        assertEquals(WatchAction.SeekBy(WatchKeys.SEEK_STEP_MS), WatchKeys.action(WatchKey.RIGHT, controls))
    }

    // ---- the one control that owns Left and Right for itself --------------------------------------

    @Test
    fun `the scrubber keeps left and right away from the player-wide seek`() {
        assertNull(WatchKeys.action(WatchKey.LEFT, scrubber))
        assertNull(WatchKeys.action(WatchKey.RIGHT, scrubber))
    }

    @Test
    fun `the scrubber's step is finer than the seek step`() {
        assertEquals(5_000L, WatchKeys.SCRUB_STEP_MS)
        assertEquals(10_000L, WatchKeys.SEEK_STEP_MS)
        // The two steps must not collide, or "on the bar" and "on a button" would feel identical.
        assertNotEquals(WatchKeys.SCRUB_STEP_MS, WatchKeys.SEEK_STEP_MS)
    }

    // ---- media keys work whatever is focused -----------------------------------------------------

    @Test
    fun `media play and pause toggles from every focus position`() {
        for (input in listOf(surface, controls, scrubber)) {
            assertEquals(WatchAction.TogglePlay, WatchKeys.action(WatchKey.PLAY_PAUSE, input))
        }
    }

    @Test
    fun `media fast forward and rewind skip thirty seconds`() {
        assertEquals(WatchAction.SeekBy(30_000L), WatchKeys.action(WatchKey.FAST_FORWARD, controls))
        assertEquals(WatchAction.SeekBy(-30_000L), WatchKeys.action(WatchKey.REWIND, controls))
    }

    @Test
    fun `media next plays the first up-next card only when there is one`() {
        assertEquals(WatchAction.PlayNext, WatchKeys.action(WatchKey.NEXT, controls.copy(hasNext = true)))
        assertNull(WatchKeys.action(WatchKey.NEXT, controls.copy(hasNext = false)))
        assertNull(WatchKeys.action(WatchKey.NEXT, surface.copy(hasNext = false)))
    }

    @Test
    fun `media previous restarts the video`() {
        assertEquals(WatchAction.Restart, WatchKeys.action(WatchKey.PREVIOUS, controls))
        assertEquals(WatchAction.Restart, WatchKeys.action(WatchKey.PREVIOUS, surface))
    }

    // ---- seeking never leaves the video ----------------------------------------------------------

    @Test
    fun `a seek is clamped at the start`() {
        assertEquals(0L, WatchKeys.seekTarget(positionMs = 2_000, deltaMs = -10_000, durationMs = 600_000))
    }

    @Test
    fun `a seek stops half a second short of the end`() {
        assertEquals(
            599_500L,
            WatchKeys.seekTarget(positionMs = 599_000, deltaMs = 10_000, durationMs = 600_000),
        )
    }

    @Test
    fun `a seek inside the video lands where it was asked to`() {
        assertEquals(125_000L, WatchKeys.seekTarget(positionMs = 115_000, deltaMs = 10_000, durationMs = 600_000))
    }

    @Test
    fun `an unknown duration leaves the playhead where it is`() {
        // Before the first frame `Player.duration` is C.TIME_UNSET, which the view model reports as 0; a live
        // stream is 0 too. The web player does not seek at all in that moment, so neither does this.
        assertEquals(4_000L, WatchKeys.seekTarget(positionMs = 4_000, deltaMs = 10_000, durationMs = 0))
        assertEquals(0L, WatchKeys.seekTarget(positionMs = -1, deltaMs = -10_000, durationMs = 0))
    }
}
