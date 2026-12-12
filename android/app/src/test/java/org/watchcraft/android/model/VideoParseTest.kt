package org.watchcraft.android.model

import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Payloads shaped like `GET /video/{id}`, `/video/{id}/captions`, `/sponsorblock`, `/subtitles` and `/channel`. */
class VideoParseTest {
    @Test
    fun videoCardHasTheFieldsACardNeeds() {
        val video = HubJson.decodeFromString(
            Video.serializer(),
            """
            {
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
              "offline": true,
              "download_status": "queued",
              "has_transcript": true,
              "comment_count": 2200000
            }
            """.trimIndent()
        )

        assertEquals("dQw4w9WgXcQ", video.id)
        assertClose(213.0, video.duration_s)
        assertEquals("2009-10-25T00:00:00Z", video.published_at)
        assertEquals(1400000000L, video.view_count)
        assertEquals(16000000L, video.like_count)
        assertEquals(true, video.offline)
        assertEquals("queued", video.download_status)
        assertEquals(2200000L, video.comment_count)
        // Card fields only: the detail extras stay null.
        assertNull(video.description)
        assertNull(video.tags)
        assertNull(video.chapters)
    }

    @Test
    fun videoDetailFlattensTheCardAndAddsItsOwnBlocks() {
        val detail = HubJson.decodeFromString(
            VideoDetail.serializer(),
            """
            {
              "id": "aqz-KE-bpKQ",
              "title": "Big Buck Bunny",
              "channel_id": "UCblfuW_4rakIf2h6aqANefA",
              "channel_name": "Blender",
              "duration_s": 596,
              "published_at": "2008-05-10T00:00:00Z",
              "view_count": 20000000,
              "like_count": 90000,
              "thumbnail": "/api/thumb/aqz-KE-bpKQ",
              "is_short": false,
              "is_live": false,
              "offline": true,
              "download_status": "done",
              "has_transcript": true,
              "comment_count": 1200,
              "description": "A rabbit, three rodents and a flying squirrel.",
              "tags": ["animation", "short"],
              "chapters": [{"start_time": 0, "end_time": 30.5, "title": "Intro"}],
              "channel": {
                "id": "UCblfuW_4rakIf2h6aqANefA",
                "name": "Blender",
                "avatar": "/api/channel/UCblfuW_4rakIf2h6aqANefA/avatar",
                "subscribed": true,
                "blocked": false
              },
              "dislikes": {"likes": 90000, "dislikes": 1200, "rating": 4.8, "viewCount": 20000000},
              "dearrow": {"title": null, "thumb": "https://de.example/thumb.jpg"},
              "in_categories": [
                {
                  "category_id": 4,
                  "candidate_id": 77,
                  "status": "accepted",
                  "score": 82.5,
                  "summary": "A short film about a rabbit",
                  "reasons": ["matches the brief"]
                }
              ],
              "has_captions": true,
              "history": {"position_s": 42.5, "finished": false},
              "download": {"status": "done", "progress": 100.0, "height": 1080, "size_bytes": 734003200, "pinned": true}
            }
            """.trimIndent()
        )

        assertEquals("Big Buck Bunny", detail.title)
        assertClose(596.0, detail.duration_s)
        assertEquals("A rabbit, three rodents and a flying squirrel.", detail.description)
        assertEquals(listOf("animation", "short"), detail.tags)
        assertEquals("Intro", detail.chapters?.first()?.title)
        assertClose(30.5, detail.chapters?.first()?.end_time)
        assertEquals("Blender", detail.channel?.name)
        assertEquals("/api/channel/UCblfuW_4rakIf2h6aqANefA/avatar", detail.channel?.avatar)
        assertEquals(true, detail.channel?.subscribed)
        assertEquals(false, detail.channel?.blocked)
        assertEquals(1200L, detail.dislikes?.dislikes)
        assertClose(4.8, detail.dislikes?.rating)
        assertEquals(20000000L, detail.dislikes?.viewCount)
        // DeArrow only replaces what it has.
        assertNull(detail.dearrow?.title)
        assertEquals("https://de.example/thumb.jpg", detail.dearrow?.thumb)
        assertEquals(1, detail.in_categories.size)
        assertEquals(4L, detail.in_categories[0].category_id)
        assertEquals(77L, detail.in_categories[0].candidate_id)
        assertClose(82.5, detail.in_categories[0].score)
        assertEquals(listOf("matches the brief"), detail.in_categories[0].reasons)
        assertEquals(true, detail.has_captions)
        assertClose(42.5, detail.history?.position_s)
        assertEquals(false, detail.history?.finished)
        assertEquals("done", detail.download?.status)
        assertEquals(1080, detail.download?.height)
        assertEquals(734003200L, detail.download?.size_bytes)
        assertEquals(true, detail.download?.pinned)
    }

