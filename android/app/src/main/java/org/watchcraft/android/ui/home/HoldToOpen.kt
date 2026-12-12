package org.watchcraft.android.ui.home

/**
 * "Press and hold OK on a card to open its menu", as a decision over key timings — no Compose, no Android, so
 * it is unit-tested on the JVM with a clock the test owns.
 *
 * The gesture is the ticket's "long-press/menu", and it is not optional on the target device: the Google TV
 * remote has no MENU button, so holding the D-pad centre is the only long press a viewer can make. The screen
 * still listens for a physical MENU key as well, for the remotes that have one.
 *
 * What makes it non-trivial is that a held OK also looks like a click: the card's `clickable` fires on the key
 * *up*. So the sequence is
 *
 * 1. down: [down] starts the hold,
 * 2. the screen's ticker asks [elapsed] once the threshold has passed and calls [opened] when it acts,
 * 3. up: [up] reports whether the release must be swallowed, which is how a long press opens the menu instead
 *    of the player.
 *
 * Auto-repeat key-downs arrive while the key is held; [down] returns `false` for those, so the hold is timed
 * from the first press and not from the last repeat.
 *
 * @param thresholdMs how long a press must last to be a long press. 600 ms is the platform's own long-press
 *   feel (`ViewConfiguration.getLongPressTimeout` is 500 ms) with a little room for a TV remote's latency.
 */
class HoldToOpen(private val thresholdMs: Long = THRESHOLD_MS) {

    private var startedAt: Long? = null
    private var acted = false

    /** Whether a press is in progress. */
    val holding: Boolean get() = startedAt != null

    /**
     * A key down at [now]: `true` when it starts a hold, `false` when a hold is already running (a repeat).
     */
    fun down(now: Long): Boolean {
        if (startedAt != null) return false
        startedAt = now
        acted = false
        return true
    }

    /** Whether the press that started at [down] has lasted [thresholdMs] by [now] and should open the menu. */
    fun elapsed(now: Long): Boolean {
        val start = startedAt ?: return false
        return now - start >= thresholdMs
    }

    /** The menu was opened: the release is no longer a click. */
    fun opened() {
        if (startedAt != null) acted = true
    }

    /** The key up: `true` when the press already opened the menu and the click must be swallowed. */
    fun up(): Boolean {
        val swallowed = acted
        cancel()
        return swallowed
    }

    /** Forget the press: a cancelled key, the screen going away, the menu opening from somewhere else. */
    fun cancel() {
        startedAt = null
        acted = false
    }

    companion object {
        /** 600 ms: `ViewConfiguration.getLongPressTimeout()` is 500 ms, plus a TV remote's latency. */
        const val THRESHOLD_MS = 600L
    }
}
