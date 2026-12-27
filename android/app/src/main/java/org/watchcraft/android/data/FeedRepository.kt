package org.watchcraft.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.watchcraft.android.model.Candidate
import org.watchcraft.android.model.Category
import org.watchcraft.android.model.HomeItem
import org.watchcraft.android.model.HomeRow
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.CandidateIn
import org.watchcraft.android.net.ChannelPayload
import org.watchcraft.android.net.HubApi
import org.watchcraft.android.net.HubPath
import org.watchcraft.android.net.OkOut
import org.watchcraft.android.net.ShortsFeed
import org.watchcraft.android.net.ShortsPage
import org.watchcraft.android.net.apiCall

/**
 * A category page as the category screen shows it: the list itself for its header, and its rows of
 * candidates. `routes/category/[id]/+page.svelte` caches exactly this pair under one back-cache key, so the
 * screen comes back with its header, its cards and its scroll position in one piece.
 */
data class CategoryPage(
    val category: Category,
    val items: List<Candidate>,
)

/**
 * The feed screens' data: home rows, the category grid, the list of lists, a channel, the shorts feed.
 *
 * The two pages a viewer returns to constantly — home and a category — are cached in memory, ported from
 * `frontend/src/lib/backCache.ts` rather than invented: [markNavigation], [cachedHome] and [cachedCategory]
 * are the TS module's `markNavigation`/`fromBackCache`, and the fetch functions write the entry the way
 * `toBackCache` does. A screen reads the cache first, paints it, and only refetches when the entry says this
 * visit was not a Back ([Cached.reuse] is false) — stale-while-revalidate, with the stale value kept for one
 * Back exactly as the web app keeps it.
 *
 * Everything is a `suspend` function returning an [ApiResult]; nothing here throws, and nothing decides what
 * a `401` means beyond reporting it as [ApiResult.Unauthorized].
 *
 * @param cache the page cache, shared by every screen through the container when the app is wired
 *   (N-07). A test passes its own, or none: a fresh one per repository is the right default.
 */
