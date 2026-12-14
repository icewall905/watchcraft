package org.watchcraft.android.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.model.JfCaps

/**
 * What The Marquee asks for after a stream fails, and which failures are worth that second ask.
 *
 * On 2026-12-13 one episode was served as HEVC five times (three video copies, two NVENC encodes) and never
 * drew a frame, while the official Jellyfin app played it as H.264 in MPEG-TS. The retry has to change the
 * codec and the container, or it is the same stream under another name.
 */
class JellyfinFallbackTest {
    // What `JellyfinCaps.of` reports on the Chromecast with Google TV 4K: HEVC up to 4K, no AC-3 decoder.
    private val tv = JfCaps(
        hevc = true,
        av1 = false,
        vp9 = true,
        ac3 = false,
        surround = false,
        hdr = true,
        max_height = 2160,
        native = true,
    )

    @Test
    fun theFallbackIsAPlainStreamInAnotherContainer() {
        val plain = tv.compatible()
        assertFalse(plain.hevc)
        assertFalse(plain.vp9)
        assertEquals(1080, plain.max_height)
        assertFalse(plain.hdr)
        assertTrue(plain.mpegts)
    }

    @Test
    fun theFallbackStaysAPlayersProfileAndNeverLosesItsHeightCap() {
        assertTrue(tv.compatible().native) // Matroska and in-file subtitles still describe this player
        assertEquals(1080, tv.copy(max_height = 1080).compatible().max_height) // never raised
        assertEquals(1080, tv.copy(max_height = 0).compatible().max_height) // "no cap" is not a fallback
    }

    @Test
    fun aFailedStreamIsRetriedForTheFailuresAnotherStreamCanFix() {
        // IO: on this path Jellyfin's own HLS endpoint is what failed, and a different transcode is another one.
        for (code in 2000..2008) assertTrue("IO $code", JellyfinPlayback.shouldFallBack(code))
        // Parsing: a container or manifest the player cannot read.
        for (code in 3001..3004) assertTrue("parsing $code", JellyfinPlayback.shouldFallBack(code))
        // The video decoder refusing the codec, or finding it beyond what the device can do.
        for (code in 4001..4005) assertTrue("video decoder $code", JellyfinPlayback.shouldFallBack(code))
        // An audio track that cannot be opened at all: the compatible stream replaces it with AAC stereo.
        for (code in 5001..5004) assertTrue("audio track $code", JellyfinPlayback.shouldFallBack(code))
    }

    @Test
    fun aFailureNoStreamWouldFixIsShownAtOnce() {
        assertFalse(JellyfinPlayback.shouldFallBack(1000)) // ERROR_CODE_UNSPECIFIED
        assertFalse(JellyfinPlayback.shouldFallBack(4006)) // decoding resources reclaimed: resume, do not downgrade
        assertFalse(JellyfinPlayback.shouldFallBack(6001)) // ERROR_CODE_DRM_SCHEME_UNSUPPORTED
        assertFalse(JellyfinPlayback.shouldFallBack(7001)) // ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED
    }
}
