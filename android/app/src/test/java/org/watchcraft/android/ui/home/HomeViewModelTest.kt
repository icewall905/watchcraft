package org.watchcraft.android.ui.home

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.watchcraft.android.data.BackCache
import org.watchcraft.android.data.FeedRepository
import org.watchcraft.android.data.Fixtures
import org.watchcraft.android.data.HistoryRepository
import org.watchcraft.android.data.RepositoryTest
import org.watchcraft.android.data.bodyText
import org.watchcraft.android.model.HistoryIn
import org.watchcraft.android.model.HomeRow
import org.watchcraft.android.model.HubJson

/**
 * The home screen's state against a real `GET /api/feed/home` on a `MockWebServer`, through the app's own HTTP
 * stack — so the request under test is the one Retrofit really sends.
 *
 * Three behaviours are the ticket's, and each fails loudly if the wiring drifts:
 *
 * - **a cold start asks for 24 rows** and publishes nothing before the answer,
 * - **a Back paints the cached page from the constructor, synchronously**, which is what makes the vertical list
 *   restore its offset against real rows rather than against a page of skeletons (the "exact focused card"
 *   acceptance),
 * - **dropping a card rewrites the page cache**, so a Back from the player does not bring it back.
 *
 * The clock is frozen, so the cards' meta lines are deterministic. The warm-up's *timing* is
 * [HomePrefetchTest]'s; here only its wiring is checked, because a test that waits on a real socket cannot also
 * own a virtual clock.
 */
class HomeViewModelTest : RepositoryTest() {

    private val dispatcher = StandardTestDispatcher()
    private val cache = BackCache()
    private val warmed = mutableListOf<String>()