class FeedRepository(
    private val api: HubApi,
    private val cache: BackCache = BackCache(),
) {
    /**
     * Tells the cache what kind of navigation is opening the next page — true for Back (`popstate`), false
     * for a link or a tab switch. The navigation layer (N-07) calls this before a screen loads.
     */
    fun markNavigation(returning: Boolean) = cache.markNavigation(returning)

    // ---- home ---------------------------------------------------------------------------------------

    /** The home rows [home] last fetched for [profileId], or `null` if this profile has none yet. */
    fun cachedHome(profileId: Long?): Cached<List<HomeRow>>? = cache.take(homeKey(profileId))

    /**
     * `GET /api/feed/home?per_row=`: the home rows, and the home back-cache entry after them.
     *
     * [perRow] defaults to the endpoint's own 20; the home screen asks for 24 (`api.home(24)`), which is why
     * the caller decides rather than a constant in here.
     *
     * `GET /api/feed/latest` runs beside it and becomes the first row. Rows matter more: without an answer (an older
     * server, a failure) or with nothing new, the page is the home rows alone.
     */
    suspend fun home(profileId: Long?, perRow: Int = DEFAULT_PER_ROW): ApiResult<List<HomeRow>> = coroutineScope {
        val latest = async { apiCall { api.latest() } }
        val result = apiCall { api.home(perRow) }
        if (result !is ApiResult.Ok) {
            latest.cancel()
            return@coroutineScope result
        }
        val picks = (latest.await() as? ApiResult.Ok)?.value.orEmpty()
        val rows = if (picks.isEmpty()) result.value else listOf(latestRow(picks)) + result.value
        cache.put(homeKey(profileId), rows)
        ApiResult.Ok(rows)
    }

    private fun latestRow(picks: List<HomeItem>) =
        HomeRow(kind = HomeRow.LATEST, title = "New on your playlists", emoji = "✨", items = picks)

    /**
     * Stores [rows] as the home page's cache entry without a request: what the home screen does after it
     * drops a card locally (dismissed, seen), so a Back does not bring the card back.
     */
    fun putHome(profileId: Long?, rows: List<HomeRow>) = cache.put(homeKey(profileId), rows)

    // ---- categories ---------------------------------------------------------------------------------

    /** `GET /api/categories`: this profile's lists, in display order. Not cached: it is small and must be
     * current, since the lists are what a viewer edits elsewhere. */
    suspend fun categories(): ApiResult<List<Category>> = apiCall { api.categories() }

    /** `GET /api/categories/{id}`: one list. */
    suspend fun category(id: Long): ApiResult<Category> = apiCall { api.category(id) }

    /**
     * `POST /api/candidates`: put [videoId] in [categoryId] by hand — the watch screen's "Save to playlist".
     *
     * The web's `addCandidate` (`api.ts:243`) is the same call, from its add-to-playlist dialog. A manual add is
     * accepted without the curator's vote, so the answer is only `{"ok": true}`; the card then shows up in the
     * category's accepted page once the worker has enriched it.
     *
     * Nothing is invalidated in [BackCache] here: the list that changed is a category page, which the category
     * screen refetches on the next visit anyway (its own `backKey`), and a guessed edit would be a page the server
     * never sent.
     */
    suspend fun addCandidate(videoId: String, categoryId: Long): ApiResult<OkOut> =
        apiCall { api.addCandidate(CandidateIn(video_id = videoId, category_id = categoryId)) }

    /**
     * `GET /api/feed/category/{id}?status=&offset=&limit=&include_watched=&after=`: one page of candidates.
     *
     * The category screen normally goes through [categoryPage]; this is the raw endpoint, for paging past
     * the first page.
     */
    suspend fun categoryFeed(
        categoryId: Long,
        status: String = STATUS_ACCEPTED,
        offset: Int? = null,
        limit: Int? = null,
        includeWatched: Boolean? = null,
        after: String? = null,
        profileId: Long? = null,
    ): ApiResult<List<Candidate>> = apiCall {
        api.categoryFeed(
            id = categoryId,
            status = status,
            offset = offset,
            limit = limit,
            includeWatched = includeWatched,
            after = after,
            profileId = profileId,
        )
    }

    /** The category page [categoryPage] last fetched for this profile and tab, or `null`. */
    fun cachedCategory(profileId: Long?, categoryId: Long, tab: String = STATUS_ACCEPTED): Cached<CategoryPage>? =
        cache.take(categoryKey(profileId, categoryId, tab))

    /**
     * The category screen's load: `GET /api/categories/{id}`, then `GET /api/feed/category/{id}`, cached
     * together — the two calls `loadItems()` in `routes/category/[id]/+page.svelte` makes and the one entry it
     * stores.
     *
     * A failure of either call is returned as it came: a list that is gone (`404`) is a "not found" screen,
     * and [ApiResult.Unauthorized] still means the session went away.
     */
    suspend fun categoryPage(
        profileId: Long?,
        categoryId: Long,
        tab: String = STATUS_ACCEPTED,
        offset: Int? = null,
        limit: Int? = null,
        includeWatched: Boolean? = null,
        after: String? = null,
    ): ApiResult<CategoryPage> {
        val category = when (val fetched = category(categoryId)) {
            is ApiResult.Ok -> fetched.value
            is ApiResult.HttpError -> return fetched
            is ApiResult.Network -> return fetched
            is ApiResult.Unauthorized -> return fetched
        }
        return when (val fetched = categoryFeed(categoryId, tab, offset, limit, includeWatched, after, profileId)) {
            is ApiResult.Ok -> {
                val page = CategoryPage(category, fetched.value)
                putCategory(profileId, categoryId, tab, page)
                ApiResult.Ok(page)
            }

            is ApiResult.HttpError -> fetched
            is ApiResult.Network -> fetched
            is ApiResult.Unauthorized -> fetched
        }
    }

    /**
     * Stores [page] as a category tab's cache entry without a request, after cards were dropped locally —
     * `toBackCache(backKey(), { cat, items })` in the web screen.
     */
    fun putCategory(profileId: Long?, categoryId: Long, tab: String, page: CategoryPage) =
        cache.put(categoryKey(profileId, categoryId, tab), page)

    // ---- channel & shorts ---------------------------------------------------------------------------

    /** `GET /api/channel/{ref}`: a channel by id or `@handle`, with its latest videos. */
    suspend fun channel(ref: String): ApiResult<ChannelPayload> = apiCall { api.channel(HubPath.segment(ref)) }

    /** `GET /api/shorts/feeds`: the shorts feeds and how many clips each can serve. */
    suspend fun shortsFeeds(): ApiResult<List<ShortsFeed>> = apiCall { api.shortsFeeds() }

    /**
     * `GET /api/shorts?limit=&offset=&category_id=&exclude_ids=`: one page of local clips.
     *
     * [excludeIds] goes out as one comma-joined parameter — `exclude_ids=a,b` — because that is the shape
     * the server splits on (`core.py` `shorts_feed`); an empty list is dropped, like `q()` drops `''`.
     */
    suspend fun shorts(
        limit: Int? = null,
        offset: Int? = null,
        categoryId: Long? = null,
        excludeIds: List<String>? = null,
    ): ApiResult<ShortsPage> = apiCall {
        api.shorts(
            limit = limit,
            offset = offset,
            categoryId = categoryId,
            excludeIds = excludeIds?.joinToString(",")?.takeIf { it.isNotEmpty() },
        )
    }

    // ---- cache keys ---------------------------------------------------------------------------------

    /** `home|` and `home|<profileId>`, as `+page.svelte` builds it from `session.profile?.id ?? ''`. */
    private fun homeKey(profileId: Long?): String = "home|${profileId ?: ""}"

    /** `category|<profileId>|<id>|<tab>`, the `backKey()` of the category screen. */
    private fun categoryKey(profileId: Long?, categoryId: Long, tab: String): String =
        "category|${profileId ?: ""}|$categoryId|$tab"

    companion object {
        /** `api.home()`'s own default, and the endpoint's (`home_feed(per_row: int = 20)`). */
        const val DEFAULT_PER_ROW = 20

        /** `api.categoryFeed()`'s default: the rows a viewer is meant to see. */
        const val STATUS_ACCEPTED = "accepted"

        /** The rows the agent found but nobody has kept or dropped yet. */
        const val STATUS_PENDING = "pending"

        /** The rows that were turned down. */
        const val STATUS_REJECTED = "rejected"

        /** Every row, whatever its state. */
        const val STATUS_ALL = "all"
    }
}
