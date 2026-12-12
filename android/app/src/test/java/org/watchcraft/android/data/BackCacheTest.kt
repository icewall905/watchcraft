package org.watchcraft.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The back cache's own contract, which is `frontend/src/lib/backCache.ts`'s: what is stored, the one reuse a
 * Back gets, and that a miss clears the flag as well.
 */
class BackCacheTest {
    private val cache = BackCache()

    @Test
    fun aStoredPageComesBackWithoutReuseOnANormalVisit() {
        cache.put("home|7", listOf("row"))

        val cached = cache.take<List<String>>("home|7")

        assertEquals(listOf("row"), cached?.value)
        assertFalse(cached?.reuse ?: true)
    }

    @Test
    fun aPageThatWasNeverStoredIsAMiss() {
        assertNull(cache.take<List<String>>("home|7"))
    }

    @Test
    fun oneBackReusesThePageAndTheNextReadDoesNot() {
        cache.put("home|7", listOf("row"))
        cache.markNavigation(returning = true)

        assertTrue(cache.take<List<String>>("home|7")?.reuse ?: false)
        // A reload on the same page (a tab switch, a retry) fetches fresh data, like `returning = false`.
        assertFalse(cache.take<List<String>>("home|7")?.reuse ?: true)
    }

    @Test
    fun aMissAlsoConsumesTheBackFlag() {
        cache.markNavigation(returning = true)

        assertNull(cache.take<List<String>>("home|7"))

        cache.put("home|7", listOf("row"))
        assertFalse(cache.take<List<String>>("home|7")?.reuse ?: true)
    }

    @Test
    fun aLinkNavigationIsNotABack() {
        cache.put("home|7", listOf("row"))
        cache.markNavigation(returning = false)

        assertFalse(cache.take<List<String>>("home|7")?.reuse ?: true)
    }

    @Test
    fun storingAPageAgainReplacesIt() {
        cache.put("category|7|3|accepted", "first")
        cache.put("category|7|3|accepted", "second")

        assertEquals("second", cache.take<String>("category|7|3|accepted")?.value)
        assertEquals(1, cache.size)
    }

    @Test
    fun theOldestPageIsDroppedOnceTheCacheIsFull() {
        val small = BackCache(capacity = 2)
        small.put("a", 1)
        small.put("b", 2)
        small.take<Int>("a")

        small.put("c", 3)

        assertNotNull(small.take<Int>("a"))
        assertNull(small.take<Int>("b"))
        assertEquals(2, small.size)
    }

    @Test
    fun aPageCanBeDroppedOrTheWholeCacheCleared() {
        cache.put("home|7", "rows")
        cache.remove("home|7")
        assertNull(cache.take<String>("home|7"))

        cache.put("home|7", "rows")
        cache.markNavigation(returning = true)
        cache.clear()

        assertEquals(0, cache.size)
        assertNull(cache.take<String>("home|7"))
    }
}
