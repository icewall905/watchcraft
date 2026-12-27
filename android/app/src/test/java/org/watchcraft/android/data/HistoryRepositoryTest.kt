package org.watchcraft.android.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.watchcraft.android.model.HistoryIn
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.getOrNull

/**
 * `GET`/`POST /api/history`, `POST /api/history/seen` — including the retry `markSeen` does — and
 * `POST /api/history/{id}/restart`.
 */
class HistoryRepositoryTest : RepositoryTest() {
    private val repo get() = HistoryRepository(api)

    @Test
    fun historyReadsTheRowsWithTheirCards() = runBlocking {
        enqueueJson(
            """[${Fixtures.HISTORY_ROW},{"video_id":"gone","position_s":0.0,"finished":true,"video":${Fixtures.BARE_VIDEO_REF}}]"""
        )

        val rows = repo.history().getOrNull()

        assertEquals(2, rows?.size ?: 0)
        assertEquals("Never Gonna", rows?.first()?.video?.title)
        assertEquals(42.5, rows?.first()?.position_s)
        // A row whose video is gone still decodes: it is the `Video | { id }` union.
        assertEquals("dQw4w9WgXcQ", rows?.last()?.video?.id)
        assertNull(rows?.last()?.video?.video)
        assertEquals("/api/history?limit=60", takeRequest().target)
    }

    @Test
    fun aSaveTheServerCountsAsWatchedIsAnnounced() = runBlocking {
        val seen = async(start = CoroutineStart.UNDISPATCHED) { HistoryRepository.watchedVideos.first() }
        enqueueJson("""{"ok":true,"finished":false}""")
        enqueueJson("""{"ok":true,"finished":true}""")

        repo.save(HistoryIn(video_id = "halfway", position_s = 60.0, duration_s = 120.0))
        repo.save(HistoryIn(video_id = "watched", position_s = 118.0, duration_s = 120.0))

        assertEquals("watched", seen.await())
    }

    @Test
    fun savePostsTheProgressThePlayerReported() = runBlocking {
        enqueueJson("""{"ok":true,"finished":false}""")

        val saved = repo.save(
            HistoryIn(
                video_id = Fixtures.VIDEO_ID,
                position_s = 42.5,
                duration_s = 213.0,
                category_id = 3,
                finished = false,
            )
        ).getOrNull()

        assertEquals(true, saved?.ok)
        val request = takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/history", request.target)
        // `finished: false` stays out of the body: it is HistoryIn's own default, kotlinx skips defaults, and
        // the server's `HistoryIn` defaults the same field to False, so the save means exactly the same thing.
        assertEquals(
            """{"video_id":"dQw4w9WgXcQ","position_s":42.5,"duration_s":213.0,"category_id":3}""",
            request.bodyText(),
        )
    }

    @Test
    fun markSeenRetriesAGatewayFailureBecauseTheEndpointIsIdempotent() = runBlocking {
        enqueueJson("""{"detail":"Bad Gateway"}""", code = 502)
        enqueueJson("""{"detail":"Service Unavailable"}""", code = 503)
        enqueueJson("""{"ok":true,"dismissed":2}""")

        val seen = repo.markSeen(Fixtures.VIDEO_ID).getOrNull()

        assertEquals(2, seen?.dismissed)
        assertEquals(3, requestCount)
        repeat(3) { assertEquals("/api/history/seen", takeRequest().target) }
    }

    @Test
    fun markSeenGivesUpAfterThreeTries() = runBlocking {
        repeat(3) { enqueueJson("""{"detail":"Bad Gateway"}""", code = 502) }

        assertEquals(ApiResult.HttpError(502, "Bad Gateway"), repo.markSeen(Fixtures.VIDEO_ID))
        assertEquals(3, requestCount)
    }

    @Test
    fun markSeenDoesNotRetryALostSession() = runBlocking {
        enqueueJson("""{"detail":"auth required"}""", code = 401)

        assertEquals(ApiResult.Unauthorized, repo.markSeen(Fixtures.VIDEO_ID))
        assertEquals(1, requestCount)
    }

    @Test
    fun markSeenSendsOnlyTheVideoId() = runBlocking {
        enqueueJson("""{"ok":true,"dismissed":0}""")

        repo.markSeen(Fixtures.VIDEO_ID)

        val request = takeRequest()
        assertEquals("/api/history/seen", request.target)
        assertEquals("""{"video_id":"dQw4w9WgXcQ"}""", request.bodyText())
    }

    @Test
    fun restartSendsTheTimestampTheRowWasSavedAt() = runBlocking {
        enqueueJson("""{"ok":true,"restarted":true}""")

        val restarted = repo.restart(Fixtures.VIDEO_ID, updatedAt = "2026-01-03T10:00:00Z").getOrNull()

        assertEquals(true, restarted?.restarted)
        val request = takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/history/dQw4w9WgXcQ/restart", request.target)
        assertEquals("""{"updated_at":"2026-01-03T10:00:00Z"}""", request.bodyText())
    }
}