    @Before
    fun installMain() {
        // `viewModelScope` is `Dispatchers.Main.immediate`; every coroutine the view model starts lands here.
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun restoreMain() {
        Dispatchers.resetMain()
    }

    private fun viewModel(feed: FeedRepository) = HomeViewModel(
        feed = feed,
        history = HistoryRepository(api),
        profileId = RepositoryTest.PROFILE_ID,
        baseUrl = BASE,
        warmVideo = { id, _ -> warmed += id },
        clock = { NOW },
        compute = UnconfinedTestDispatcher(dispatcher.scheduler),
    )

    @Test
    fun aColdStartAsksForTheRowCountTheScreenShows() = runTest(dispatcher) {
        server.enqueue(json("[${Fixtures.HOME_ROW}]"))
        val viewModel = viewModel(FeedRepository(api, cache))

        // Nothing is published before the answer: no mapping, no prefetch, no data work on the first frame.
        assertNull(viewModel.state.value.content)
        assertTrue(viewModel.state.value.loading)

        val state = viewModel.state.first { it.content != null }

        assertEquals("Cosy", state.content?.sections?.single()?.title)
        assertEquals(Fixtures.VIDEO_ID, state.content?.hero?.videoId)
        assertFalse(state.loading)
        assertFalse(state.failed)
        val request = takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/feed/home?per_row=24", request.target)
    }

    @Test
    fun theHeroIsWarmedOnceTheRowsAreThere() = runTest(dispatcher) {
        server.enqueue(json("[${Fixtures.HOME_ROW}]"))
        val viewModel = viewModel(FeedRepository(api, cache))
        viewModel.state.first { it.content != null }

        advanceUntilIdle()

        // The hero is also the row's first card, so it is warmed once: the web's dedupe.
        assertEquals(listOf(Fixtures.VIDEO_ID), warmed)
    }

    @Test
    fun aCardIsWarmedOnlyAfterTheViewerStaysOnIt() = runTest(dispatcher) {
        server.enqueue(json("[${Fixtures.HOME_ROW}]"))
        val viewModel = viewModel(FeedRepository(api, cache))
        viewModel.state.first { it.content != null }
        advanceUntilIdle()
        warmed.clear()

        viewModel.cardFocused("passedOver1")
        advanceTimeBy(HomeViewModel.FOCUS_DWELL_MS / 2)
        viewModel.cardFocused("settledOn01")
        advanceUntilIdle()

        assertEquals(listOf("settledOn01"), warmed)
    }

    @Test
    fun nothingIsWarmedWhileTheScreenIsHidden() = runTest(dispatcher) {
        server.enqueue(json("[${Fixtures.HOME_ROW}]"))
        val viewModel = viewModel(FeedRepository(api, cache))
        viewModel.state.first { it.content != null }
        viewModel.setVisible(false)

        viewModel.cardFocused("settledOn01")
        advanceUntilIdle()
        assertEquals(emptyList<String>(), warmed)

        // Back on screen: the plan is asked for again.
        viewModel.setVisible(true)
        advanceUntilIdle()
        assertEquals(listOf(Fixtures.VIDEO_ID), warmed)
    }

    @Test
    fun aBackPaintsTheCachedPageBeforeAnyRequest() = runTest(dispatcher) {
        val feed = FeedRepository(api, cache)
        feed.putHome(RepositoryTest.PROFILE_ID, rowsOf())
        // The navigation layer says this visit is a Back: `backCache.fromBackCache`'s `reuse`.
        feed.markNavigation(returning = true)

        val viewModel = viewModel(feed)

        // Synchronously, in the constructor: the list's saved offset needs the rows in the first composition.
        assertNotNull(viewModel.state.value.content)
        assertFalse(viewModel.state.value.loading)
        assertEquals(Fixtures.VIDEO_ID, viewModel.state.value.content?.hero?.videoId)

        advanceUntilIdle()
        assertEquals("a Back asks for nothing", 0, requestCount)
    }

    @Test
    fun aNormalVisitPaintsTheCacheAndStillRefreshes() = runTest(dispatcher) {
        val feed = FeedRepository(api, cache)
        feed.putHome(RepositoryTest.PROFILE_ID, rowsOf())
        server.enqueue(json("[]"))

        val viewModel = viewModel(feed)

        assertNotNull(viewModel.state.value.content)
        val refreshed = viewModel.state.first { !it.loading && it.content?.isEmpty == true }

        assertEquals("/api/feed/home?per_row=24", takeRequest().target)
        assertTrue(refreshed.content?.isEmpty ?: false)
    }

    @Test
    fun notInterestedDropsTheCardFromTheRowsAndTheCache() = runTest(dispatcher) {
        server.enqueue(json("[${Fixtures.HOME_ROW}]"))
        val feed = FeedRepository(api, cache)
        val viewModel = viewModel(feed)
        viewModel.state.first { it.content?.cards?.isNotEmpty() == true }

        viewModel.dismiss(Fixtures.VIDEO_ID)

        val dropped = viewModel.state.first { it.content?.cards?.isEmpty() == true }
        assertNull(dropped.content?.hero)
        // ... and from the page cache, so a Back from the player does not bring it back.
        assertEquals(true, feed.cachedHome(RepositoryTest.PROFILE_ID)?.value?.single()?.items?.isEmpty())
        // A dismiss is local: nothing goes to the server beyond the feed read.
        assertEquals(1, requestCount)
    }

    @Test
    fun aWatchedVideoLeavesEveryRowButAHandPickedOne() = runTest(dispatcher) {
        latest = Fixtures.LATEST
        val manual = Fixtures.HOME_ROW.replace("\"category_id\":3,\"items\"", "\"category_id\":4,\"manual\":true,\"items\"")
        server.enqueue(json("[${Fixtures.HOME_ROW},$manual]"))
        val viewModel = viewModel(FeedRepository(api, cache))
        viewModel.state.first { it.content?.cards?.size == 3 }

        server.enqueue(json("""{"ok":true,"finished":true}"""))
        HistoryRepository(api).save(HistoryIn(video_id = Fixtures.VIDEO_ID, position_s = 212.0, duration_s = 213.0))

        val left = viewModel.state.first { it.content?.cards?.size == 1 }.content
        assertNull(left?.latest)
        assertEquals(4L, left?.rows?.single { it.cards.isNotEmpty() }?.categoryId)
    }

    @Test
    fun seenItPostsTheVideoAndThenDropsIt() = runTest(dispatcher) {
        server.enqueue(json("[${Fixtures.HOME_ROW}]"))
        val viewModel = viewModel(FeedRepository(api, cache))
        viewModel.state.first { it.content != null }
        server.enqueue(json("""{"ok":true,"dismissed":1}"""))

        viewModel.markSeen(Fixtures.VIDEO_ID)

        val state = viewModel.state.first { it.notice != null }
        assertEquals(HomeViewModel.SeenNotice, state.notice)
        assertTrue(state.content?.cards?.isEmpty() ?: false)
        takeRequest() // the feed
        val seen = takeRequest()
        assertEquals("POST", seen.method)
        assertEquals("/api/history/seen", seen.target)
        assertEquals("""{"video_id":"${Fixtures.VIDEO_ID}"}""", seen.bodyText())
    }

    @Test
    fun aSeenItTheServerRefusedLeavesTheCardAndSaysSo() = runTest(dispatcher) {
        server.enqueue(json("[${Fixtures.HOME_ROW}]"))
        val viewModel = viewModel(FeedRepository(api, cache))
        viewModel.state.first { it.content != null }
        server.enqueue(json("""{"detail":"nope"}""", code = 500))

        viewModel.markSeen(Fixtures.VIDEO_ID)

        val state = viewModel.state.first { it.notice != null }
        assertEquals(HomeViewModel.SeenFailedNotice, state.notice)
        assertEquals(1, state.content?.cards?.size)
    }

    @Test
    fun aFailedLoadKeepsTheRowsItHadAndOffersARetry() = runTest(dispatcher) {
        val feed = FeedRepository(api, cache)
        feed.putHome(RepositoryTest.PROFILE_ID, rowsOf())
        server.enqueue(json("""{"detail":"boom"}""", code = 500))
        val viewModel = viewModel(feed)

        val failed = viewModel.state.first { it.failed }

        assertNotNull("the page a viewer was reading stays on screen", failed.content)
        assertFalse(failed.loading)

        // ... and the retry asks again.
        server.enqueue(json("[${Fixtures.HOME_ROW}]"))
        viewModel.refresh()
        val recovered = viewModel.state.first { !it.failed && !it.loading }

        assertNotNull(recovered.content)
        assertEquals(2, requestCount)
    }

    @Test
    fun aNoticeIsClearedOnceTheScreenHasShownIt() = runTest(dispatcher) {
        server.enqueue(json("[${Fixtures.HOME_ROW}]"))
        val viewModel = viewModel(FeedRepository(api, cache))
        viewModel.state.first { it.content != null }

        viewModel.noticeShown()

        assertNull(viewModel.state.value.notice)
    }

    /** The fixture as the one-row feed `GET /api/feed/home` answers with. */
    private fun rowsOf(): List<HomeRow> = HubJson.decodeFromString("[${Fixtures.HOME_ROW}]")

    companion object {
        private const val BASE = "https://hub.example"

        /** 2026-01-01T00:00:00Z, the fixtures' own `published_at`. */
        private const val NOW = 1_767_225_600_000L
    }
}
