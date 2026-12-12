package org.watchcraft.android.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.data.Fixtures
import org.watchcraft.android.model.HomeItem
import org.watchcraft.android.model.HubJson
import org.watchcraft.android.model.Video
import org.watchcraft.android.model.VideoDetail

/**
 * The three mappings from a DTO to [VideoCardModel], against the Hub's own payloads (`Fixtures.VIDEO` and
 * `Fixtures.VIDEO_DETAIL`, decoded with the app's `HubJson` rather than hand-built — a field renamed in the
 * DTO should fail here).
 *
 * The rules these pin are the ones a screen would otherwise get subtly wrong: the thumbnail arrives as a
 * *path* and stays unresolved unless the caller resolves it, `offline` is nullable on the wire, and a
 * `continue` row's progress comes from `position_s`, not from a duration.
 */
class VideoCardModelTest {
    private val video: Video = HubJson.decodeFromString(Fixtures.VIDEO)
    private val detail: VideoDetail = HubJson.decodeFromString(Fixtures.VIDEO_DETAIL)

    @Test
    fun aCardCarriesTheFieldsTheCardDraws() {
        val model = video.toCardModel()

        assertEquals("dQw4w9WgXcQ", model.id)
        assertEquals("Never Gonna", model.title)
        assertEquals("Rick Astley", model.channelName)
        assertEquals(213.0, model.durationS, 0.0)
        assertFalse(model.offline)
        assertFalse(model.isLive)
        assertEquals(0f, model.progress, 0.0f)
    }

    @Test
    fun theThumbnailIsOnlyThereWhenTheCallerResolvedIt() {
        // `Video.thumbnail` is a path; a card handed it raw would send Coil a relative URL.
        assertEquals("/api/thumb/dQw4w9WgXcQ?q=hq", video.thumbnail)
        assertNull(video.toCardModel().thumbnailUrl)
        assertEquals(
            "https://hub.example/api/thumb/dQw4w9WgXcQ?q=hq",
            video.toCardModel(thumbnailUrl = HubThumb.resolve("https://hub.example", video.thumbnail))
                .thumbnailUrl,
        )
    }

    @Test
    fun anOfflineVideoSaysSo() {
        assertTrue(video.copy(offline = true).toCardModel().offline)
        assertFalse(video.copy(offline = null).toCardModel().offline)
    }

    @Test
    fun aDetailCardShowsWhereTheProfileStopped() {
        // 42.5 s into 213 s, from `history.position_s`.
        assertEquals(0.1995f, detail.toCardModel().progress, 0.0001f)
    }

    @Test
    fun aDetailWithoutHistoryHasNoBar() {
        val fresh = HubJson.decodeFromString<VideoDetail>(
            Fixtures.VIDEO_DETAIL.replace(",\"history\":{\"position_s\":42.5,\"finished\":false}", ""),
        )

        assertEquals(0f, fresh.toCardModel().progress, 0.0f)
    }

    @Test
    fun aContinueItemTakesItsProgressFromPositionAndTheCardsDuration() {
        val item = HomeItem(video = video, position_s = 42.5)

        assertEquals(0.1995f, item.toCardModel()?.progress ?: 0f, 0.0001f)
    }

    @Test
    fun aBareReferenceHasNoCard() {
        // `Video | { id }`: a candidate whose video row is gone carries only the id.
        assertNull(HomeItem(video = null, id = 11).toCardModel())
    }

    @Test
    fun theCuratorsScoreAndTheCallersMetaAreCarriedThrough() {
        val item = HomeItem(video = video, id = 11, score = 0.86)

        val model = item.toCardModel(meta = "1.5B views · 3 d ago")

        assertEquals(0.86, model?.score ?: 0.0, 0.0)
        assertEquals("1.5B views · 3 d ago", model?.meta)
    }
}
