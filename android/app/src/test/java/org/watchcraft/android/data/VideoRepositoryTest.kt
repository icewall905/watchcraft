package org.watchcraft.android.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.getOrNull

/** `GET /api/video/{id}`, its captions and SponsorBlock segments, and `POST /api/feedback`. */
class VideoRepositoryTest : RepositoryTest() {
    private val repo get() = VideoRepository(api)

    @Test
    fun videoReadsTheCardsDetailBlock() = runBlocking {
        enqueueJson(Fixtures.VIDEO_DETAIL)

        val detail = repo.video(Fixtures.VIDEO_ID).getOrNull()

        assertEquals("Never Gonna", detail?.title)
        assertEquals(42.5, detail?.history?.position_s)
        assertEquals(true, detail?.has_captions)
        val request = takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/video/dQw4w9WgXcQ", request.target)
    }

    @Test
    fun anIdThatNeedsEscapingIsEscapedLikeTheWebClientEscapesIt() = runBlocking {
        enqueueJson(Fixtures.VIDEO_DETAIL)

        repo.video("a/b c")

        assertEquals("/api/video/a%2Fb%20c", takeRequest().target)
    }

    @Test
    fun captionsListsTheSideLoadableTracks() = runBlocking {
        enqueueJson("""[{"lang":"en","key":"en","name":"English","auto":false,"url":"/api/video/dQw4w9WgXcQ/captions/en.vtt"}]""")

        val tracks = repo.captions(Fixtures.VIDEO_ID).getOrNull()

        assertEquals("en", tracks?.single()?.lang)
        assertEquals(false, tracks?.single()?.auto)
        assertEquals("/api/video/dQw4w9WgXcQ/captions", takeRequest().target)
    }

    @Test
    fun sponsorblockKeepsTheSegmentsThePlayerSkips() = runBlocking {
        enqueueJson("""[{"segment":[30.5,45.0],"category":"sponsor","actionType":"skip","UUID":"uuid-1"}]""")

        val segments = repo.sponsorblock(Fixtures.VIDEO_ID).getOrNull()

        assertEquals(listOf(30.5, 45.0), segments?.single()?.segment)
        assertEquals("skip", segments?.single()?.actionType)
        assertEquals("uuid-1", segments?.single()?.uuid)
        assertEquals("/api/video/dQw4w9WgXcQ/sponsorblock", takeRequest().target)
    }

    @Test
    fun feedbackSendsOnlyTheFieldsTheCallerGave() = runBlocking {
        enqueueJson("""{"id":1,"video_id":"dQw4w9WgXcQ","category_id":null,"rating":1,"chips":["calm"],"text":"","processed":false,"created_at":"2026-01-04T00:00:00Z"}""")

        val feedback = repo.feedback(Fixtures.VIDEO_ID, rating = 1, chips = listOf("calm")).getOrNull()

        assertEquals(1L, feedback?.id)
        val request = takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/feedback", request.target)
        assertEquals("""{"video_id":"dQw4w9WgXcQ","rating":1,"chips":["calm"]}""", request.bodyText())
    }

    @Test
    fun feedbackCanNameTheListAndTheNote() = runBlocking {
        enqueueJson("""{"id":2,"video_id":"dQw4w9WgXcQ","category_id":3,"rating":-1,"chips":[],"text":"nope","processed":true,"created_at":"2026-01-04T00:00:00Z"}""")

        val result = repo.feedback(
            videoId = Fixtures.VIDEO_ID,
            rating = -1,
            categoryId = 3,
            text = "nope",
        )

        assertEquals(true, result.getOrNull()?.processed)
        assertEquals(
            """{"video_id":"dQw4w9WgXcQ","category_id":3,"rating":-1,"text":"nope"}""",
            takeRequest().bodyText(),
        )
    }

    @Test
    fun aRejectedBodyKeepsTheServersValidationMessage() = runBlocking {
        enqueueJson("""{"detail":[{"loc":["body","rating"],"msg":"field required"}]}""", code = 422)

        assertEquals(ApiResult.HttpError(422, "field required"), repo.feedback(Fixtures.VIDEO_ID, rating = 1))
    }

    @Test
    fun aVideoThatIsGoneIsAnErrorNotALostSession() = runBlocking {
        enqueueJson("""{"detail":"Not Found"}""", code = 404)

        assertEquals(ApiResult.HttpError(404, "Not Found"), repo.video("missing"))
    }
}
