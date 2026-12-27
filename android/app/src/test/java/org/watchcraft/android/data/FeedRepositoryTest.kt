package org.watchcraft.android.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.model.HomeRow
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.getOrNull

/**
 * The endpoints and the page cache: home rows and a category page are read back the way
 * `frontend/src/lib/backCache.ts` hands them out — immediately, and with `reuse` only on a Back.
 */
class FeedRepositoryTest : RepositoryTest() {
    private val repo get() = FeedRepository(api)

    @Test
    fun homeAsksForTheRowCountTheScreenShowsAndCachesThem() = runBlocking {
        enqueueJson("[${Fixtures.HOME_ROW}]")
        val feed = repo

        val rows = feed.home(PROFILE_ID, perRow = 24).getOrNull()

        assertEquals("Cosy", rows?.single()?.title)
        assertEquals(11L, rows?.single()?.items?.single()?.id)
        val request = takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/feed/home?per_row=24", request.target)
        assertEquals(PROFILE_ID.toString(), request.headers["X-Profile-Id"])
        val cached = feed.cachedHome(PROFILE_ID)
        assertEquals(rows, cached?.value)
        assertFalse(cached?.reuse ?: true)
    }

    @Test
    fun theNewestVideosBecomeTheFirstRow() = runBlocking {
        latest = Fixtures.LATEST
        enqueueJson("[${Fixtures.HOME_ROW}]")
        val feed = repo

        val rows = feed.home(PROFILE_ID).getOrNull().orEmpty()

        assertEquals(listOf(HomeRow.LATEST, "category"), rows.map { it.kind })
        assertEquals("Science", rows.first().items.single().category)
        assertEquals(rows, feed.cachedHome(PROFILE_ID)?.value)
    }

    @Test
    fun nothingNewAddsNoRow() = runBlocking {
        latest = "[]"
        enqueueJson("[${Fixtures.HOME_ROW}]")

        assertEquals(listOf("category"), repo.home(PROFILE_ID).getOrNull()?.map { it.kind })
    }

    @Test
    fun theDefaultIsTheEndpointsOwnTwenty() = runBlocking {
        enqueueJson("[${Fixtures.HOME_ROW}]")
        val feed = repo

        feed.home(PROFILE_ID)

        assertEquals("/api/feed/home?per_row=20", takeRequest().target)
    }

    @Test
    fun aBackVisitReusesTheCachedRowsOnce() = runBlocking {
        enqueueJson("[${Fixtures.HOME_ROW}]")
        val feed = repo
        feed.home(PROFILE_ID)

        feed.markNavigation(returning = true)

        assertTrue(feed.cachedHome(PROFILE_ID)?.reuse ?: false)
        // One reuse per Back: a reload on the same page fetches fresh rows.
        assertFalse(feed.cachedHome(PROFILE_ID)?.reuse ?: true)
        assertEquals(1, requestCount)
    }

    @Test
    fun pagesAreCachedPerProfile() = runBlocking {
        enqueueJson("[${Fixtures.HOME_ROW}]")
        val feed = repo
        feed.home(PROFILE_ID)

        assertNotNull(feed.cachedHome(PROFILE_ID))
        assertNull(feed.cachedHome(8L))
    }

    @Test
    fun aFailedFetchLeavesThePreviousPageInPlace() = runBlocking {
        enqueueJson("[${Fixtures.HOME_ROW}]")
        val feed = repo
        feed.home(PROFILE_ID)
        enqueueJson("""{"detail":"auth required"}""", code = 401)

        assertEquals(ApiResult.Unauthorized, feed.home(PROFILE_ID))

        assertEquals("/api/feed/home?per_row=20", takeRequest().target)
        assertEquals(1, feed.cachedHome(PROFILE_ID)?.value?.size)
    }

    @Test
    fun droppingACardLocallyRewritesTheCachedRow() = runBlocking {
        enqueueJson("[${Fixtures.HOME_ROW}]")
        val feed = repo
        val rows = feed.home(PROFILE_ID).getOrNull().orEmpty()

        feed.putHome(PROFILE_ID, rows.map { it.copy(items = emptyList()) })

        assertEquals(true, feed.cachedHome(PROFILE_ID)?.value?.single()?.items?.isEmpty())
    }

    @Test
    fun categoryFeedSendsEveryFilterTheWebScreenSends() = runBlocking {
        enqueueJson("[${Fixtures.CANDIDATE}]")
        val feed = repo

        val items = feed.categoryFeed(
            categoryId = 3,
            status = FeedRepository.STATUS_PENDING,
            offset = 20,
            limit = 80,
            includeWatched = true,
            after = "2026-01-01T00:00:00Z",
            profileId = 9,
        ).getOrNull()

        assertEquals("A calm one", items?.single()?.summary)
        val request = takeRequest()
        assertEquals(
            "/api/feed/category/3?status=pending&offset=20&limit=80&include_watched=true&after=2026-01-01T00%3A00%3A00Z",
            request.target,
        )
        // The caller's frozen profile wins over the one the interceptor would stamp.
        assertEquals("9", request.headers["X-Profile-Id"])
    }

