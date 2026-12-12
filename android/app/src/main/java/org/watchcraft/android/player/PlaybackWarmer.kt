package org.watchcraft.android.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * `warm(id)`: ask the server for the DASH manifest before anybody presses play.
 *
 * A cold manifest is the slow part of starting a video — the server extracts the format list, probes the
 * streams and builds the MPD, and `/api/video/{id}/manifest.mpd` retries that up to three times before it
 * answers. Doing it while the viewer is still reading the home screen is what turns "Preparing video" into
 * an instant start on the TV. The web player does the same in `frontend/src/lib/prefetch.ts`.
 *
 * What it does **not** do is fetch segments: only the manifest is requested and drained, so warming costs a
 * few kilobytes, not a video.
 *
 * Its four guards are the web player's, and they exist because [warm] is called on focus:
 *
 * - a video is warmed at most once ([warmed]), and never twice at once ([inFlight]);
 * - no more than one warm every [minGapMs], so moving along a row of cards does not become an extraction
 *   storm on the server ([force] is for the autoplay target, which is worth interrupting the gap for);
 * - every call returns immediately — the request runs on [scope], never on the caller's thread;
 * - [release] and the scope's cancellation abort an outstanding request, so no warm outlives the screen that
 *   asked for it.
 *
 * [now] and [fetch] are seams for the tests: the throttling is a decision over a clock, and the request is a
 * URL, so both can be asserted without a server.
 */
class PlaybackWarmer(
    private val sources: MediaSourceFactory,
    private val scope: CoroutineScope,
    private val minGapMs: Long = MIN_GAP_MS,
    private val now: () -> Long = System::currentTimeMillis,
    private val fetch: suspend (HttpUrl) -> Unit,
) {
    private val warmed = mutableSetOf<String>()
    private val inFlight = mutableMapOf<String, Job>()
    private var lastAt: Long? = null
    private var released = false

    /**
     * Warms [videoId] unless it is already warm, already in flight, or too soon after the last warm.
     *
     * Returns nothing on purpose: a warm is an optimisation, and a caller that had to await it would be
     * exactly the slow path this exists to avoid.
     */
    fun warm(videoId: String, force: Boolean = false) {
        if (released || videoId.isEmpty()) return
        if (videoId in warmed || videoId in inFlight) return
        val at = now()
        val last = lastAt
        if (!force && last != null && at - last < minGapMs) return
        lastAt = at
        val manifest = sources.dash(videoId).url
        val job = scope.launch {
            try {
                fetch(manifest)
                warmed += videoId
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A warm that fails costs nothing: the real load will ask again and report the error.
            } finally {
                inFlight.remove(videoId)
            }
        }
        inFlight[videoId] = job
    }

    /** Forgets what was warmed and aborts what is in flight. Called when the player is released. */
    fun release() {
        released = true
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
        warmed.clear()
    }

    /** The videos already warmed in this player's lifetime, for a test and for diagnostics. */
    fun warmed(): Set<String> = warmed.toSet()

    companion object {
        /** Four seconds between warms, the web player's `now - lastAt < 4000`. */
        const val MIN_GAP_MS = 4_000L

        /** How much of the manifest is read before the connection is handed back. */
        private const val DRAIN_BYTES = 512L * 1024

        /**
         * The production warmer: the app's own [OkHttpClient], so the request carries the session cookie and
         * `X-Profile-Id` exactly as every other call to the Hub does, and shares its connection pool.
         */
        fun forClient(
            client: OkHttpClient,
            sources: MediaSourceFactory,
            scope: CoroutineScope,
            now: () -> Long = System::currentTimeMillis,
        ): PlaybackWarmer = PlaybackWarmer(
            sources = sources,
            scope = scope,
            now = now,
            fetch = { url ->
                val request = Request.Builder().url(url).get().build()
                withContext(Dispatchers.IO) {
                    client.newCall(request).execute().use { response ->
                        // The server's own `Cache-Control: no-store` keeps this out of the disk cache, so the
                        // body is read and dropped: what was warmed is the server's work, not a local copy.
                        response.peekBody(DRAIN_BYTES).close()
                    }
                }
            },
        )
    }
}
