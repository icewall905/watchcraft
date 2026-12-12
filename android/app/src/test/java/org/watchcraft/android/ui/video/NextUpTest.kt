package org.watchcraft.android.ui.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.model.Candidate
import org.watchcraft.android.model.Video
import org.watchcraft.android.model.VideoCategory
import org.watchcraft.android.model.VideoDetail
import org.watchcraft.android.model.VideoRef

/**
 * "Autoplay next from row context", as a pure decision: which list a video is watched from, and what the next
 * cards are. The screen and the view model only carry the answer out.
 */
class NextUpTest {

    @Test
    fun `the row context is the first accepted list`() {
        val detail = detail(
            VideoCategory(category_id = 3, candidate_id = 1, status = "pending", summary = "", reasons = emptyList()),
            VideoCategory(category_id = 7, candidate_id = 2, status = "accepted", summary = "", reasons = emptyList()),
            VideoCategory(category_id = 9, candidate_id = 3, status = "accepted", summary = "", reasons = emptyList()),
        )

        assertEquals(7L, NextUp.rowContext(detail))
    }

    @Test
    fun `a video in no accepted list still has a row`() {
        val detail = detail(
            VideoCategory(category_id = 3, candidate_id = 1, status = "pending", summary = "", reasons = emptyList()),
        )

        assertEquals(3L, NextUp.rowContext(detail))
    }

    @Test
    fun `a video in no list at all has no row context`() {
        assertNull(NextUp.rowContext(detail()))
    }

    @Test
    fun `a preferred list wins only when the video is really in it`() {
        val detail = detail(
            VideoCategory(category_id = 7, candidate_id = 2, status = "accepted", summary = "", reasons = emptyList()),
            VideoCategory(category_id = 9, candidate_id = 3, status = "accepted", summary = "", reasons = emptyList()),
        )

        // A row the caller knows about beats "the first accepted list".
        assertEquals(9L, NextUp.rowContext(detail, preferred = 9L))
        // A stale id does not: the video left that list, so the payload's own answer stands.
        assertEquals(7L, NextUp.rowContext(detail, preferred = 12L))
    }

    @Test
    fun `the current video is not offered again`() {
        val candidates = listOf(
            candidate("a"),
            candidate("b"),
            candidate("current"),
            candidate("c"),
        )

        val videos = NextUp.videos(candidates, currentId = "current")

        assertEquals(listOf("a", "b", "c"), videos.map { it.id })
    }

    @Test
    fun `a candidate whose card is gone is skipped`() {
        val candidates = listOf(
            Candidate(
                id = 1,
                category_id = 7,
                status = "accepted",
                source = "youtube",
                summary = "",
                reasons = emptyList(),
                red_flags = emptyList(),
                tags = emptyList(),
                error = "",
                created_at = "2026-01-01T00:00:00Z",
                video = VideoRef(id = "gone"),
            ),
            candidate("b"),
        )

        val videos = NextUp.videos(candidates, currentId = "current")

        assertEquals(listOf("b"), videos.map { it.id })
    }

    @Test
    fun `a repeated card appears once`() {
        val videos = NextUp.videos(listOf(candidate("a"), candidate("a")), currentId = "current")

        assertEquals(listOf("a"), videos.map { it.id })
    }

    @Test
    fun `the read asks for more than it draws and the row draws four`() {
        val candidates = (1..NextUp.FETCH_LIMIT + 5).map { candidate("v$it") }

        val videos = NextUp.videos(candidates, currentId = "current")

        assertEquals(NextUp.FETCH_LIMIT, videos.size)
        assertEquals(12, NextUp.FETCH_LIMIT)
        assertEquals(4, NextUp.SHOWN)
        assertTrue(NextUp.SHOWN < NextUp.FETCH_LIMIT)
    }

    @Test
    fun `a limit is honoured and zero means nothing`() {
        val candidates = (1..5).map { candidate("v$it") }

        assertEquals(listOf("v1", "v2"), NextUp.videos(candidates, "current", limit = 2).map { it.id })
        assertTrue(NextUp.videos(candidates, "current", limit = 0).isEmpty())
    }

    private fun candidate(id: String): Candidate = Candidate(
        id = id.hashCode().toLong(),
        category_id = 7,
        status = "accepted",
        source = "youtube",
        summary = "",
        reasons = emptyList(),
        red_flags = emptyList(),
        tags = emptyList(),
        error = "",
        created_at = "2026-01-01T00:00:00Z",
        video = VideoRef(id = id, video = video(id)),
    )

    private fun video(id: String): Video = Video(
        id = id,
        title = "Video $id",
        channel_id = "channel",
        channel_name = "Channel",
        duration_s = 600.0,
        view_count = 10,
        like_count = 2,
        thumbnail = "/api/thumb/$id?q=hq",
        is_short = false,
        is_live = false,
    )

    private fun detail(vararg categories: VideoCategory): VideoDetail = VideoDetail(
        id = "current",
        title = "Current",
        channel_id = "channel",
        channel_name = "Channel",
        duration_s = 600.0,
        view_count = 10,
        like_count = 2,
        thumbnail = "/api/thumb/current?q=hq",
        is_short = false,
        is_live = false,
        in_categories = categories.toList(),
    )
}
