package org.watchcraft.android.ui.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.player.PlaybackWarmer

/**
 * The warm-up the screen asks for, on virtual time: nothing before the first frame, one video at a time, and no
 * more than the warmer will accept as a new request.
 *
 * The gap assertion is the one worth having: [HomePrefetch] spaces its warms and
 * [PlaybackWarmer][org.watchcraft.android.player.PlaybackWarmer] drops any warm that arrives less than its own
 * `MIN_GAP_MS` after the last, so a gap under that would make every warm after the first a silent no-op — a
 * prefetch that looks like it runs and never does.
 */
class HomePrefetchTest {

    private val warmed = mutableListOf<String>()

    private fun prefetch(scope: CoroutineScope, startDelayMs: Long = 1_500, gapMs: Long = 4_500) =
        HomePrefetch(scope = scope, warm = { warmed += it }, startDelayMs = startDelayMs, gapMs = gapMs)

    @Test
    fun nothingIsWarmedBeforeTheFirstFrame() = runTest {
        val prefetch = prefetch(this)

        prefetch.schedule(listOf("a", "b"))
        runCurrent()
        advanceTimeBy(1_499)
        runCurrent()

        assertTrue(warmed.isEmpty())
    }

    @Test
    fun theFirstWarmGoesOutAfterTheStartDelayAndTheNextOneAGapLater() = runTest {
        val prefetch = prefetch(this)

        prefetch.schedule(listOf("a", "b", "c"))
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(listOf("a"), warmed)

        advanceTimeBy(4_499)
        runCurrent()
        assertEquals(listOf("a"), warmed)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("a", "b"), warmed)

        advanceUntilIdle()
        assertEquals(listOf("a", "b", "c"), warmed)
    }

    @Test
    fun aReloadReplacesThePlanItSupersedes() = runTest {
        val prefetch = prefetch(this)

        prefetch.schedule(listOf("old-1", "old-2", "old-3"))
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(listOf("old-1"), warmed)

        prefetch.schedule(listOf("new-1", "new-2"))
        advanceUntilIdle()

        // The row that was replaced is not warmed any further; the new plan starts from its own delay.
        assertEquals(listOf("old-1", "new-1", "new-2"), warmed)
    }

    @Test
    fun cancellingStopsThePlan() = runTest {
        val prefetch = prefetch(this)

        prefetch.schedule(listOf("a", "b"))
        prefetch.cancel()
        advanceUntilIdle()

        assertTrue(warmed.isEmpty())
    }

    @Test
    fun anEmptyFeedWarmsNothing() = runTest {
        val prefetch = prefetch(this)

        prefetch.schedule(emptyList())
        advanceUntilIdle()

        assertTrue(warmed.isEmpty())
    }

    @Test
    fun theGapIsWiderThanTheWarmersOwnThrottle() {
        // Compile-time constant on both sides, so this asserts the invariant and loads no Media3 class.
        assertTrue(HomePrefetch.GAP_MS > PlaybackWarmer.MIN_GAP_MS)
    }
}
