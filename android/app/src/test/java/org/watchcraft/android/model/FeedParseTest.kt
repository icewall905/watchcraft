package org.watchcraft.android.model

import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Payloads shaped like `GET /categories` and `GET /feed/home`. */
class FeedParseTest {
    @Test
    fun categoryCarriesEverythingTheEditorSets() {
        val category = HubJson.decodeFromString(
            Category.serializer(),
            """
            {
              "kind": "playlist",
              "id": 4,
              "profile_id": 1,
              "name": "Deep dives",
              "emoji": "🕳️",
              "color": "#7c5cff",
              "brief": "Long-form engineering videos",
              "seed_queries": ["rust internals"],
              "seed_channels": ["@fasterthanlime"],
              "include_keywords": [],
              "exclude_keywords": ["shorts"],
              "min_duration_s": 300,
              "max_duration_s": 3600,
              "language": "en",
              "max_age_days": 30,
              "target_queue": 20,
              "threshold": 65,
              "priority": 2,
              "kid_safe": false,
              "enabled": true,
              "position": 1,
              "created_at": "2026-01-02T03:04:05Z",
              "last_worked_at": null,
              "stats": {"found": 12, "accepted": 5, "error": 1, "dismissed": 2}
            }
            """.trimIndent()
        )

        assertEquals("playlist", category.kind)
        assertEquals(4L, category.id)
        assertEquals(1L, category.profile_id)
        assertEquals("Deep dives", category.name)
        assertEquals("🕳️", category.emoji)
        assertEquals("#7c5cff", category.color)
        assertEquals("Long-form engineering videos", category.brief)
        assertEquals(listOf("rust internals"), category.seed_queries)
        assertEquals(listOf("@fasterthanlime"), category.seed_channels)
        assertTrue(category.include_keywords.isEmpty())
        assertEquals(listOf("shorts"), category.exclude_keywords)
        assertEquals(300, category.min_duration_s)
        assertEquals(3600, category.max_duration_s)
        assertEquals("en", category.language)
        assertEquals(30, category.max_age_days)
        assertEquals(20, category.target_queue)
        assertEquals(65, category.threshold)
        assertEquals(2, category.priority)
        assertEquals(false, category.kid_safe)
        assertEquals(true, category.enabled)
        assertEquals(1, category.position)
        assertEquals("2026-01-02T03:04:05Z", category.created_at)
        assertNull(category.last_worked_at)
        assertEquals(12, category.stats?.found)
        assertEquals(5, category.stats?.accepted)
        assertEquals(1, category.stats?.error)
        // A counter the named fields do not cover is dropped instead of failing the parse.
        assertNull(category.stats?.rejected)
    }

    @Test
    fun categoryWithoutKindOrStatsKeepsThemNull() {
        val category = HubJson.decodeFromString(
            Category.serializer(),
            """
            {
              "id": 9,
              "profile_id": 2,
              "name": "Hand-picked",
              "emoji": "✨",
              "color": "#ffb547",
              "brief": "",
              "seed_queries": [],
              "seed_channels": [],
              "include_keywords": [],
              "exclude_keywords": [],
              "min_duration_s": 60,
              "max_duration_s": 3600,
              "language": "",
              "max_age_days": 0,
              "target_queue": 20,
              "threshold": 60,
              "priority": 1,
              "kid_safe": true,
              "enabled": false,
              "position": 0
            }
            """.trimIndent()
        )

        assertNull(category.kind)
        assertNull(category.created_at)
        assertNull(category.last_worked_at)
        assertNull(category.stats)
        assertEquals(true, category.kid_safe)
        assertEquals(false, category.enabled)
    }

    @Test
    fun homeFeedRowsCarryTheirOwnItemShape() {
        val rows = HubJson.decodeFromString(
            ListSerializer(HomeRow.serializer()),
            """
            [
              {
                "kind": "continue",
                "title": "Continue watching",
                "emoji": "⏯️",
                "items": [
                  {
                    "video": {
                      "id": "dQw4w9WgXcQ",
                      "title": "Never gonna give you up",
                      "channel_id": "UCuAXFkgsw1L7xaCfnd5JJOw",
                      "channel_name": "Rick Astley",
                      "duration_s": 213,
                      "published_at": "2009-10-25T00:00:00Z",
                      "view_count": 1400000000,
                      "like_count": 16000000,
                      "thumbnail": "/api/thumb/dQw4w9WgXcQ",
                      "is_short": false,
                      "is_live": false,
                      "offline": false,
                      "download_status": null,
                      "has_transcript": true,
                      "comment_count": 2200000
                    },
                    "position_s": 42.5,
                    "category_id": null
                  }
                ]
              },
              {
                "kind": "category",
                "category_id": 4,
                "title": "Deep dives",
                "emoji": "🕳️",
                "color": "#7c5cff",
                "items": [
                  {
                    "video": {
                      "id": "aqz-KE-bpKQ",
                      "title": "Big Buck Bunny",
                      "channel_id": "UCblfuW_4rakIf2h6aqANefA",
                      "channel_name": "Blender",
                      "duration_s": 596,
                      "published_at": null,
                      "view_count": 20000000,
                      "like_count": 90000,
                      "thumbnail": "/api/thumb/aqz-KE-bpKQ",
                      "is_short": false,
                      "is_live": false,
                      "offline": true,
                      "download_status": "done"
                    },
                    "id": 77,
                    "score": 82.5,
                    "summary": "A short film about a rabbit",
                    "reasons": ["matches the brief"],
                    "status": "accepted"
                  }
                ]
              },
              {
                "kind": "subscriptions",
                "title": "New from subscriptions",
                "emoji": "📺",
                "items": [{"video": {"id": "x", "title": "t", "channel_id": "UC", "channel_name": "c", "duration_s": 1, "view_count": 0, "like_count": 0, "thumbnail": "/api/thumb/x", "is_short": false, "is_live": false}}]
              }
            ]
            """.trimIndent()
        )

        assertEquals(3, rows.size)
        assertEquals("continue", rows[0].kind)
        assertNull(rows[0].color)
        assertNull(rows[0].category_id)
        assertClose(42.5, rows[0].items[0].position_s)
        assertEquals("dQw4w9WgXcQ", rows[0].items[0].video?.id)
        assertEquals("/api/thumb/dQw4w9WgXcQ", rows[0].items[0].video?.thumbnail)
        assertNull(rows[0].items[0].video?.download_status)

        assertEquals("category", rows[1].kind)
        assertEquals(4L, rows[1].category_id)
        assertEquals("#7c5cff", rows[1].color)
        assertEquals(77L, rows[1].items[0].id)
        assertClose(82.5, rows[1].items[0].score)
        assertEquals(listOf("matches the brief"), rows[1].items[0].reasons)
        assertEquals("accepted", rows[1].items[0].status)
        assertEquals("done", rows[1].items[0].video?.download_status)
        assertEquals(true, rows[1].items[0].video?.offline)

        assertEquals("subscriptions", rows[2].kind)
        assertNull(rows[2].items[0].position_s)
        assertNull(rows[2].items[0].id)
        assertNull(rows[2].items[0].status)

        // Every optional field a row does not send is `null`, not a parse failure.
        assertNull(rows[0].items[0].video?.description)
        assertNull(rows[0].items[0].video?.tags)
    }
}
