package org.watchcraft.android.ui.home

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import org.watchcraft.android.model.HomeItem
import org.watchcraft.android.model.HomeRow
import org.watchcraft.android.model.Video
import org.watchcraft.android.ui.common.HeroBannerModel
import org.watchcraft.android.ui.common.HubFormat
import org.watchcraft.android.ui.common.HubThumb
import org.watchcraft.android.ui.common.HubThumbQuality
import org.watchcraft.android.ui.common.VideoCardModel
import org.watchcraft.android.ui.common.toCardModel
import java.time.Instant
import java.time.ZoneId

/**
 * The home feed, resolved: what the screen draws and nothing it has to work out.
 *
 * This is the ticket's "one mapping, once per feed". The hero is picked here instead of inside a composable,
 * every card's thumbnail URL is already absolute and every duration, count and "3 d ago" is already a string,
 * because the alternative — deriving any of those while a D-pad move recomposes a row — is what makes a
 * Compose home screen cost frames on a weak TV SoC. The mapping is a pure function of the DTOs, the saved
 * server and the clock ([homeContent]), so it is unit-tested on the JVM and a preview needs no server.
 *
 * The shape is `frontend/src/routes/+page.svelte`'s: the newest videos of all playlists open the page
 * (`LatestShowcase.svelte`), then `continue`, `category` and `subscriptions` rows in the order the
 * server sent them. Two things the web has and this does not, both because they are not part of the feed:
 * `session.categories` (so the hero's second button says "All of <row title>", not the playlist's renamed
 * title) and the SSE agent store (so an empty row says the curator is looking, without its live state).
 *
 * @property hero the top pick, or `null` when no category row has a video in its first slot — the screen then
 *   draws its welcome block where the hero would be.
 * @property sections every row of the feed, in the server's order, including the empty ones (an empty
 *   playlist row is information: the curator is still looking).
 * @property cards every focusable card, flattened in reading order, so a menu can name what is focused and a
 *   card that disappears can hand focus to its neighbour.
 */
@Immutable
data class HomeContent(
    val hero: HomeHero?,
    val sections: List<HomeSection>,
    val cards: List<HomeCardRef>,
    /** What the hero shows while a card of the latest row has focus, by video id. Empty without that row. */
    val stages: Map<String, HeroBannerModel> = emptyMap(),
) {
    /** "New on your playlists", drawn right under the hero it drives; `null` when there is nothing new. */
    val latest: HomeSection? = sections.firstOrNull { it.kind == HomeRowKind.Latest }

    /** The rows below it. */
    val rows: List<HomeSection> = sections.filter { it.kind != HomeRowKind.Latest }

    /** True when the feed arrived with no rows at all: a profile whose playlists are all new. */
    val isEmpty: Boolean get() = sections.isEmpty()

    /** The card with this [HomeCardRef.key], or `null` when its row no longer holds it. */
    fun card(key: String): HomeCardRef? = cards.firstOrNull { it.key == key }

    /**
     * The card focus should move to when [card] is dropped: the next one in its row, or the previous one when
     * it was the last.
     *
     * A D-pad user who marks a card as seen must not lose the ring: the dropped card leaves the composition,
     * so without an explicit successor focus goes nowhere and the next key press starts from the top of the
     * screen. Removing the last card of a row returns `null`, and the caller falls back to the hero.
     */
    fun neighbourOf(card: HomeCardRef): String? {
        val siblings = cards.filter { it.sectionKey == card.sectionKey }
        val index = siblings.indexOfFirst { it.id == card.id }
        if (index < 0) return null
        return (siblings.getOrNull(index + 1) ?: siblings.getOrNull(index - 1))?.key
    }

    /**
     * The videos worth warming before anybody presses play: the hero and the first card of every row, in the
     * order they are drawn and deduplicated — the web's `warmLikely()` in `routes/+page.svelte`.
     *
     * Ten is the web's cap (`targets.slice(0, 10)`): past that the server is asked for more extractions than a
     * viewer will reach in the next minute, and each one is real work in the extractor.
     */
    fun prefetchIds(): List<String> {
        val ids = LinkedHashSet<String>(sections.size + 1)
        hero?.let { ids += it.videoId }
        for (section in sections) {
            section.cards.firstOrNull()?.let { ids += it.id }
        }
        return ids.take(PREFETCH_LIMIT)
    }

    companion object {
        /**
         * `targets.slice(0, 10)` in the web screen: a handful of extractions ahead of the viewer, not the whole
         * feed. Each one is real work in the server's extractor, which is why it is bounded at all.
         */
        const val PREFETCH_LIMIT = 10
    }
}

/**
 * The top pick: the model [HeroBanner][org.watchcraft.android.ui.common.HeroBanner] draws, plus where its Play
 * button goes.
 *
 * [videoId] and [categoryId] are kept beside the model rather than inside it, because the banner is a shared
 * presentation model and a destination is this screen's business (`/watch/{id}?c={category_id}`).
 */
