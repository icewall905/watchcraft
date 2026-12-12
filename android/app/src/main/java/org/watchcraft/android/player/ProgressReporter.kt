package org.watchcraft.android.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.watchcraft.android.model.HistoryIn
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.HistorySaved
import kotlin.math.floor

/**
 * The player's `POST /api/history` heartbeat: every 10 seconds while playing, and once more when playback
 * pauses or stops.
 *
 * Three rules, and they are the whole class:
 *
 * 1. **Never two at a time.** Every save goes through one worker coroutine reading one channel, so
 *    concurrency is structural rather than a flag someone can forget to clear. A burst (a tick that lands
 *    while the previous save is still on the wire, or a pause right after) is coalesced to the newest
 *    position instead of queueing up posts for positions the viewer has already left.
 * 2. **Never outlives its player.** [release] cancels the worker, the ticker and the channel; the only
 *    scope this class runs on is the one the caller passes, and [PlayerController] cancels that one in
 *    `onDestroy`. A report can therefore never touch a released `ExoPlayer`.
 * 3. **Cheap when nothing happened.** A save is skipped below one second of position, like
 *    `saveHistory`'s `if (pos < 1 && !finished) return`, so opening a video and backing out immediately
 *    writes nothing.
 *
 * The position is read through [snapshot] rather than pushed in, so the ticker always reports where the
 * player is *now* rather than where it was when the tick started.
 *
 * Every call is expected on the thread [scope] runs on — the main thread, where `ExoPlayer` lives.
 *
 * @param intervalMs the heartbeat period; a test shortens it, production uses the web player's 10 s.
 */
class ProgressReporter(
    private val scope: CoroutineScope,
    private val save: suspend (HistoryIn) -> ApiResult<HistorySaved>,
    private val snapshot: () -> Snapshot,
    private val intervalMs: Long = REPORT_INTERVAL_MS,
) {
    /** What a report needs from the player, read at send time. */
    data class Snapshot(
        val positionMs: Long,
        val durationMs: Long,
        val playing: Boolean,
    )

    /** The video being reported on: the body carries it, and so does every subsequent heartbeat. */
    private data class Target(val videoId: String, val categoryId: Long?)

    /**
     * The queue between the ticker and the worker. Conflated: while the worker is busy, a newer report
     * replaces an older waiting one, which is exactly the "skip the positions nobody is at any more"
     * behaviour — and it can never fill up and block the main thread.
     */
    private val requests = Channel<HistoryIn>(Channel.CONFLATED)

    private var target: Target? = null
    private var worker: Job? = null
    private var ticker: Job? = null
    private var released = false

    /**
     * Starts reporting on [videoId].
     *
     * Calling it again — the next video in a queue, an autoplay — retargets the reporter and restarts the
     * period; anything already queued keeps the video it was captured for, so the previous video's last
     * heartbeat still lands.
     */
    fun start(videoId: String, categoryId: Long? = null) {
        if (released) return
        target = Target(videoId, categoryId)
        ensureWorker()
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                delay(intervalMs)
                if (snapshot().playing) enqueue(finished = false)
            }
        }
    }

    /** A pause: flush now, whatever the period was. The web player does the same in `onpause`. */
    fun pause() {
        enqueue(finished = false)
    }

    /**
     * Playback reached the end: the one report with `finished = true`, which is what makes the server
     * count the video as watched instead of continue-watching.
     */
    fun finish() {
        enqueue(finished = true)
    }

    /**
     * The viewer is leaving the player (a screen's `onStop`): a last flush, no cancel.
     *
     * Deliberately not suspended and not waited on — a report is best effort — while [release] is the hard
     * stop that guarantees nothing runs afterwards. Splitting the two is what lets the final heartbeat win
     * the race against an Activity going away.
     */
    fun stop() {
        enqueue(finished = false)
    }

    /**
     * The player is gone: the last position, then everything stops — and the last position is *sent*, not thrown
     * away with the queue.
     *
     * This is the hole the watch screen reported: [stop] only enqueues its save, and the worker it is queued on is
     * this scope's, which [PlayerController.release] cancelled a moment later — so up to one period of position
     * never left the device, and the position before Back is exactly what resume reads next time. Now the flush is
     * the last body the channel carries, the channel is closed behind it, and the returned [Job] completes when the
     * worker has sent it. [PlayerController] waits on that job for a bounded time on this same scope and only then
     * cancels it: one flush, no coroutine that outlives the scope it was given.
     *
     * Safe to call twice; the second call has nothing left to send and answers `null`.
     *
     * @return the job that finishes once the final report is on its way, or `null` when there was nothing worth
     *   sending (no target yet, or under a second of position, which writes nothing — see [bodyFor]). The caller
     *   can then cancel at once.
     */
    fun release(): Job? {
        if (released) return null
        // Queued before `released` is set: `enqueue` refuses work afterwards, and this is the last work there is.
        val queued = enqueue(finished = false)
        released = true
        target = null
        ticker?.cancel()
        ticker = null
        // Closed, not cancelled: the worker finishes the one body it was handed and its loop ends by itself.
        requests.close()
        val worker = worker
        this.worker = null
        return if (queued) worker else null
    }

    /**
     * Builds the body from the current [snapshot] and hands it to the worker, or drops it.
     *
     * @return true when a body went into the queue — what [release] needs to know before it promises the caller a
     *   flush to wait on.
     */
    private fun enqueue(finished: Boolean): Boolean {
        if (released) return false
        val target = target ?: return false
        val snap = snapshot()
        val body = bodyFor(target, snap, finished) ?: return false
        ensureWorker()
        return requests.trySend(body).isSuccess
    }

    private fun bodyFor(target: Target, snap: Snapshot, finished: Boolean): HistoryIn? {
        val positionS = secondsOf(snap.positionMs)
        // `saveHistory`'s guard: an open-and-close writes nothing. A finished video is reported even at 0 s,
        // because "watched to the end" is the information the server needs.
        if (positionS < 1.0 && !finished) return null
        return HistoryIn(
            video_id = target.videoId,
            position_s = positionS,
            duration_s = secondsOf(snap.durationMs),
            category_id = target.categoryId,
            finished = finished,
        )
    }

    /** The single consumer: one save at a time, newest body wins. Restarted only by [release]. */
    private fun ensureWorker() {
        if (worker?.isActive == true) return
        worker = scope.launch {
            for (body in requests) {
                try {
                    save(body)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A missed heartbeat is not worth surfacing: the next tick is ten seconds away and the
                    // repository already turned HTTP and network failures into ApiResult values.
                }
            }
        }
    }

    companion object {
        /** The web player's heartbeat: `Date.now() - lastSaved > 10000`. */
        const val REPORT_INTERVAL_MS = 10_000L

        /**
         * Milliseconds as the whole seconds `POST /api/history` has always carried
         * (`Math.floor(pos)` in `saveHistory`); `Player.TIME_UNSET` and anything negative become `0`.
         */
        fun secondsOf(millis: Long): Double = if (millis <= 0) 0.0 else floor(millis / 1_000.0)
    }
}