    @Test
    fun videoDetailWithoutTheExtrasKeepsThemNull() {
        val detail = HubJson.decodeFromString(
            VideoDetail.serializer(),
            """
            {
              "id": "aqz-KE-bpKQ",
              "title": "Big Buck Bunny",
              "channel_id": "UCblfuW_4rakIf2h6aqANefA",
              "channel_name": "Blender",
              "duration_s": 596,
              "published_at": null,
              "view_count": 0,
              "like_count": 0,
              "thumbnail": "/api/thumb/aqz-KE-bpKQ",
              "is_short": false,
              "is_live": false,
              "in_categories": [],
              "dislikes": null,
              "dearrow": null,
              "history": null,
              "download": null
            }
            """.trimIndent()
        )

        assertEquals("aqz-KE-bpKQ", detail.id)
        assertEquals(0L, detail.view_count)
        assertNull(detail.published_at)
        assertNull(detail.channel)
        assertNull(detail.dislikes)
        assertNull(detail.dearrow)
        assertNull(detail.history)
        assertNull(detail.download)
        assertNull(detail.description)
        assertEquals(0, detail.in_categories.size)
    }

    @Test
    fun candidateWithAWholeVideoCarriesTheCard() {
        val candidate = HubJson.decodeFromString(
            Candidate.serializer(),
            """
            {
              "id": 77,
              "category_id": 4,
              "status": "accepted",
              "source": "search",
              "score": 82.5,
              "summary": "A short film about a rabbit",
              "reasons": ["matches the brief"],
              "red_flags": [],
              "tags": ["animation"],
              "error": "",
              "created_at": "2026-01-02T03:04:05Z",
              "judged_at": "2026-01-02T03:10:00Z",
              "video": {
                "id": "aqz-KE-bpKQ",
                "title": "Big Buck Bunny",
                "channel_id": "UCblfuW_4rakIf2h6aqANefA",
                "channel_name": "Blender",
                "duration_s": 596,
                "published_at": "2008-05-10T00:00:00Z",
                "view_count": 20000000,
                "like_count": 90000,
                "thumbnail": "/api/thumb/aqz-KE-bpKQ",
                "is_short": false,
                "is_live": false,
                "offline": false,
                "download_status": null
              }
            }
            """.trimIndent()
        )

        assertEquals(77L, candidate.id)
        assertEquals("accepted", candidate.status)
        assertClose(82.5, candidate.score)
        assertEquals("2026-01-02T03:04:05Z", candidate.created_at)
        assertEquals("2026-01-02T03:10:00Z", candidate.judged_at)
        assertEquals("aqz-KE-bpKQ", candidate.video.id)
        assertNotNull(candidate.video.video)
        assertEquals("Big Buck Bunny", candidate.video.title)
    }

    @Test
    fun candidateWhoseVideoRowIsGoneStillDecodes() {
        // `candidate_out(..., None)` sends the bare `{ "id": … }` reference of the TS union.
        val candidate = HubJson.decodeFromString(
            Candidate.serializer(),
            """
            {
              "id": 78,
              "category_id": 4,
              "status": "error",
              "source": "channel",
              "score": null,
              "summary": "",
              "reasons": [],
              "red_flags": ["unavailable"],
              "tags": [],
              "error": "video unavailable",
              "created_at": "2026-01-02T03:04:05Z",
              "judged_at": null,
              "video": {"id": "gone-video1"}
            }
            """.trimIndent()
        )

        assertEquals("gone-video1", candidate.video.id)
        assertNull(candidate.video.video)
        assertNull(candidate.video.title)
        assertNull(candidate.score)
        assertNull(candidate.judged_at)
        assertEquals(listOf("unavailable"), candidate.red_flags)
    }

    @Test
    fun channelInfoCarriesTheSubscribeState() {
        val channel = HubJson.decodeFromString(
            ChannelInfo.serializer(),
            """
            {
              "id": "UCblfuW_4rakIf2h6aqANefA",
              "name": "Blender",
              "handle": "@Blender",
              "avatar": "/api/channel/UCblfuW_4rakIf2h6aqANefA/avatar",
              "avatar_src": "https://yt3.example/avatar.jpg",
              "subscribed": true,
              "blocked": false,
              "description": "Open source 3D",
              "subscriber_count": 1560000
            }
            """.trimIndent()
        )

        assertEquals("UCblfuW_4rakIf2h6aqANefA", channel.id)
        assertEquals("Blender", channel.name)
        assertEquals("@Blender", channel.handle)
        assertEquals("/api/channel/UCblfuW_4rakIf2h6aqANefA/avatar", channel.avatar)
        assertEquals("https://yt3.example/avatar.jpg", channel.avatar_src)
        assertEquals(true, channel.subscribed)
        assertEquals(false, channel.blocked)
        assertEquals("Open source 3D", channel.description)
        assertEquals(1560000L, channel.subscriber_count)
    }

