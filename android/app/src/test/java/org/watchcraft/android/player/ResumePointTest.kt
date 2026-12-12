package org.watchcraft.android.player

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.model.CaptionTrack

/** Where a video starts: the web player's five-second rule, including the nonsense a stale row can hold. */
class ResumePointTest {
    @Test
    fun noHistoryStartsAtTheBeginning() {
        assertEquals(0L, ResumePoint.of(null, finished = false))
    }

    @Test
    fun aFinishedVideoStartsAtTheBeginning() {
        // Watching something again means from the top; the web player also restarts its history row.
        assertEquals(0L, ResumePoint.of(120.0, finished = true))
    }

    @Test
    fun theFirstFiveSecondsStartOver() {
        assertEquals(0L, ResumePoint.of(0.0, finished = false))
        assertEquals(0L, ResumePoint.of(4.99, finished = false))
        assertEquals(5_000L, ResumePoint.of(5.0, finished = false))
    }

    @Test
    fun aRealPositionIsKeptInMilliseconds() {
        assertEquals(42_500L, ResumePoint.of(42.5, finished = false))
        assertEquals(3_600_000L, ResumePoint.of(3_600.0, finished = false))
    }

    @Test
    fun nonsenseStartsAtTheBeginning() {
        assertEquals(0L, ResumePoint.of(-12.0, finished = false))
        assertEquals(0L, ResumePoint.of(Double.NaN, finished = false))
        assertEquals(0L, ResumePoint.of(Double.POSITIVE_INFINITY, finished = false))
    }
}

/** Which side-loaded track to turn on, and where its VTT lives. */
class CaptionsTest {
    private val server = "https://hub.example/".toHttpUrl()

    private fun track(
        lang: String,
        auto: Boolean = false,
        url: String = "/api/video/$VIDEO_ID/captions/$lang.vtt",
        key: String = if (auto) "$lang-auto" else lang,
    ) = CaptionTrack(lang = lang, key = key, name = "$lang name", auto = auto, url = url)

    @Test
    fun captionsOffSelectsNothing() {
        val tracks = listOf(track("en"))

        assertNull(Captions.preferred(tracks, null))
        assertNull(Captions.preferred(tracks, "  "))
    }

    @Test
    fun aManualTrackBeatsTheMachineOneForTheSameLanguage() {
        val tracks = listOf(track("en", auto = true), track("en"))

        assertEquals("en", Captions.preferred(tracks, "en")?.key)
    }

    @Test
    fun theAutoTrackIsUsedWhenItIsAllThereIs() {
        val tracks = listOf(track("en", auto = true))

        assertEquals("en-auto", Captions.preferred(tracks, "en")?.key)
    }

    @Test
    fun aPrefixFindsTheRegionalTrack() {
        val tracks = listOf(track("en-GB"))

        assertEquals("en-GB", Captions.preferred(tracks, "en")?.key)
    }

    @Test
    fun aLanguageWithNoTrackSelectsNothing() {
        assertNull(Captions.preferred(listOf(track("de")), "en"))
    }

    @Test
    fun theEndpointsRootRelativeUrlIsResolvedAgainstTheServer() {
        val url = Captions.url(server, track("en"))

        assertEquals("https://hub.example/api/video/$VIDEO_ID/captions/en.vtt", url?.toString())
    }

    @Test
    fun anAbsoluteUrlIsKeptAsItIs() {
        val absolute = "https://cdn.example/en.vtt"

        assertEquals(absolute, Captions.url(server, track("en", url = absolute))?.toString())
    }

    @Test
    fun anEmptyUrlIsSkipped() {
        assertNull(Captions.url(server, track("en", url = "   ")))
        assertEquals(1, Captions.playable(server, listOf(track("de"), track("en", url = ""))).size)
    }

    companion object {
        private const val VIDEO_ID = "dQw4w9WgXcQ"
    }
}