@Immutable
data class HomeHero(
    val model: HeroBannerModel,
    val videoId: String,
    val categoryId: Long?,
)

/**
 * One row of the feed.
 *
 * @property key a stable list key: the row's kind, its list id and its position, which is what the web keys its
 *   `{#each}` with (`row.kind + (row.category_id ?? '') + ri`). A feed that reloads into the same rows keeps
 *   the same keys, so Compose keeps the row's scroll position and its focused child instead of rebuilding it.
 * @property accent `HomeRow.color` parsed from its CSS hex, or `null` for "the device class's colour for this
 *   kind" — the web's `var(--accent)` and `var(--info)`. Parsing here rather than at draw time keeps the row
 *   free of a per-frame colour parse.
 * @property categoryId the playlist a `category` row belongs to, which the row's header action opens as
 *   `/category/{id}`. `null` for rows with no page of their own.
 * @property emptyMessage what an empty row says instead of cards — the web's `LookingPlaceholder` copy for a
 *   playlist and its "No new uploads" line for subscriptions.
 */
@Immutable
data class HomeSection(
    val key: String,
    val kind: HomeRowKind,
    val title: String,
    val emoji: String,
    val accent: Color?,
    val badge: String?,
    val cards: List<VideoCardModel>,
    val categoryId: Long?,
    val emptyMessage: String?,
)

/**
 * The three shapes a row can take, which is also how much the screen knows how to do with it.
 *
 * `continue` has progress bars and no page of its own, `category` has a hero, a fit score, a "See all" page
 * and a colour, and everything else — `subscriptions` today, a kind a later server adds — is cards under a
 * title. The web's template has the same three branches.
 */
enum class HomeRowKind {
    Latest,
    Continue,
    Category,
    Other;

    companion object {
        /** [wire] is `HomeRow.kind`. An unknown kind renders like a subscriptions row rather than vanishing. */
        fun of(wire: String): HomeRowKind = when (wire) {
            HomeRow.LATEST -> Latest
            "continue" -> Continue
            "category" -> Category
            else -> Other
        }
    }
}

/**
 * One focusable card, as the screen's actions need it: the id focus is remembered by, the video to play, the
 * list it is being recommended from, and the title its menu shows.
 */
@Immutable
data class HomeCardRef(
    val id: String,
    val videoId: String,
    val title: String,
    val categoryId: Long?,
    val sectionKey: String,
) {
    /** Unique on the page: the same video can be in the latest row and in its playlist's row. */
    val key: String get() = cardKey(sectionKey, id)
}

fun cardKey(sectionKey: String, id: String): String = "$sectionKey|$id"

/**
 * Turns `GET /api/feed/home`'s rows into [HomeContent].
 *
 * The order and the rules are `routes/+page.svelte`'s, line for line, because a viewer switching between the
 * web and the native screen must see the same page:
 *
 * - the hero is the focused card of the latest row, the newest one to begin with,
 * - a `category` row carries `AI found <n>` when it has cards and its list page as a "See all",
 * - a `continue` row's progress is `position_s / duration_s` (`HomeItem.toCardModel`),
 * - a `subscriptions` row draws its cards and nothing else.
 *
 * @param baseUrl the saved server (`https://hub.example`, no path), used to make every thumbnail absolute:
 *   Coil has no base URL to resolve the DTO's `/api/thumb/…` path against.
 * @param nowMillis the clock, read **once** per feed: a card's "3 d ago" must not be re-derived per card, and a
 *   test must be able to freeze it.
 */
fun homeContent(
    rows: List<HomeRow>,
    baseUrl: String,
    nowMillis: Long = System.currentTimeMillis(),
): HomeContent {
    val sections = ArrayList<HomeSection>(rows.size)
    val cards = ArrayList<HomeCardRef>(rows.size * 4)
    val stages = LinkedHashMap<String, HeroBannerModel>()
    rows.forEachIndexed { index, row ->
        val kind = HomeRowKind.of(row.kind)
        if (kind == HomeRowKind.Latest && row.items.none { it.video != null }) return@forEachIndexed
        val key = rowKey(row, index)
        val items = row.items.mapNotNull { item ->
            val video = item.video ?: return@mapNotNull null
            val card = item.toCardModel(
                thumbnailUrl = HubThumb.resolve(baseUrl, video.thumbnail),
                meta = if (kind == HomeRowKind.Latest) "${item.emoji.orEmpty()} ${item.category.orEmpty()}".trim() else metaOf(video, nowMillis),
            )?.let { if (kind == HomeRowKind.Latest) it.copy(channelName = "") else it } ?: return@mapNotNull null
            if (kind == HomeRowKind.Latest) stages[video.id] = stageOf(item, video, baseUrl, nowMillis)
            card to (item.category_id ?: row.category_id)
        }
        val sectionCards = items.map { it.first }
        for ((card, categoryId) in items) {
            cards += HomeCardRef(
                id = card.id,
                videoId = card.id,
                title = card.title,
                categoryId = categoryId,
                sectionKey = key,
            )
        }
        sections += HomeSection(
            key = key,
            kind = kind,
            title = row.title,
            emoji = row.emoji,
            accent = parseCssColor(row.color),
            badge = when {
                kind == HomeRowKind.Latest -> row.items.count { isToday(it.added_at, nowMillis) }.takeIf { it > 0 }?.let { "$it new today" }
                kind == HomeRowKind.Category && sectionCards.isNotEmpty() -> "AI found ${sectionCards.size}"
                else -> null
            },
            cards = sectionCards,
            categoryId = row.category_id?.takeIf { kind == HomeRowKind.Category },
            emptyMessage = when {
                sectionCards.isNotEmpty() -> null
                kind == HomeRowKind.Category ->
                    "The AI is looking for videos. New picks appear here as soon as they pass review."

                else -> "No new uploads from your channels yet."
            },
        )
    }
    val newest = cards.firstOrNull { it.videoId in stages }
    val hero = newest?.let { HomeHero(stages.getValue(it.videoId), it.videoId, it.categoryId) } ?: heroOf(rows, baseUrl)
    return HomeContent(hero = hero, sections = sections, cards = cards, stages = stages)
}

