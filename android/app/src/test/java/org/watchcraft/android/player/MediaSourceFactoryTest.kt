package org.watchcraft.android.player

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.app.DeviceClass

/**
 * The source ladder: offline → DASH → progressive, and the error codes that justify stepping down it.
 *
 * Every branch is exercised here without an `ExoPlayer`, which is the point of keeping the choice a pure
 * function of offline availability, device class and settings.
 */
class MediaSourceFactoryTest {
    private val server = "https://hub.example/".toHttpUrl()

    private fun factory(
        deviceClass: DeviceClass = DeviceClass.TV,
        settings: PlayerSettings = PlayerSettings(),
    ) = MediaSourceFactory(server, deviceClass) { settings }

    @Test
    fun aFinishedDownloadPlaysFromTheServersCopy() {
        val source = factory().first(VIDEO_ID, offline = true)

        assertTrue(source is PlaybackSource.Offline)
        assertEquals("${server}api/video/$VIDEO_ID/file", source.url.toString())
        assertEquals(VIDEO_ID, source.videoId)
    }

    @Test
    fun withoutADownloadItAsksForTheDashManifest() {
        val source = factory().first(VIDEO_ID, offline = false)

        assertTrue(source is PlaybackSource.Dash)
        assertEquals(
            "${server}api/video/$VIDEO_ID/manifest.mpd?max_height=1080",
            source.url.toString(),
        )
        assertEquals(1080, (source as PlaybackSource.Dash).maxHeight)
    }

    @Test
    fun theManifestCeilingFollowsTheDeviceUntilASettingOverridesIt() {
        // A television decodes 1080p in hardware; its panel is usually 4K and the 4K ladder is what made the
        // WebView stutter. A phone is smaller than its own stream, so it starts lower.
        assertEquals(1080, factory(DeviceClass.TV).maxHeight())
        assertEquals(1080, factory(DeviceClass.TABLET).maxHeight())
        assertEquals(720, factory(DeviceClass.PHONE).maxHeight())

        val chosen = PlayerSettings(maxHeight = 2160)
        assertEquals(2160, factory(DeviceClass.TV, chosen).maxHeight())
        assertEquals(2160, factory(DeviceClass.PHONE, chosen).maxHeight())
    }

    @Test
    fun theSettingIsReadPerCall() {
        // Settings can change while the activity lives: the next video must use the new ceiling.
        var settings = PlayerSettings(maxHeight = 1080)
        val factory = MediaSourceFactory(server, DeviceClass.TV) { settings }

        assertEquals(1080, factory.maxHeight())
        settings = PlayerSettings(maxHeight = 720)
        assertEquals(720, factory.maxHeight())
    }

    @Test
    fun theLadderIsOfflineThenDashThenProgressiveThenNothing() {
        val factory = factory()
        val offline = factory.first(VIDEO_ID, offline = true)
        val dash = factory.after(offline)
        val progressive = dash?.let(factory::after)
        val exhausted = progressive?.let(factory::after)

        assertTrue(dash is PlaybackSource.Dash)
        assertTrue(progressive is PlaybackSource.Progressive)
        assertEquals("${server}api/video/$VIDEO_ID/fallback", (progressive as PlaybackSource).url.toString())
        assertEquals(null, exhausted)
    }

    @Test
    fun dashWithoutADownloadFallsToProgressiveNotBackToItself() {
        val factory = factory()
        val dash = factory.first(VIDEO_ID, offline = false)

        val next = factory.after(dash)

        assertTrue(next is PlaybackSource.Progressive)
        assertEquals(dash.videoId, next?.videoId)
    }

    @Test
    fun ioAndParsingFailuresStepDownTheLadder() {
        val factory = factory()

        // ERROR_CODE_IO_UNSPECIFIED .. ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
        for (code in 2000..2008) assertTrue("IO $code", factory.shouldFallBack(code))
        // ERROR_CODE_PARSING_CONTAINER_MALFORMED .. ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
        for (code in 3001..3004) assertTrue("parsing $code", factory.shouldFallBack(code))
    }

    @Test
    fun decoderFailuresDoNotStepDownTheLadder() {
        val factory = factory()

        // The stream arrived and the device choked on it: a single progressive rendition is not obviously
        // better, and the ticket scopes the fallback to IO and parsing only.
        assertFalse(factory.shouldFallBack(4001)) // ERROR_CODE_DECODER_INIT_FAILED
        assertFalse(factory.shouldFallBack(4003)) // ERROR_CODE_DECODING_FAILED
        assertFalse(factory.shouldFallBack(1000)) // ERROR_CODE_UNSPECIFIED
        assertFalse(factory.shouldFallBack(6001)) // ERROR_CODE_DRM_SCHEME_UNSUPPORTED
    }

    @Test
    fun theVideoIdIsEscapedOnce() {
        // `HubPath.segment` is `encodeURIComponent`, so an id is escaped exactly as Retrofit sends it.
        assertEquals(
            "${server}api/video/a%2Fb/manifest.mpd?max_height=1080",
            factory().dash("a/b").url.toString(),
        )
        assertEquals(
            "${server}api/video/%40handle/file",
            factory().first("@handle", offline = true).url.toString(),
        )
    }

    @Test
    fun theCeilingIsOnTheQueryStringNotThePath() {
        val url = factory(settings = PlayerSettings(maxHeight = 480)).dash(VIDEO_ID).url

        assertEquals("/api/video/$VIDEO_ID/manifest.mpd", url.encodedPath)
        assertEquals("480", url.queryParameter("max_height"))
        assertEquals(1, url.querySize)
    }

    companion object {
        private const val VIDEO_ID = "dQw4w9WgXcQ"
    }
}
