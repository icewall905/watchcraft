package org.watchcraft.android.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.model.HistoryIn
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.HistorySaved

/**
 * The progress heartbeat: every 10 s while playing, once more on pause/stop, never two at a time and never
 * after the player is gone.
 *
 * Time is the test scheduler's, so "ten seconds" costs nothing, and the position is a variable the test
 * moves, which is what `snapshot` is for.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProgressReporterTest {
    private val sends = mutableListOf<HistoryIn>()

    private var positionMs = 0L
    private var playing = true

    private fun snapshot() = ProgressReporter.Snapshot(
        positionMs = positionMs,
        durationMs = DURATION_MS,
        playing = playing,
    )

    private fun recordingSave(): suspend (HistoryIn) -> ApiResult<HistorySaved> = { body ->
        sends += body
        ApiResult.Ok(HistorySaved(ok = true, finished = body.finished))
    }

    @Test
    fun playingReportsEveryTenSeconds() = runTest {
        val reporter = ProgressReporter(backgroundScope, recordingSave(), ::snapshot)

        reporter.start(VIDEO_ID)
        positionMs = 5_000
        advanceTimeBy(9_999)
        runCurrent()
        assertEquals("nothing before the period is up", 0, sends.size)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, sends.size)
        assertEquals(5.0, sends[0].position_s, 0.0)
        assertEquals(VIDEO_ID, sends[0].video_id)

        positionMs = 15_000
        advanceTimeBy(TEN_SECONDS)
        runCurrent()
        assertEquals(2, sends.size)
        assertEquals(15.0, sends[1].position_s, 0.0)

        reporter.release()
    }

    @Test
    fun aPauseReportsImmediately() = runTest {
        val reporter = ProgressReporter(backgroundScope, recordingSave(), ::snapshot)
        reporter.start(VIDEO_ID)

        // Three seconds in, well before the period: the viewer pressed pause and the position must be saved.
        positionMs = 3_000
        playing = false
        reporter.pause()
        runCurrent()

        assertEquals(1, sends.size)
        assertEquals(3.0, sends[0].position_s, 0.0)

        // And the ticker does not report a paused player.
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(1, sends.size)

        reporter.release()
    }

    @Test
    fun theEndIsReportedAsFinishedEvenAtZero() = runTest {
        val reporter = ProgressReporter(backgroundScope, recordingSave(), ::snapshot)
        reporter.start(VIDEO_ID)
        positionMs = 0

        reporter.finish()
        runCurrent()

        assertEquals(1, sends.size)
        assertTrue(sends[0].finished)
        assertEquals(DURATION_MS / 1_000.0, sends[0].duration_s, 0.0)

        reporter.release()
    }

    @Test
    fun openingAndLeavingWithinASecondWritesNothing() = runTest {
        val reporter = ProgressReporter(backgroundScope, recordingSave(), ::snapshot)
        reporter.start(VIDEO_ID)

        // `saveHistory`'s `if (pos < 1 && !finished) return`.
        positionMs = 900
        reporter.pause()
        reporter.stop()
        runCurrent()
        advanceTimeBy(TEN_SECONDS)
        runCurrent()

        assertEquals(0, sends.size)
        reporter.release()
    }

    @Test
    fun aBurstIsCoalescedIntoOneFollowingReport() = runTest {
        val gate = CompletableDeferred<Unit>()
        var concurrent = 0
        var maxConcurrent = 0
        val reporter = ProgressReporter(
            scope = backgroundScope,
            save = { body ->
                concurrent++
                maxConcurrent = maxOf(maxConcurrent, concurrent)
                if (sends.isEmpty()) gate.await()
                sends += body
                concurrent--
                ApiResult.Ok(HistorySaved(ok = true, finished = false))
            },
            snapshot = ::snapshot,
        )
        reporter.start(VIDEO_ID)

        // The first report goes out and stays on the wire.
        positionMs = 10_000
        advanceTimeBy(TEN_SECONDS)
        runCurrent()
        assertEquals(1, maxConcurrent)

        // Two more periods and a pause while it is still in flight: the queue keeps only the newest.
        positionMs = 20_000
        advanceTimeBy(TEN_SECONDS)
        runCurrent()
        positionMs = 30_000
        advanceTimeBy(TEN_SECONDS)
        runCurrent()
        positionMs = 40_000
        reporter.pause()
        runCurrent()
        assertEquals("still one at a time", 1, maxConcurrent)

        gate.complete(Unit)
        runCurrent()

        assertEquals("the first, then one coalesced follow-up", 2, sends.size)
        assertEquals(10.0, sends[0].position_s, 0.0)
        assertEquals("the newest position, not a queue of stale ones", 40.0, sends[1].position_s, 0.0)
        assertEquals(1, maxConcurrent)

        reporter.release()
    }

    @Test
    fun theLastPositionIsWrittenOnRelease() = runTest {
        // The hole the watch screen reported: `stop()` only queues, and the queue used to be cancelled with the
        // scope — so the position before Back, which is what resume reads, never left the device.
        val reporter = ProgressReporter(backgroundScope, recordingSave(), ::snapshot)
        reporter.start(VIDEO_ID)
        positionMs = 42_000

        val flush = reporter.release()
        runCurrent()

        assertEquals(1, sends.size)
        assertEquals(42.0, sends[0].position_s, 0.0)
        assertEquals(VIDEO_ID, sends[0].video_id)
        assertTrue("the caller can wait on the flush", flush?.isCompleted == true)
    }

    @Test
    fun aReleaseWithinASecondHasNothingToFlush() = runTest {
        val reporter = ProgressReporter(backgroundScope, recordingSave(), ::snapshot)
        reporter.start(VIDEO_ID)
        positionMs = 900

        // `saveHistory`'s guard, applied to the flush too: opening and immediately backing out writes nothing, so
        // there is no job to wait on either.
        val flush = reporter.release()
        runCurrent()

        assertEquals(0, sends.size)
        assertEquals(null, flush)
    }

    @Test
    fun nothingIsSentAfterRelease() = runTest {
        val reporter = ProgressReporter(backgroundScope, recordingSave(), ::snapshot)
        reporter.start(VIDEO_ID)
        positionMs = 5_000
        advanceTimeBy(TEN_SECONDS)
        runCurrent()
        assertEquals(1, sends.size)

        reporter.release()
        runCurrent()
        // The flush is the one report the release itself is allowed to make.
        assertEquals(2, sends.size)

        positionMs = 60_000
        advanceTimeBy(60_000)
        runCurrent()
        reporter.pause()
        reporter.stop()
        runCurrent()

        assertEquals("a report cannot outlive its player", 2, sends.size)
        assertEquals(null, reporter.release())
    }

    @Test
    fun eachVideoReportsItsOwnId() = runTest {
        val reporter = ProgressReporter(backgroundScope, recordingSave(), ::snapshot)
        reporter.start("first")
        positionMs = 12_000
        advanceTimeBy(TEN_SECONDS)
        runCurrent()

        reporter.start("second")
        positionMs = 22_000
        advanceTimeBy(TEN_SECONDS)
        runCurrent()

        assertEquals(listOf("first", "second"), sends.map { it.video_id })
        reporter.release()
    }

    @Test
    fun secondsAreFlooredLikeTheWebPlayer() {
        // `Math.floor(pos)`: the server's rows have always carried whole seconds.
        assertEquals(0.0, ProgressReporter.secondsOf(-5), 0.0)
        assertEquals(0.0, ProgressReporter.secondsOf(0), 0.0)
        assertEquals(1.0, ProgressReporter.secondsOf(1_999), 0.0)
        assertEquals(42.0, ProgressReporter.secondsOf(42_999), 0.0)
    }

    companion object {
        private const val VIDEO_ID = "dQw4w9WgXcQ"
        private const val TEN_SECONDS = 10_000L
        private const val DURATION_MS = 213_000L
    }
}
