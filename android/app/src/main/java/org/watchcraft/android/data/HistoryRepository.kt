package org.watchcraft.android.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.watchcraft.android.model.HistoryIn
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.HistoryRestartIn
import org.watchcraft.android.net.HistoryRestartOut
import org.watchcraft.android.model.HistoryEntry
import org.watchcraft.android.net.HistorySaved
import org.watchcraft.android.net.HistorySeenIn
import org.watchcraft.android.net.HistorySeenOut
import org.watchcraft.android.net.HubApi
import org.watchcraft.android.net.HubPath
import org.watchcraft.android.net.apiCall

/**
 * Watch history: the continue-watching list, the player's progress saves, "never show me this again", and
 * restarting a video from the beginning.
 *
 * The saves here are the most latency-sensitive calls the app makes — `POST /api/history` runs on every
 * pause and on the way out of the player — so they are plain calls with the server's answer, no toast and no
 * retry of their own; the player decides whether a missed heartbeat is worth another one.
 */
class HistoryRepository(private val api: HubApi) {
    /** `GET /api/history?limit=`: this profile's history, newest first, each row with its card. */
    suspend fun history(limit: Int = DEFAULT_LIMIT): ApiResult<List<HistoryEntry>> =
        apiCall { api.history(limit) }

    /**
     * `POST /api/history`: save [entry] — position, duration, the list it was played from, and whether it
     * finished. The server answers whether it now counts as finished.
     */
    suspend fun save(entry: HistoryIn): ApiResult<HistorySaved> = apiCall { api.saveHistory(entry) }
        .also { if (it is ApiResult.Ok && it.value.finished) watched.tryEmit(entry.video_id) }

    /** `POST /api/history/{videoId}/restart`: forget the saved position of [videoId]. */
    suspend fun restart(videoId: String, updatedAt: String): ApiResult<HistoryRestartOut> =
        apiCall { api.restartHistory(HubPath.segment(videoId), HistoryRestartIn(updatedAt)) }

    /**
     * `POST /api/history/seen`: never suggest [videoId] again, which also drops it from the queues.
     *
     * Retried like `markSeen` in `api.ts`: the endpoint is idempotent, and a gateway can fail after the save
     * committed, so a `502`/`503`/`504` (or no answer at all) is tried twice more, 500 ms and then 1 s later.
     * A `401` is not retried — that is the session, not the gateway.
     */
    suspend fun markSeen(videoId: String): ApiResult<HistorySeenOut> {
        var attempt = 0
        while (true) {
            val result = apiCall { api.markSeen(HistorySeenIn(videoId)) }
            if (attempt >= RETRIES || !result.isGatewayFailure()) return result
            delay(RETRY_DELAY_MS * (attempt + 1))
            attempt++
        }
    }

    /** Whether [this] is the kind of failure `markSeen` tries again: no answer, or a gateway that gave up. */
    private fun ApiResult<*>.isGatewayFailure(): Boolean = when (this) {
        is ApiResult.Ok -> false
        is ApiResult.Unauthorized -> false
        is ApiResult.Network -> true
        is ApiResult.HttpError -> code in GATEWAY_CODES
    }

    companion object {
        private val watched = MutableSharedFlow<String>(extraBufferCapacity = 16)

        /**
         * Videos the server just counted as watched. Shared by every instance: the player saves through its own
         * repository, and the home screen under it has to drop the card without a reload.
         */
        val watchedVideos: SharedFlow<String> = watched.asSharedFlow()

        /** `api.history(limit = 60)`. */
        const val DEFAULT_LIMIT = 60

        /** Two retries after the first try, like the TS loop (`attempt >= 2`). */
        private const val RETRIES = 2

        /** The TS backoff: 500 ms after the first failure, 1 s after the second. */
        private const val RETRY_DELAY_MS = 500L

        /** `502`, `503`, `504`: a proxy in front of the Hub failed, the save may well have landed. */
        private val GATEWAY_CODES = setOf(502, 503, 504)
    }
}