/** The hero for one of the newest videos: which playlist it landed on and when, then the video itself. */
private fun stageOf(item: HomeItem, video: Video, baseUrl: String, nowMillis: Long): HeroBannerModel {
    val added = HubFormat.timeAgo(item.added_at, nowMillis).takeIf { it.isNotEmpty() }?.let { "added $it" }
    return HeroBannerModel(
        title = video.title,
        eyebrow = listOfNotNull("${item.emoji.orEmpty()} ${item.category.orEmpty()}".trim(), added).joinToString(" · "),
        thumbnailUrl = HubThumb.url(baseUrl, video.id, HubThumbQuality.MAXRES),
        channelName = video.channel_name,
        durationS = video.duration_s,
        score = item.score,
        summary = item.summary,
    )
}

/** Added on the viewer's own calendar day, like the web's "New" mark. */
private fun isToday(addedAt: String?, nowMillis: Long): Boolean {
    val zone = ZoneId.systemDefault()
    val added = HubFormat.millis(addedAt) ?: return false
    return Instant.ofEpochMilli(added).atZone(zone).toLocalDate() == Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
}

/** Without a latest row (an older server, nothing new): the first video of the first category row that has one. */
private fun heroOf(rows: List<HomeRow>, baseUrl: String): HomeHero? {
    for (row in rows) {
        if (HomeRowKind.of(row.kind) != HomeRowKind.Category) continue
        val item = row.items.firstOrNull() ?: continue
        val video = item.video ?: continue
        val model = HeroBannerModel(
            title = video.title,
            eyebrow = "${row.emoji} ${row.title}: top pick",
            thumbnailUrl = HubThumb.url(baseUrl, video.id, HubThumbQuality.MAXRES),
            channelName = video.channel_name,
            durationS = video.duration_s,
            score = item.score,
            summary = item.summary,
            listLabel = "All of ${row.title}",
        )
        return HomeHero(model = model, videoId = video.id, categoryId = row.category_id)
    }
    return null
}

/** `row.kind + (row.category_id ?? '') + ri`, the web's list key for a row. */
private fun rowKey(row: HomeRow, index: Int): String = "row:${row.kind}:${row.category_id ?: ""}:$index"

/**
 * The card's secondary line, `"1.5M views · 3 d ago"` — the two spans `VideoCard.svelte` draws under the title,
 * joined here so the card never formats a date.
 *
 * A view count of zero is dropped, like the web's `{#if v.view_count}`; a date that will not parse yields
 * `null` rather than an empty dot.
 */
private fun metaOf(video: Video, nowMillis: Long): String? {
    val views = video.view_count.takeIf { it > 0 }?.let { "${HubFormat.count(it)} views" }
    val ago = HubFormat.timeAgo(video.published_at, nowMillis).takeIf { it.isNotEmpty() }
    return listOfNotNull(views, ago).joinToString(" · ").takeIf { it.isNotEmpty() }
}

/**
 * `HomeRow.color` (`#ffb547`) as a [Color], or `null` when it is missing or malformed.
 *
 * The server writes CSS hex and the web interpolates it into `--cat`, so the screen has to parse it exactly
 * once per row. Both hex lengths a browser accepts are accepted here, and anything else — a named colour, a
 * `var()`, a typo — is `null` so the row falls back to the theme instead of painting black.
 */
fun parseCssColor(value: String?): Color? {
    val hex = value?.trim()?.removePrefix("#") ?: return null
    if (hex.isEmpty()) return null
    val expanded = when (hex.length) {
        3 -> buildString(6) { hex.forEach { append(it).append(it) } }
        6 -> hex
        else -> return null
    }
    val rgb = expanded.toLongOrNull(radix = 16) ?: return null
    return Color(0xFF000000L or rgb)
}
