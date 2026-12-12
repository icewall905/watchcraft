package org.watchcraft.android.ui.video

import android.view.KeyEvent

/**
 * One key of the watch screen, as a decision rather than a `KeyEvent`.
 *
 * This is the whole remote of the player screen, minus Back: Compose never sees `KEYCODE_BACK` (the
 * dispatcher in `androidx.activity` consumes it before the view tree), so Back is a `BackHandler` and is
 * documented where it is installed — see the table at the top of `WatchScreen.kt`.
 *
 * The remote's own menu/replay keys (TV sets send `KEYCODE_TV_*` for their hardware buttons that the app
 * cannot override) are deliberately absent: guessing at them would make a key do something the platform
 * says it does not.
 */
enum class WatchKey {
    /** `KEYCODE_DPAD_CENTER` / `KEYCODE_ENTER`: the D-pad's OK, a tap on a touchscreen. */
    ENTER,

    /** `KEYCODE_DPAD_LEFT`: back 10 s, or the scrubber's fine step while the scrubber has focus. */
    LEFT,

    /** `KEYCODE_DPAD_RIGHT`: forward 10 s, or the scrubber's fine step. */
    RIGHT,

    /** `KEYCODE_DPAD_UP`: focus traversal, and the way back into a hidden overlay. */
    UP,

    /** `KEYCODE_DPAD_DOWN`: focus traversal, and the way back into a hidden overlay. */
    DOWN,

    /** `KEYCODE_MEDIA_PLAY_PAUSE`, `KEYCODE_MEDIA_PLAY`, `KEYCODE_MEDIA_PAUSE`, `KEYCODE_HEADSETHOOK`. */
    PLAY_PAUSE,

    /** `KEYCODE_MEDIA_FAST_FORWARD`: the web player's `ff` scope key, 30 s. */
    FAST_FORWARD,

    /** `KEYCODE_MEDIA_REWIND`: the web player's `rw` scope key, 30 s. */
    REWIND,

    /** `KEYCODE_MEDIA_NEXT`: the first card of the up-next row, the web player's `next` scope key. */
    NEXT,

    /** `KEYCODE_MEDIA_PREVIOUS`: restart this video, the web player's `prev` scope key. */
    PREVIOUS,
    ;

    companion object {
        /**
         * The [WatchKey] for an Android key code, or `null` for a key the player leaves alone.
         *
         * The mapping is total over the keys in the table and identity-free everywhere else: an unmapped
         * key returns `null` and the caller does not consume it, so the shell, the focus engine and the
         * system keep whatever they do with it.
         */
        fun of(keyCode: Int): WatchKey? = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> ENTER
            KeyEvent.KEYCODE_DPAD_LEFT -> LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> UP
            KeyEvent.KEYCODE_DPAD_DOWN -> DOWN
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK,
            -> PLAY_PAUSE
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> FAST_FORWARD
            KeyEvent.KEYCODE_MEDIA_REWIND -> REWIND
            KeyEvent.KEYCODE_MEDIA_NEXT -> NEXT
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> PREVIOUS
            else -> null
        }
    }
}

/** What one [WatchKey] asks the screen to do, when it asks for anything. */
sealed interface WatchAction {
    /** Play, or pause: the D-pad's OK on the bare surface, and every media play/pause key. */
    data object TogglePlay : WatchAction

    /** Bring the controls back — the web's `poke()`. */
    data object ShowOverlay : WatchAction

    /** Move the playhead by [deltaMs], clamped to the video ([WatchKeys.seekTarget]). */
    data class SeekBy(val deltaMs: Long) : WatchAction

    /** Jump to the first up-next card. Only produced when there is one. */
    data object PlayNext : WatchAction

    /** Back to 0:00, the media-previous key (`seekTo(0)` in the web player's `prev` scope). */
    data object Restart : WatchAction
}

/**
 * Where the D-pad is, from the key map's point of view.
 *
 * The three values are the three behaviours the acceptance line names, and nothing else: the surface with
 * no controls on it, the controls, and the one control that owns Left/Right for itself.
 */
enum class WatchFocus {
    /** Nothing focused but the video surface: the overlay is hidden. */
    SURFACE,

    /** A button, a chip or a card — anything whose Left/Right is the player's. */
    CONTROLS,

    /** The scrubber itself: it consumes Left/Right before they bubble to the player. */
    SCRUBBER,
}

/** What the screen looks like to the key map at the moment a key arrives. */
data class WatchInput(
    /** Whether the overlay (or a menu or the detail panel, which imply it) is showing. */
    val overlay: Boolean = false,
    /** Which of the three places has focus. */
    val focus: WatchFocus = WatchFocus.SURFACE,
    /** Whether the up-next row has a first card, i.e. whether `NEXT` can do anything. */
    val hasNext: Boolean = false,
)

