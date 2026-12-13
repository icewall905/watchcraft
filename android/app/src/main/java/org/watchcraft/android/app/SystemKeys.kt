package org.watchcraft.android.app

/**
 * The remote-only way into the System sheet, as a decision over key timings — no Android, so it is unit-tested
 * on the JVM with a clock the test owns (the same shape as `ui/home/HoldToOpen`).
 *
 * The device is the television's home app and its remote has no way into Android settings, so a hold on Back has
 * to work *on every screen*, including the ones whose own code owns Back (the WebView, the player). The activity
 * therefore sees the key first and lets it through untouched; this class only watches the clock:
 *
 * 1. Back down: [down] starts the hold (auto-repeats are ignored, so the hold is timed from the first press),
 * 2. a timer, or an auto-repeat, asks [poll]; once [thresholdMs] has passed it answers `true` exactly once,
 * 3. Back up: [up] says whether the hold completed — the release must then be swallowed (the platform would
 *    otherwise treat it as a Back press and pop a route) and is the moment the sheet opens.
 *
 * A short press never sets [fired], so its down and up reach the app exactly as they did before this existed.
 *
 * @param thresholdMs how long Back must be held. 2 s is far above the platform's long-press (500 ms) on purpose:
 *   a viewer who rests a thumb on Back while a video buffers must not land in the system sheet.
 */
class BackHold(private val thresholdMs: Long = THRESHOLD_MS) {

    private var startedAt: Long? = null
    private var fired = false

    /** Whether Back is down right now. */
    val holding: Boolean get() = startedAt != null

    /** Whether this hold reached the threshold, so repeats and the release belong to nobody else. */
    val swallowing: Boolean get() = fired

    /** A Back down at [now]; `true` when it starts a hold, `false` for an auto-repeat of one already running. */
    fun down(now: Long): Boolean {
        if (startedAt != null) return false
        startedAt = now
        fired = false
        return true
    }

    /** `true` once, when the hold that started at [down] has lasted [thresholdMs] by [now]. */
    fun poll(now: Long): Boolean {
        val start = startedAt ?: return false
        if (fired || now - start < thresholdMs) return false
        fired = true
        return true
    }

    /** Back up: `true` when the hold reached the threshold: open the sheet and keep the release from the app. */
    fun up(): Boolean {
        val swallowed = fired
        cancel()
        return swallowed
    }

    /** Forget the press: the window lost focus, the activity paused. */
    fun cancel() {
        startedAt = null
        fired = false
    }

    companion object {
        const val THRESHOLD_MS = 2_000L
    }
}