    @Test
    fun captionTracksListWhatThePlayerCanSideLoad() {
        val tracks = HubJson.decodeFromString(
            ListSerializer(CaptionTrack.serializer()),
            """
            [
              {"lang": "en", "key": "en", "name": "English", "auto": false, "url": "/api/video/dQw4w9WgXcQ/captions/en.vtt"},
              {"lang": "de", "key": "de-orig", "name": "German (auto)", "auto": true, "url": "/api/video/dQw4w9WgXcQ/captions/de-orig.vtt"}
            ]
            """.trimIndent()
        )

        assertEquals(2, tracks.size)
        assertEquals("en", tracks[0].key)
        assertEquals(false, tracks[0].auto)
        assertEquals("de-orig", tracks[1].key)
        assertEquals(true, tracks[1].auto)
        assertEquals("/api/video/dQw4w9WgXcQ/captions/de-orig.vtt", tracks[1].url)
    }

    @Test
    fun sponsorBlockSegmentsKeepTheirPairAndAction() {
        val segments = HubJson.decodeFromString(
            ListSerializer(SbSegment.serializer()),
            """
            [
              {"segment": [12.5, 44.25], "category": "sponsor", "actionType": "skip", "UUID": "b1c0ffee-0000-0000-0000-000000000001"},
              {"segment": [60, 75.5], "category": "intro", "actionType": "mute", "UUID": "b1c0ffee-0000-0000-0000-000000000002"}
            ]
            """.trimIndent()
        )

        assertEquals(2, segments.size)
        assertClose(12.5, segments[0].segment[0])
        assertClose(44.25, segments[0].segment[1])
        assertEquals("sponsor", segments[0].category)
        assertEquals("skip", segments[0].actionType)
        assertEquals("b1c0ffee-0000-0000-0000-000000000001", segments[0].uuid)
        assertEquals("mute", segments[1].actionType)
    }

    @Test
    fun subtitleStatusIsIdleUntilTheJobRuns() {
        val idle = HubJson.decodeFromString(
            SubtitleStatus.serializer(),
            """{"enabled": true, "status": "idle", "progress": 0, "error": "", "timing_approximate": true, "track": null, "retry_at": 0}"""
        )

        assertEquals(true, idle.enabled)
        assertEquals("idle", idle.status)
        assertClose(0.0, idle.progress)
        assertEquals("", idle.error)
        assertEquals(true, idle.timing_approximate)
        assertNull(idle.track)

        val ready = HubJson.decodeFromString(
            SubtitleStatus.serializer(),
            """
            {
              "enabled": true,
              "status": "ready",
              "progress": 100.0,
              "error": "",
              "timing_approximate": true,
              "track": {
                "key": "generated",
                "lang": "und",
                "name": "Generated (STT)",
                "auto": false,
                "url": "/api/video/dQw4w9WgXcQ/subtitles/generated.vtt"
              }
            }
            """.trimIndent()
        )

        assertEquals("ready", ready.status)
        assertEquals("generated", ready.track?.key)
        assertEquals("und", ready.track?.lang)
        assertEquals(false, ready.track?.auto)
    }

    @Test
    fun historyBodyOmitsTheOptionalFieldsItDoesNotSet() {
        val encoded = HubJson.encodeToString(
            HistoryIn.serializer(),
            HistoryIn(video_id = "dQw4w9WgXcQ", position_s = 42.0)
        )

        assertTrue(encoded.contains("\"video_id\":\"dQw4w9WgXcQ\""))
        assertTrue(encoded.contains("\"position_s\":42.0"))
        assertFalse(encoded.contains("category_id"))
        // The server's own defaults, so an omitted field means the same thing on both clients.
        assertClose(0.0, HistoryIn(video_id = "v", position_s = 1.0).duration_s)
        assertEquals(false, HistoryIn(video_id = "v", position_s = 1.0).finished)
    }

    @Test
    fun historyEntryRoundTripsFromTheHistoryList() {
        val entry = HubJson.decodeFromString(
            HistoryEntry.serializer(),
            """
            {
              "video_id": "dQw4w9WgXcQ",
              "position_s": 42.5,
              "duration_s": 213,
              "finished": false,
              "updated_at": "2026-01-02T03:04:05Z",
              "category_id": null,
              "video": {"id": "dQw4w9WgXcQ"}
            }
            """.trimIndent()
        )

        assertEquals("dQw4w9WgXcQ", entry.video_id)
        assertClose(42.5, entry.position_s)
        assertClose(213.0, entry.duration_s)
        assertEquals(false, entry.finished)
        assertEquals("2026-01-02T03:04:05Z", entry.updated_at)
        assertNull(entry.category_id)
    }
}