/**
 * The watch screen's key map, as a pure function — the acceptance line, executable.
 *
 * ```
 * | key                          | surface (overlay hidden)   | controls (overlay shown)             |
 * |------------------------------|----------------------------|--------------------------------------|
 * | DPAD CENTER / ENTER          | play/pause                 | the focused control (not ours)       |
 * | DPAD LEFT                    | −10 s + show overlay       | −10 s, except on the scrubber (−5 s) |
 * | DPAD RIGHT                   | +10 s + show overlay       | +10 s, except on the scrubber (+5 s) |
 * | DPAD UP / DOWN               | show overlay               | focus traversal (not ours)           |
 * | MEDIA PLAY/PAUSE, HEADSETHOOK| play/pause                 | play/pause                           |
 * | MEDIA FAST FORWARD           | +30 s                      | +30 s                                |
 * | MEDIA REWIND                 | −30 s                      | −30 s                                |
 * | MEDIA NEXT                   | next-up card 1             | next-up card 1                       |
 * | MEDIA PREVIOUS               | restart (0:00)             | restart (0:00)                       |
 * | BACK                         | leave the screen           | hide the overlay                     |
 * ```
 *
 * ### Why Left/Right cannot fight the scrubber
 *
 * The player-wide ±10 s is installed in the **bubble** phase (`Modifier.onKeyEvent` on the screen's root);
 * the scrubber's own ±5 s is in the same phase on the scrubber's node. Compose delivers a key to the
 * focused node first and to its ancestors only while nothing consumed it, so exactly one of the two
 * handles a press and the focused control always wins. The media keys — which must work whatever is focused,
 * including nothing — are the only ones in the capture phase (`onPreviewKeyEvent`).
 *
 * Returning `null` is "not ours": the caller does not consume the event, so OK reaches the focused button,
 * Up/Down reach Compose's focus traversal, and an unmapped key goes on to the system.
 */
object WatchKeys {
    /** The web player's `seekBy(±10)`. */
    const val SEEK_STEP_MS: Long = 10_000L

    /** The web player's media `ff`/`rw` scope keys, ±30 s. */
    const val SKIP_STEP_MS: Long = 30_000L

    /** What the scrubber moves by while it has focus: fine enough to land on a sentence. */
    const val SCRUB_STEP_MS: Long = 5_000L

    /** The action [key] asks for, or `null` to leave it to the focused control or the system. */
    fun action(key: WatchKey, input: WatchInput): WatchAction? = when (key) {
        // OK on a bare surface is play/pause; on the controls it belongs to the focused button, which
        // consumes it in its own handler long before this one is asked.
        WatchKey.ENTER -> if (input.focus == WatchFocus.SURFACE) WatchAction.TogglePlay else null

        // The one branch the scrubber's own handler makes unreachable — kept because it is the rule, not
        // an optimisation, and the unit test drives it directly.
        WatchKey.LEFT -> if (input.focus == WatchFocus.SCRUBBER) null else WatchAction.SeekBy(-SEEK_STEP_MS)

        WatchKey.RIGHT -> if (input.focus == WatchFocus.SCRUBBER) null else WatchAction.SeekBy(SEEK_STEP_MS)

        // With the overlay up these are focus traversal, which is Compose's; with it down there is nothing
        // to traverse, so they only bring the controls back.
        WatchKey.UP, WatchKey.DOWN -> if (input.overlay) null else WatchAction.ShowOverlay

        WatchKey.PLAY_PAUSE -> WatchAction.TogglePlay
        WatchKey.FAST_FORWARD -> WatchAction.SeekBy(SKIP_STEP_MS)
        WatchKey.REWIND -> WatchAction.SeekBy(-SKIP_STEP_MS)
        WatchKey.NEXT -> if (input.hasNext) WatchAction.PlayNext else null
        WatchKey.PREVIOUS -> WatchAction.Restart
    }

    /**
     * Where a seek of [deltaMs] from [positionMs] lands, clamped to the video.
     *
     * The upper bound is [CLAMP_SHORT_OF_END_MS] short of the duration, like `seekBy`'s
     * `clamp(t + d, 0, duration - 0.5)` in the web player: seeking onto the last frame ends the video, and a
     * viewer pressing Right twice should not be told their video is over.
     *
     * An unknown duration — before the first frame, or a live stream — has no end to clamp against, and the web
     * player does not seek at all then (`if (!duration) return`). So the playhead stays where it is rather than
     * being thrown at the end of a video whose length nobody knows yet.
     */
    fun seekTarget(positionMs: Long, deltaMs: Long, durationMs: Long): Long {
        if (durationMs <= 0) return positionMs.coerceAtLeast(0)
        val last = if (durationMs > CLAMP_SHORT_OF_END_MS) durationMs - CLAMP_SHORT_OF_END_MS else durationMs
        return (positionMs + deltaMs).coerceIn(0L, last)
    }

    /** Half a second, the web player's `duration - 0.5` guard. */
    const val CLAMP_SHORT_OF_END_MS: Long = 500L
}
