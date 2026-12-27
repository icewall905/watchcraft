package org.watchcraft.android.ui.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.watchcraft.android.data.FeedRepository
import org.watchcraft.android.data.HistoryRepository
import org.watchcraft.android.model.HomeRow
import org.watchcraft.android.net.ApiResult

/**
 * What the home screen draws, and the two things a feed can be doing at once.
 *
 * [content] survives a failed load on purpose: stale rows with an error strip above them are worth more to a
 * viewer than an empty page, and it is what `routes/+page.svelte` does (`rows = rows ?? []` keeps the rows it
 * had). A `null` [content] therefore means "nothing has ever arrived", not "the last try failed".
 *
 * @property loading a request is on its way. It only drives the skeleton when [content] is `null`: a refresh of
 *   rows already on screen must not replace them with placeholders.
 * @property failed the last load failed. The screen shows a retry, above the rows when it has them.
 * @property notice one line to say at the top: the result of "Seen it", or why it did not work. Cleared by
 *   [HomeViewModel.noticeShown] once the screen has drawn it, so it does not outlive the visit.
 */
@Immutable
data class HomeUiState(
    val content: HomeContent? = null,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val notice: String? = null,
    /** Cards that left because they were watched, and the card that takes the ring: keys of [HomeCardRef]. */
    val moved: Map<String, String> = emptyMap(),
)

/**
 * The home screen's state: the feed, the two card actions, and the prefetch that runs behind them.
 *
 * ### The cold-start path, which is this screen's acceptance
 *
 * `TV cold start → focused hero ≤ 2 s`. Nothing here can be measured on this machine, so the class is built to
 * keep the first frames cheap instead:
 *
 * - **The constructor asks the back cache, not the network.** A cold start finds no entry and does no data work
 *   at all before the caller composes the screen; [refresh] is the only network call, and it is a coroutine.
 * - **Mapping happens off the main thread** ([compute]), when the rows arrive — never during the first frame.
 *   The one exception is the cached seed in [init], which *must* be synchronous: the rows have to be in the
 *   state the first composition reads, or the vertical list restores its scroll offset against a page of
 *   skeletons and the acceptance ("Back from the player restores the exact focused card") fails.
 * - **The prefetch is behind a delay and an interval** ([HomePrefetch]): the hero's manifest is asked for after
 *   the first frame, not before it, and never on the main thread's critical path.
 *
 * ### Cache semantics
 *
 * The cache read is `FeedRepository.cachedHome` — the port of `frontend/src/lib/backCache.ts`. Its `reuse` flag
 * says this visit is a Back, in which case the cached rows are the answer and no request is made; otherwise the
 * rows are painted from the cache and refreshed under them (stale-while-revalidate), exactly like the web.
 * A card dropped by an action is written back with `FeedRepository.putHome`, so a Back does not resurrect it.
 *
 * @param profileId whose feed this is; part of the cache key, so two profiles never share a page.
 * @param baseUrl the saved server, for absolute thumbnail URLs (see [homeContent]).
 * @param warmVideo `PlayerController.warm(id)` (N-15). Called only by [HomePrefetch], only for the hero and one
 *   card per row, always on this view model's scope and always after [HomePrefetch.START_DELAY_MS]. The default
 *   warms nothing, so a preview and a test need no player.
 * @param clock the clock for the "3 d ago" on the cards: read once per mapping pass, not once per card.
 * @param compute where a feed is mapped. `Dispatchers.Default` in the app; a test passes its own.
 */
