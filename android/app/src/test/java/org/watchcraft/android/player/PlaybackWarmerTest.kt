package org.watchcraft.android.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.app.DeviceClass

/**
 * `warm(id)`: the prefetch is a URL asked for at most once per video and at most once every four seconds,
 * and never again after the player it belongs to is released.
 *
 * [PlaybackWarmer] takes its clock and its request as parameters for exactly this: the throttling is a
 * decision, so it is asserted instead of slept through.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackWarmerTest {
    private val server = "https://hub.example/".toHttpUrl()
    private val sources = MediaSourceFactory(server, DeviceClass.TV)

    private val fetched = mutableListOf<HttpUrl>()
    private var clock = 1_000L

    private fun TestScope.warmer() = PlaybackWarmer(
        sources = sources,
        scope = backgroundScope,
        minGapMs = 4_000,
        now = { clock },
        fetch = { url -> fetched += url },
    )

    @Test
    fun warmingAsksForTheManifestAndNothingElse() = runTest {
        val warmer = warmer()

        warmer.warm(VIDEO_ID)
        runCurrent()

        assertEquals(1, fetched.size)
        assertEquals(
            "${server}api/video/$VIDEO_ID/manifest.mpd?max_height=1080",
            fetched.single().toString(),
        )
        assertEquals(setOf(VIDEO_ID), warmer.warmed())
        warmer.release()
    }

    @Test
    fun theSameVideoIsNotWarmedTwice() = runTest {
        val warmer = warmer()

        warmer.warm(VIDEO_ID)
        runCurrent()
        clock += 60_000
        warmer.warm(VIDEO_ID)
        runCurrent()

        assertEquals(1, fetched.size)
        warmer.release()
    }

    @Test
    fun aSecondVideoWithinTheGapIsSkipped() = runTest {
        // Browsing a row of cards must not become an extraction storm on the server.
        val warmer = warmer()

        warmer.warm("first")
        runCurrent()
        clock += 3_999
        warmer.warm("second")
        runCurrent()

        assertEquals(listOf("first"), warmer.warmed().toList())

        clock += 1
        warmer.warm("second")
        runCurrent()

        assertEquals(2, fetched.size)
        warmer.release()
    }

    @Test
    fun forceIgnoresTheGapForTheAutoplayTarget() = runTest {
        val warmer = warmer()

        warmer.warm("first")
        runCurrent()
        clock += 10
        warmer.warm("autoplay", force = true)
        runCurrent()

        assertEquals(2, fetched.size)
        warmer.release()
    }

    @Test
    fun oneVideoIsNeverFetchedTwiceAtOnce() = runTest {
        var concurrent = 0
        var maxConcurrent = 0
        val warmer = PlaybackWarmer(
            sources = sources,
            scope = backgroundScope,
            now = { clock },
            fetch = { url ->
                concurrent++
                maxConcurrent = maxOf(maxConcurrent, concurrent)
                fetched += url
                concurrent--
            },
        )

        warmer.warm("same")
        warmer.warm("same")
        warmer.warm("same")
        runCurrent()

        assertEquals(1, fetched.size)
        assertEquals(1, maxConcurrent)
        warmer.release()
    }

    @Test
    fun anEmptyIdIsNotAFetch() = runTest {
        val warmer = warmer()

        warmer.warm("")
        runCurrent()

        assertTrue(fetched.isEmpty())
        warmer.release()
    }

    @Test
    fun aFailedWarmIsForgottenSoTheRealLoadRetries() = runTest {
        var attempts = 0
        val warmer = PlaybackWarmer(
            sources = sources,
            scope = backgroundScope,
            now = { clock },
            fetch = { _ ->
                attempts++
                throw java.io.IOException("no answer")
            },
        )

        warmer.warm(VIDEO_ID)
        runCurrent()

        // Not warmed, because nothing was: a video that failed to warm is warmed again when it is focused.
        assertTrue(warmer.warmed().isEmpty())
        clock += 10_000
        warmer.warm(VIDEO_ID)
        runCurrent()
        assertEquals(2, attempts)
        warmer.release()
    }

    @Test
    fun releaseCancelsAWarmThatHasNotStartedYet() = runTest {
        val warmer = warmer()

        // Launched, not run: the test dispatcher only runs it when the scheduler advances.
        warmer.warm(VIDEO_ID)
        warmer.release()
        runCurrent()

        assertTrue("a warm cannot outlive its player", fetched.isEmpty())
        assertTrue(warmer.warmed().isEmpty())
    }

    @Test
    fun nothingIsFetchedOnceReleased() = runTest {
        val warmer = warmer()

        warmer.release()
        clock += 60_000
        warmer.warm(VIDEO_ID)
        runCurrent()

        assertTrue(fetched.isEmpty())
    }

    companion object {
        private const val VIDEO_ID = "dQw4w9WgXcQ"
    }
}
