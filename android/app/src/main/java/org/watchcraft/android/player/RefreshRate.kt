package org.watchcraft.android.player

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Picks the display mode a film should play in, so its frames are shown evenly.
 *
 * A 23.976 fps film on a 60 Hz output repeats its frames 3, 2, 3, 2 times — the steady judder of a camera pan.
 * On a mode whose refresh rate is a whole multiple of the frame rate (23.976 Hz, or 47.952 Hz) every frame is shown
 * equally long. Only modes of the current resolution are considered: a switch must not change the picture size,
 * and the Chromecast offers each rate at 1080p already.
 */
object RefreshRate {
    /** One display mode, as `Display.Mode` describes it; plain values so the choice is unit-testable. */
    data class Mode(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

    /**
     * The mode to switch to for [fps] content, or `null` to stay on [current] (it already fits, nothing fits, or
     * the frame rate is unknown).
     *
     * Among the modes whose rate is a whole multiple of [fps] (within [TOLERANCE]) the highest is taken: 50 Hz
     * over 25 Hz keeps the menus drawn over the film smooth, and a film is shown just as evenly at either.
     */
    fun pick(modes: List<Mode>, current: Mode, fps: Double?): Mode? {
        if (fps == null || fps <= 1.0) return null
        if (fits(current.refreshRate, fps)) return null
        return modes
            .filter { it.width == current.width && it.height == current.height && fits(it.refreshRate, fps) }
            .maxByOrNull { it.refreshRate }
    }

    /** Whether [hz] shows every frame of [fps] content for the same number of refreshes. */
    fun fits(hz: Float, fps: Double): Boolean {
        val ratio = hz / fps
        val whole = ratio.roundToInt()
        return whole >= 1 && abs(ratio - whole) / whole < TOLERANCE
    }

    /** 0.1 %: tells 23.976 from 24 Hz (0.1 % apart) only just, which is the point — those two must not mix. */
    private const val TOLERANCE = 0.0008
}