class HomeViewModel(
    private val feed: FeedRepository,
    private val history: HistoryRepository,
    private val profileId: Long?,
    private val baseUrl: String,
    private val warmVideo: (videoId: String, force: Boolean) -> Unit = { _, _ -> },
    private val clock: () -> Long = System::currentTimeMillis,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val prefetch = HomePrefetch(viewModelScope, warm = { id: String -> warmVideo(id, false) })

    /** Whether the screen is drawn; nothing is warmed while the player (or anything else) is on top. */
    private var visible = true

    /** The pending focus warm: only a card the viewer stays on is asked for, not every card passed over. */
    private var focusWarm: Job? = null
    private val _state = MutableStateFlow(HomeUiState())

    /** The feed the screen draws. */
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    /** The rows the feed was mapped from: dropping a card rewrites these and the cache with them. */
    private var rows: List<HomeRow> = emptyList()

    /** One action at a time: a drop rewrites [rows] under a lock so two menus cannot clobber each other. */
    private val drops = Mutex()
    private var loadJob: Job? = null
    private var seenJob: Job? = null

    init {
        val cached = feed.cachedHome(profileId)
        if (cached != null) {
            rows = cached.value
            publish(content = map(cached.value), loading = false, failed = false)
        }
        // `if (!back?.reuse) load()`: a Back shows what it left and asks for nothing.
        if (cached?.reuse != true) refresh()
        // This view model outlives the player on top of it, so nothing else would take a watched card away.
        viewModelScope.launch { HistoryRepository.watchedVideos.collect { dropCard(it, watched = true) } }
    }

    /**
     * `GET /api/feed/home?per_row=24`, again or for the first time.
     *
     * The rows on screen stay while it runs, so a retry from the error strip does not blank the page. A `401`
     * lands in [HomeUiState.failed] like any other failure: sending the viewer to sign-in is the auth gate's
     * decision (N-24), not a feed screen's.
     */
    fun refresh() {
        loadJob?.cancel()
        _state.update { it.copy(loading = true, failed = false) }
        loadJob = viewModelScope.launch {
            when (val result = feed.home(profileId, PER_ROW)) {
                is ApiResult.Ok -> {
                    val content = withContext(compute) { map(result.value) }
                    rows = result.value
                    publish(content = content, loading = false, failed = false)
                }

                is ApiResult.HttpError, is ApiResult.Network, is ApiResult.Unauthorized ->
                    _state.update { it.copy(loading = false, failed = true) }
            }
        }
    }

    /**
     * "Not interested": drop the card from the rows, now and from the page cache.
     *
     * Local only, because the web's dismiss is local too — the card comes back on the next feed the server
     * sends, which is the difference between hiding a card and telling the curator ([markSeen]). A viewer who
     * meant the latter has both in the same menu.
     */
    fun dismiss(cardId: String) {
        if (rows.isEmpty()) return
        viewModelScope.launch { dropCard(cardId) }
    }

    /**
     * "Seen it": `POST /api/history/seen`, then drop the card.
     *
     * The card is dropped only once the server has said so. Failing quietly would be worse than the web's toast:
     * the next feed would offer the same video again and the menu would look broken — so a failure says why in
     * [HomeUiState.notice] and leaves the card where it is.
     */
    fun markSeen(cardId: String) {
        seenJob?.cancel()
        seenJob = viewModelScope.launch {
            when (history.markSeen(cardId)) {
                is ApiResult.Ok -> {
                    dropCard(cardId)
                    _state.update { it.copy(notice = SeenNotice) }
                }

                else -> _state.update { it.copy(notice = SeenFailedNotice) }
            }
        }
    }

    /** The screen has shown [HomeUiState.notice]; drop it so it is not drawn again on the way back. */
    fun noticeShown() {
        if (_state.value.notice != null) _state.update { it.copy(notice = null) }
    }

    /**
     * A card got focus: warm it once the viewer has stayed on it for [FOCUS_DWELL_MS], the web's
     * `VideoCard` `onFocus` warm. A fast scroll cannot become a burst of extractions: only the card focus
     * stays on is asked for.
     */
    fun cardFocused(cardId: String) {
        focusWarm?.cancel()
        focusWarm = viewModelScope.launch {
            delay(FOCUS_DWELL_MS)
            // Forced past the warmer's four-second gap: the prefetch plan's own warms keep that gap fresh, and
            // without this the card the viewer actually chose was the one dropped. The dwell is the rate limit.
            if (visible) warmVideo(cardId, true)
        }
    }

    /** The screen came into view or left it; leaving drops the plan, returning asks for what is still cold. */
    fun setVisible(shown: Boolean) {
        if (visible == shown) return
        visible = shown
        if (shown) {
            _state.value.content?.let { prefetch.schedule(it.prefetchIds()) }
        } else {
            prefetch.cancel()
            focusWarm?.cancel()
        }
    }

    override fun onCleared() {
        // `ViewModel.onCleared` is documented as empty and not to be called; only the plan needs stopping.
        prefetch.cancel()
    }

    /**
     * Rewrites the rows minus one card, and the cache with them.
     *
     * The rewrite is why a Back works: `FeedRepository.putHome` replaces the entry the next visit is seeded
     * from, so a card dismissed here does not reappear a frame after the player closes. The hero is re-picked
     * from the rewritten rows rather than filtered out of the content, because that is what the web does: drop
     * the top pick and the row's next video becomes the hero.
     */
    private suspend fun dropCard(cardId: String, watched: Boolean = false) = drops.withLock {
        val kept = rows.map { row ->
            // A hand-picked list keeps what was watched: it was saved to come back to.
            if (watched && row.manual) row else row.copy(items = row.items.filterNot { item -> item.video?.id == cardId })
        }
        if (kept == rows) return@withLock
        rows = kept
        feed.putHome(profileId, kept)
        val current = _state.value
        val content = withContext(compute) { map(kept) }
        if (watched) {
            val before = current.content
            val moved = before?.cards.orEmpty().filter { it.id == cardId && content.card(it.key) == null }
                .mapNotNull { gone -> before?.neighbourOf(gone)?.let { gone.key to it } }
            _state.update { it.copy(moved = it.moved + moved) }
        }
        publish(content = content, loading = current.loading, failed = current.failed)
    }

    /** Publishes [content] and asks for the warms it justifies. */
    private fun publish(content: HomeContent, loading: Boolean, failed: Boolean) {
        _state.update { it.copy(content = content, loading = loading, failed = failed) }
        if (visible) prefetch.schedule(content.prefetchIds())
    }

    private fun map(rows: List<HomeRow>): HomeContent = homeContent(rows, baseUrl, clock())

    companion object {
        /** How long a card must keep focus before it is warmed. */
        const val FOCUS_DWELL_MS = 600L

        /** `api.home(24)`: the web screen's `per_row`, and the number of cards a row shows. */
        const val PER_ROW = 24

        /** `toast.success("Marked as seen. The AI won't suggest it again.")` in the web screen. */
        const val SeenNotice = "Marked as seen. The AI won't suggest it again."

        /** `toast.error('Could not mark it as seen.')`. */
        const val SeenFailedNotice = "Could not mark it as seen."
    }
}
