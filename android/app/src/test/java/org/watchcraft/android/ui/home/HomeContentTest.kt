package org.watchcraft.android.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.data.Fixtures
import org.watchcraft.android.model.HomeRow
import org.watchcraft.android.model.HubJson

/**
 * The feed's mapping, against payloads shaped like `GET /api/feed/home`'s (decoded with the app's `HubJson`, so a
 * renamed DTO field fails here rather than on a television).
 *
 * The rules pinned are the ones `routes/+page.svelte` states and a screen would otherwise get subtly wrong: which
 * row supplies the hero, that a `continue` row's bar comes from `position_s`, that only a playlist row is
 * badged, that the list keys survive a reload, and where focus goes when a card is dropped.
 */
class HomeContentTest {

    private val now = 1_767_225_600_000L // 2026-01-01T00:00:00Z

    private fun rows(vararg json: String): List<HomeRow> = json.map { HubJson.decodeFromString<HomeRow>(it) }

    private fun content(vararg json: String) = homeContent(rows(*json), BASE, now)

    @Test
    fun theFirstCategoryRowsFirstVideoIsTheHero() {
        val content = content(CONTINUE_ROW, COSY_ROW, SUBS_ROW)

        val hero = content.hero
        assertEquals(A_ID, hero?.videoId)
        assertEquals(3L, hero?.categoryId)
        assertEquals("Never Gonna", hero?.model?.title)
        assertEquals("🛋️ Cosy: top pick", hero?.model?.eyebrow)
        assertEquals("All of Cosy", hero?.model?.listLabel)
        assertEquals(0.86, hero?.model?.score ?: 0.0, 0.0)
        assertEquals("A calm one", hero?.model?.summary)
        // The hero's still is the one place the biggest thumbnail is worth asking for.
        assertEquals("$BASE/api/thumb/$A_ID?q=maxres", hero?.model?.thumbnailUrl)
    }

    @Test
    fun aCategoryRowWithNoVideoInItsFirstSlotHandsTheHeroToTheNextOne() {
        val content = content(BARE_ITEM_ROW, COSY_ROW)

        // The row of bare `{ "id": … }` references keeps its place and draws no card ...
        assertEquals("Empty top", content.sections.first().title)
        assertTrue(content.sections.first().cards.isEmpty())
        // ... and the hero comes from the next playlist that has a video in its first slot.
        assertEquals(A_ID, content.hero?.videoId)
        assertEquals(3L, content.hero?.categoryId)
    }

    @Test
    fun noCategoryRowMeansNoHero() {
        val content = content(CONTINUE_ROW, SUBS_ROW)

        assertNull(content.hero)
        assertFalse(content.isEmpty)
    }

    @Test
    fun theRowsKeepTheServersOrderAndTheirKinds() {
        val content = content(CONTINUE_ROW, COSY_ROW, SUBS_ROW, EMPTY_CATEGORY_ROW)

        assertEquals(
            listOf("Keep going", "Cosy", "Subscriptions", "Woodworking"),
            content.sections.map { it.title },
        )
        assertEquals(
            listOf(
                HomeRowKind.Continue,
                HomeRowKind.Category,
                HomeRowKind.Other,
                HomeRowKind.Category,
            ),
            content.sections.map { it.kind },
        )
    }

    @Test
    fun onlyAPlaylistRowIsBadgedAndOnlyItHasAPage() {
        val content = content(CONTINUE_ROW, COSY_ROW, SUBS_ROW, EMPTY_CATEGORY_ROW)
        val byTitle = content.sections.associateBy { it.title }

        assertEquals("AI found 1", byTitle.getValue("Cosy").badge)
        assertEquals(3L, byTitle.getValue("Cosy").categoryId)
        assertNull(byTitle.getValue("Keep going").badge)
        assertNull(byTitle.getValue("Subscriptions").badge)
        assertNull(byTitle.getValue("Subscriptions").categoryId)
        // An empty playlist keeps its page: it is how a viewer gets to the list the curator is filling.
        assertEquals(4L, byTitle.getValue("Woodworking").categoryId)
        assertNull(byTitle.getValue("Woodworking").badge)
    }

    @Test
    fun aContinueRowShowsHowFarTheProfileGot() {
        val content = content(CONTINUE_ROW)
        val card = content.sections.single().cards.single()

        // 60 s of 120 s, the web's `position_s / duration_s`.
        assertEquals(0.5f, card.progress, 0.001f)
        assertEquals(B_ID, card.id)
    }

    @Test
    fun anEmptyRowSaysWhatItIsWaitingFor() {
        val content = content(EMPTY_CATEGORY_ROW, EMPTY_SUBS_ROW)
        val byTitle = content.sections.associateBy { it.title }

        assertTrue(byTitle.getValue("Woodworking").cards.isEmpty())
        assertEquals(
            "The AI is looking for videos. New picks appear here as soon as they pass review.",
            byTitle.getValue("Woodworking").emptyMessage,
        )
        assertEquals(
            "No new uploads from your channels yet.",
            byTitle.getValue("Subscriptions").emptyMessage,
        )
    }