    @Test
    fun categoryFeedDefaultsToTheAcceptedRows() = runBlocking {
        enqueueJson("[${Fixtures.CANDIDATE}]")
        val feed = repo

        feed.categoryFeed(categoryId = 3)

        val request = takeRequest()
        assertEquals("/api/feed/category/3?status=accepted", request.target)
        assertEquals(PROFILE_ID.toString(), request.headers["X-Profile-Id"])
    }

    @Test
    fun theCategoryPageIsTheListAndItsRowsCachedTogether() = runBlocking {
        enqueueJson(Fixtures.CATEGORY)
        enqueueJson("[${Fixtures.CANDIDATE}]")
        val feed = repo

        val page = feed.categoryPage(PROFILE_ID, categoryId = 3, limit = 80).getOrNull()

        assertEquals("Cosy", page?.category?.name)
        assertEquals(11L, page?.items?.single()?.id)
        assertEquals("/api/categories/3", takeRequest().target)
        assertEquals("/api/feed/category/3?status=accepted&limit=80", takeRequest().target)
        val cached = feed.cachedCategory(PROFILE_ID, 3, FeedRepository.STATUS_ACCEPTED)
        assertEquals("Cosy", cached?.value?.category?.name)
        assertFalse(cached?.reuse ?: true)
    }

    @Test
    fun aCategoryThatIsGoneIsNotCached() = runBlocking {
        enqueueJson("""{"detail":"Not Found"}""", code = 404)
        val feed = repo

        assertEquals(ApiResult.HttpError(404, "Not Found"), feed.categoryPage(PROFILE_ID, categoryId = 99))

        assertNull(feed.cachedCategory(PROFILE_ID, 99, FeedRepository.STATUS_ACCEPTED))
        assertEquals(1, requestCount)
    }

    @Test
    fun categoriesListsTheProfilesLists() = runBlocking {
        enqueueJson("[${Fixtures.CATEGORY}]")
        val feed = repo

        val lists = feed.categories().getOrNull()

        assertEquals(3L, lists?.single()?.id)
        assertEquals("/api/categories", takeRequest().target)
    }

    @Test
    fun aChannelReferenceIsEscapedLikeTheWebClientEscapesIt() = runBlocking {
        enqueueJson(Fixtures.CHANNEL)
        val feed = repo

        val payload = feed.channel("@RickAstleyYT").getOrNull()

        assertEquals("Rick Astley", payload?.channel?.name)
        assertEquals(1, payload?.videos?.size)
        assertEquals("/api/channel/%40RickAstleyYT", takeRequest().target)
    }

    @Test
    fun shortsSendsTheExcludedIdsCommaJoined() = runBlocking {
        enqueueJson(Fixtures.SHORTS_PAGE)
        val feed = repo

        val page = feed.shorts(
            limit = 10,
            categoryId = 9,
            excludeIds = listOf("kXYiU_JCYtU", "dQw4w9WgXcQ"),
        ).getOrNull()

        assertEquals(1, page?.total?.toInt())
        assertNull(page?.next_offset)
        assertEquals(
            "/api/shorts?limit=10&category_id=9&exclude_ids=kXYiU_JCYtU%2CdQw4w9WgXcQ",
            takeRequest().target,
        )
    }

    @Test
    fun shortsLeavesOutWhatTheScreenDidNotAskFor() = runBlocking {
        enqueueJson(Fixtures.SHORTS_PAGE)
        val feed = repo

        feed.shorts(offset = 0, excludeIds = emptyList())

        assertEquals("/api/shorts?offset=0", takeRequest().target)
    }

    @Test
    fun addCandidatePostsTheVideoAndItsListTheWayTheWebDoes() = runBlocking {
        // `api.ts:243` `addCandidate(video_id, category_id)`: a bare JSON body, no query, no header of its own —
        // the profile comes from the shared client (`X-Profile-Id`), which is what decides whose list it joins.
        enqueueJson("""{"ok":true}""")
        val feed = repo

        val saved = feed.addCandidate(videoId = "dQw4w9WgXcQ", categoryId = 7).getOrNull()

        assertEquals(true, saved?.ok)
        val request = takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/candidates", request.target)
        assertEquals("""{"video_id":"dQw4w9WgXcQ","category_id":7}""", request.body?.utf8())
        assertEquals(PROFILE_ID.toString(), request.headers["X-Profile-Id"])
    }

    @Test
    fun shortsFeedsCarryTheirCountersOnTopOfTheList() = runBlocking {
        enqueueJson("[${Fixtures.SHORTS_FEED}]")
        val feed = repo

        val feeds = feed.shortsFeeds().getOrNull()
        val feed0 = feeds?.single()

        assertEquals("Clips", feed0?.category?.name)
        assertEquals("shorts", feed0?.category?.kind)
        assertEquals(4, feed0?.ready_count)
        assertEquals(1, feed0?.pending_count)
        assertEquals(0, feed0?.error_count)
        assertEquals(2, feed0?.caption_ready_count)
        assertEquals("/api/shorts/feeds", takeRequest().target)
    }
}
