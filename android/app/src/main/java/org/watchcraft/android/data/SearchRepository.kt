package org.watchcraft.android.data

import org.watchcraft.android.model.Video
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.HubApi
import org.watchcraft.android.net.apiCall

/**
 * The search screen's data: `GET /api/search?q=&n=`.
 *
 * Nothing is cached and nothing is paged: `api.search()` is one call, and a superseded one is cancelled by
 * the screen cancelling its coroutine (N-14 debounces 300 ms and handles the voice result). [apiCall] rethrows
 * the cancellation rather than turning it into an [ApiResult], so a cancelled call never surfaces as an error.
 */
class SearchRepository(private val api: HubApi) {
    /**
     * `GET /api/search?q=&n=`: YouTube search for [query], [n] results.
     *
     * [n] is always sent, like `api.search()` sends it: the client's default is 24, while the server's own
     * (`search` in `api/video.py`) is 20 and clamps anything above 50.
     */
    suspend fun search(query: String, n: Int = DEFAULT_RESULTS): ApiResult<List<Video>> =
        apiCall { api.search(q = query, n = n) }

    companion object {
        /** `api.search(query, n = 24)`: the web client's default result count. */
        const val DEFAULT_RESULTS = 24
    }
}