    @Test
    fun aCardsMetaIsBuiltOnceFromAClockAndTheCounts() {
        val content = content(COSY_ROW)
        val card = content.sections.single().cards.single()

        // `published_at` is 2026-01-01T00:00:00Z and the clock is frozen there; 1500 views.
        assertEquals("1.5K views · just now", card.meta)
        assertEquals("$BASE/api/thumb/$A_ID?q=hq", card.thumbnailUrl)
    }

    @Test
    fun thePayloadTheDtoTestsAlreadyUseStillMaps() {
        // `Fixtures.HOME_ROW` is the real `GET /api/feed/home` row the DTO tests decode: same code path, no
        // hand-built shape, so a renamed field would fail here too.
        val content = homeContent(rows(Fixtures.HOME_ROW), BASE, now)

        assertEquals("Cosy", content.sections.single().title)
        assertEquals(Fixtures.VIDEO_ID, content.hero?.videoId)
        // No `published_at` on that fixture, so the meta line is the view count alone: 1.5 B.
        assertEquals("1.5B views", content.sections.single().cards.single().meta)
    }

    @Test
    fun theHomeRowColourIsParsedOrLeftToTheTheme() {
        assertEquals(androidx.compose.ui.graphics.Color(0xFFFFB547), parseCssColor("#ffb547"))
        assertEquals(androidx.compose.ui.graphics.Color(0xFFFFFFFF), parseCssColor("#fff"))
        assertNull(parseCssColor(null))
        assertNull(parseCssColor(""))
        assertNull(parseCssColor("amber"))
        assertNull(parseCssColor("#ffb54"))

        assertNull(content(CONTINUE_ROW).sections.single().accent)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFFFB547), content(COSY_ROW).sections.single().accent)
    }

    @Test
    fun reloadingTheSameFeedKeepsTheRowKeys() {
        val first = content(CONTINUE_ROW, COSY_ROW, SUBS_ROW)
        val second = content(CONTINUE_ROW, COSY_ROW, SUBS_ROW)

        assertEquals(first.sections.map { it.key }, second.sections.map { it.key })
        // ... and a row that moved keeps a different key, so it cannot inherit another row's scroll state.
        val reordered = content(SUBS_ROW, CONTINUE_ROW, COSY_ROW)
        assertTrue(first.sections.first().key !in reordered.sections.map { it.key })
    }

    @Test
    fun thePrefetchIsTheHeroThenOneCardPerRowWithoutRepeats() {
        val content = content(COSY_ROW, CONTINUE_ROW, SUBS_ROW, EMPTY_CATEGORY_ROW)

        // The hero is the first card of its own row, so it appears once, and the empty row adds nothing.
        assertEquals(listOf(A_ID, B_ID, C_ID), content.prefetchIds())
    }

    @Test
    fun thePrefetchStopsAtTenVideos() {
        val many = (1..12).map { index -> categoryRow("Row $index", index.toLong(), "v$index") }
        val content = homeContent(rows(*many.toTypedArray()), BASE, now)

        assertEquals(HomeContent.PREFETCH_LIMIT, content.prefetchIds().size)
        assertEquals(listOf("v1", "v2", "v3", "v4", "v5", "v6", "v7", "v8", "v9", "v10"), content.prefetchIds())
    }

    @Test
    fun aDroppedCardHandsFocusToItsNeighbour() {
        val content = content(MULTI_ITEM_CATEGORY_ROW)
        val cards = content.cards
        assertEquals(3, cards.size)

        assertEquals(cards[1].key, content.neighbourOf(cards[0]))
        assertEquals(cards[2].key, content.neighbourOf(cards[1]))
        // The last card of a row has nowhere to go to its right, so focus walks back.
        assertEquals(cards[1].key, content.neighbourOf(cards[2]))
    }

    @Test
    fun aCardAloneInItsRowHasNoNeighbour() {
        val content = content(COSY_ROW)
        val card = content.cards.single()

        assertNull(content.neighbourOf(card))
        assertNull(content.neighbourOf(HomeCardRef("gone", "gone", "Gone", null, "row:gone")))
    }

    @Test
    fun aCardIsFoundByTheIdFocusRemembers() {
        val content = content(MULTI_ITEM_CATEGORY_ROW)
        val card = content.card(cardKey(content.sections.single().key, "b1"))

        assertEquals("b1", card?.videoId)
        assertEquals("Second", card?.title)
        assertEquals(3L, card?.categoryId)
        assertNull(content.card("nope"))
    }

    @Test
    fun theNewestVideosTakeTheHeroAndTheirOwnRow() {
        val content = content(LATEST_ROW, COSY_ROW)

        assertEquals(C_ID, content.hero?.videoId)
        assertEquals(5L, content.hero?.categoryId)
        assertEquals("🔬 Science · added 1 h ago", content.hero?.model?.eyebrow)
        assertNull(content.hero?.model?.listLabel)
        assertEquals(setOf(C_ID, A_ID), content.stages.keys)
        assertEquals("🔬 Science", content.latest?.cards?.first()?.meta)
        assertEquals(listOf("Cosy"), content.rows.map { it.title })
        assertEquals(listOf(C_ID, A_ID), content.prefetchIds())
    }

    @Test
    fun theSameVideoInTwoRowsIsTwoCards() {
        val content = content(LATEST_ROW, COSY_ROW)
        val both = content.cards.filter { it.id == A_ID }

        assertEquals(2, both.map { it.key }.toSet().size)
        assertEquals(both, both.map { content.card(it.key) })
        assertEquals(cardKey(both[0].sectionKey, C_ID), content.neighbourOf(both[0]))
        assertNull(content.neighbourOf(both[1]))
    }

    @Test
    fun aLatestRowWithNothingLeftIsNotDrawn() {
        val content = content("""{"kind":"latest","title":"New","emoji":"✨","items":[]}""", COSY_ROW)

        assertNull(content.latest)
        assertEquals(A_ID, content.hero?.videoId)
    }

    private fun categoryRow(title: String, id: Long, videoId: String): String =
        """{"kind":"category","title":"$title","emoji":"🎬","color":"#ffb547","category_id":$id,
           "items":[{"video":${video(videoId, "V $videoId")},"id":1,"category_id":$id}]}"""

    companion object {
        private const val BASE = "https://hub.example"
        private const val A_ID = "a1"
        private const val B_ID = "b1"
        private const val C_ID = "c1"

        /** A card as `video_out` sends it, with a date so the meta line has both halves. */
        private fun video(id: String, title: String, viewCount: Long = 1_500): String =
            """{"id":"$id","title":"$title","channel_id":"UC1","channel_name":"Rick Astley",
               "duration_s":120.0,"published_at":"2026-01-01T00:00:00Z","view_count":$viewCount,
               "like_count":10,"thumbnail":"/api/thumb/$id?q=hq","is_short":false,"is_live":false}"""

        /** A playlist row as the feed sends it: one video, a candidate id, a fit score and the curator's reason. */
        val COSY_ROW =
            """{"kind":"category","title":"Cosy","emoji":"🛋️","color":"#ffb547","category_id":3,"items":[
                {"video":${video(A_ID, "Never Gonna")},"id":11,"category_id":3,"score":0.86,
                 "summary":"A calm one"}]}"""

        val LATEST_ROW =
            """{"kind":"latest","title":"New","emoji":"✨","items":[
                {"video":${video(C_ID, "Fresh")},"category_id":5,"category":"Science","emoji":"🔬",
                 "score":0.9,"summary":"New today","added_at":"2025-12-31T23:00:00"},
                {"video":${video(A_ID, "Never Gonna")},"category_id":3,"category":"Cosy","emoji":"🛋️",
                 "added_at":"2025-12-30T23:00:00"}]}"""

        val CONTINUE_ROW =
            """{"kind":"continue","title":"Keep going","emoji":"⏳","items":[
                {"video":${video(B_ID, "Half watched")},"position_s":60.0,"category_id":3,"id":12}]}"""

        val SUBS_ROW =
            """{"kind":"subscriptions","title":"Subscriptions","emoji":"📺","items":[
                {"video":${video(C_ID, "A new upload")}}]}"""

        val EMPTY_CATEGORY_ROW =
            """{"kind":"category","title":"Woodworking","emoji":"🪵","color":"#3ad6a8","category_id":4,
               "items":[]}"""

        val EMPTY_SUBS_ROW =
            """{"kind":"subscriptions","title":"Subscriptions","emoji":"📺","items":[]}"""

        /** A category row whose first item is the bare `{ "id": … }` reference a deleted video leaves behind. */
        val BARE_ITEM_ROW =
            """{"kind":"category","title":"Empty top","emoji":"🕳️","color":"#ffb547","category_id":9,
               "items":[{"id":12}]}"""

        val MULTI_ITEM_CATEGORY_ROW =
            """{"kind":"category","title":"Cosy","emoji":"🛋️","color":"#ffb547","category_id":3,"items":[
                {"video":${video("a1", "First")},"id":11,"category_id":3},
                {"video":${video("b1", "Second")},"id":12,"category_id":3},
                {"video":${video("c1", "Third")},"id":13,"category_id":3}]}"""
    }
}
