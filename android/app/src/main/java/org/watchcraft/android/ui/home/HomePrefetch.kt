package org.watchcraft.android.ui.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * `warmLikely()` from `routes/+page.svelte`, as a coroutine: the hero and the first card of every row are asked
 * for **after** the first frame, one at a time, spaced out.
 *
 * The point of the class is what it refuses to do. It does not touch the network on the caller's thread, it
 * does not warm anything while the rows are still being mapped, and its spacing is deliberate — the same
 * reason the web spaces its warms by 3.5 s: every warm is a real YouTube extraction on the server, and firing
 * ten of them at once is how a Hub gets rate-limited for the whole household.
 *
 * [warm] is `PlayerController.warm(id)` (N-15), which returns immediately: the manifest request itself runs on
 * the player's own scope and is throttled there as well. Two guards, two layers, on purpose — this one keeps
 * the *screen* from queueing the work before it is drawn, and the warmer's keeps the *server* from being asked
 * twice for the same video.
 *
 * @param startDelayMs how long after the rows are published the first warm goes out. It is the frame budget's:
 *   the screen has been composed and measured by then, so a warm cannot be part of the first frame's cost.
 *   Long enough to be after the images too — a cold TV start spends its first second on the hero's still and
 *   the first row's, and an extraction competing with those is the stutter this avoids.
 * @param gapMs the pause between two warms. It must stay above
 *   [PlaybackWarmer.MIN_GAP_MS][org.watchcraft.android.player.PlaybackWarmer.MIN_GAP_MS] (4 s), or every warm
 *   after the first is dropped by the warmer as too soon and nothing is prefetched at all.
 */
class HomePrefetch(
    private val scope: CoroutineScope,
    private val warm: (String) -> Unit,
    private val startDelayMs: Long = START_DELAY_MS,
    private val gapMs: Long = GAP_MS,
) {
    private var job: Job? = null

    /**
     * Replaces whatever was scheduled with warms for [ids], in order.
     *
     * A reload of the feed supersedes the previous plan — the ids of the rows a viewer is *no longer* looking at
     * are the ones least worth extracting. An empty list cancels and schedules nothing.
     */
    fun schedule(ids: List<String>) {
        cancel()
        if (ids.isEmpty()) return
        job = scope.launch {
            delay(startDelayMs)
            ids.forEachIndexed { index, id ->
                if (index > 0) delay(gapMs)
                warm(id)
            }
        }
    }

    /** Drops the plan: the screen is going away, or the feed it was built from is. */
    fun cancel() {
        job?.cancel()
        job = null
    }

    companion object {
        /**
         * A second and a half: after Compose's first frame, after the hero's still has been requested, and
         * before a viewer who read the hero could have reached Play.
         */
        const val START_DELAY_MS = 1_500L

        /**
         * 4.5 s between two warms: [PlaybackWarmer.MIN_GAP_MS][org.watchcraft.android.player.PlaybackWarmer.MIN_GAP_MS]
         * plus a margin, so the player's own throttle never swallows one of ours.
         */
        const val GAP_MS = 4_500L
    }
}
