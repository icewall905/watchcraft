package org.watchcraft.android.player

/**
 * Where a video starts playing, from the progress the server remembers for this profile.
 *
 * The rule is the web player's, in one place so it can be asserted: a video picked up again after a minute
 * continues where it stopped, and one that was left in its first seconds starts over. Resuming 2.4 seconds
 * in only shows the opening frame again — the viewer wanted the video, not the last thing they saw.
 */
object ResumePoint {
    /** Below this, a saved position is treated as "not started": the web player compares against 5 seconds. */
    const val MIN_RESUME_MS = 5_000L

    /**
     * [positionS] — `VideoDetail.history.position_s`, in seconds — as a playback start in milliseconds.
     *
     * `0` for a finished video (watching it again means from the top, which is also why the web player
     * restarts its history row), for no history at all, for a position under [MIN_RESUME_MS], and for the
     * nonsense a stale row can hold: a negative, an infinite or a NaN position all mean "start over".
     */
    fun of(positionS: Double?, finished: Boolean): Long {
        if (finished || positionS == null) return 0
        if (!positionS.isFinite() || positionS <= 0) return 0
        val ms = (positionS * 1_000.0).toLong()
        return if (ms < MIN_RESUME_MS) 0 else ms
    }
}
