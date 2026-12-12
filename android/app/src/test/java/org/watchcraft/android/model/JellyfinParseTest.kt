package org.watchcraft.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Payloads shaped like `GET /jellyfin/status`, `/home`, `/views`, `/items`, `/items/{id}` and `/items/{id}/play`. */
class JellyfinParseTest {
    @Test
    fun statusSaysWhetherThisProfileCanPlay() {
        val status = HubJson.decodeFromString(
            JfStatus.serializer(),
            """
            {
              "configured": true,
              "allowed": true,
              "linked": true,
              "user_name": "ana",
              "is_admin": false,
              "server_name": "The Hub media",
              "version": "10.10.7"
            }
            """.trimIndent()
        )

        assertEquals(true, status.configured)
        assertEquals(true, status.allowed)
        assertEquals(true, status.linked)
        assertEquals("ana", status.user_name)
        assertEquals(false, status.is_admin)
        assertEquals("The Hub media", status.server_name)
        assertEquals("10.10.7", status.version)
    }

    @Test
    fun itemCarriesTheJellyfinMediaFields() {
        val item = HubJson.decodeFromString(
            JfItem.serializer(),
            """
            {
              "id": "0f9a1b2c3d4e5f6a7b8c9d0e1f2a3b4c",
              "name": "Big Buck Bunny",
              "type": "Movie",
              "collection_type": null,
              "year": 2008,
              "overview": "A rabbit, three rodents and a flying squirrel.",
              "runtime_s": 596.0,
              "official_rating": "PG",
              "community_rating": 7.8,
              "genres": ["Animation", "Short"],
              "series_id": null,
              "series_name": null,
              "season_id": null,
              "season": null,
              "episode": null,
              "premiere": "2008-05-10",
              "is_folder": false,
              "child_count": null,
              "unplayed": null,
              "played": true,
              "favorite": true,
              "position_s": 42.5,
              "progress": 0.071,
              "image": "/api/jellyfin/image/0f9a?type=Primary",
              "thumb": null,
              "backdrop": "/api/jellyfin/image/0f9a?type=Backdrop",
              "playable": true,
              "people": [{"name": "Sacha Goedegebure", "role": "Director", "type": "Director", "image": null}],
              "audio": [{"index": 1, "label": "English AAC 5.1", "lang": "eng", "default": true}],
              "subtitles": [{"index": 2, "label": "English", "lang": "eng", "default": false, "forced": false, "external": true, "text": true, "url": "/api/jellyfin/subtitle/2.vtt", "burned": false}],
              "rating_from_series": true,
              "studios": ["Blender Foundation"],
              "countries": ["NL"],
              "tagline": "A rabbit's tale",
              "original_title": "Big Buck Bunny",
              "critic_rating": 8.1,
              "video": {"width": 1920, "height": 1080, "codec": "hevc", "range": "HDR"},
              "trailer": {"video_id": "aqz-KE-bpKQ", "url": "/api/jellyfin/trailer/aqz-KE-bpKQ/file"}
            }
            """.trimIndent()
        )

        assertEquals("Movie", item.type)
        assertNull(item.collection_type)
        assertEquals(2008, item.year)
        assertClose(596.0, item.runtime_s)
        assertClose(7.8, item.community_rating)
        assertEquals(listOf("Animation", "Short"), item.genres)
        assertEquals("2008-05-10", item.premiere)
        assertEquals(false, item.is_folder)
        assertEquals(true, item.played)
        assertEquals(true, item.favorite)
        assertClose(42.5, item.position_s)
        assertClose(0.071, item.progress)
        assertEquals("/api/jellyfin/image/0f9a?type=Primary", item.image)
        assertNull(item.thumb)
        assertEquals("/api/jellyfin/image/0f9a?type=Backdrop", item.backdrop)
        assertEquals(true, item.playable)
        assertEquals("Sacha Goedegebure", item.people?.first()?.name)
        assertEquals("Director", item.people?.first()?.type)
        assertEquals("English AAC 5.1", item.audio?.first()?.label)
        assertEquals(true, item.audio?.first()?.default)
        assertEquals(1, item.audio?.first()?.index)
        assertEquals(2, item.subtitles?.first()?.index)
        assertEquals(true, item.subtitles?.first()?.external)
        assertEquals(true, item.subtitles?.first()?.text)
        assertEquals(false, item.subtitles?.first()?.forced)
        assertEquals("/api/jellyfin/subtitle/2.vtt", item.subtitles?.first()?.url)
        assertEquals(true, item.rating_from_series)
        assertEquals(listOf("Blender Foundation"), item.studios)
        assertEquals(listOf("NL"), item.countries)
        assertEquals("A rabbit's tale", item.tagline)
        assertEquals("Big Buck Bunny", item.original_title)
        assertClose(8.1, item.critic_rating)
        assertEquals(1920, item.video?.width)
        assertEquals("hevc", item.video?.codec)
        assertEquals("HDR", item.video?.range)
        assertEquals("aqz-KE-bpKQ", item.trailer?.video_id)
        assertEquals("/api/jellyfin/trailer/aqz-KE-bpKQ/file", item.trailer?.url)
        assertNull(item.trailer?.item_id)
        assertNull(item.seasons)
        assertNull(item.episodes)
        assertNull(item.next_up)
    }

    @Test
    fun seriesItemCarriesItsSeasonsAndNextUp() {
        val series = HubJson.decodeFromString(
            JfItem.serializer(),
            """
            {
              "id": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
              "name": "A Series",
              "type": "Series",
              "overview": "",
              "runtime_s": 0,
              "genres": [],
              "is_folder": true,
              "child_count": 2,
              "unplayed": 5,
              "played": false,
              "favorite": false,
              "position_s": 0,
              "progress": 0,
              "playable": false,
              "seasons": [
                {"id": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "name": "Season 1", "type": "Season", "overview": "", "runtime_s": 0, "genres": [], "is_folder": true, "child_count": 2, "played": false, "favorite": false, "position_s": 0, "progress": 0, "playable": false}
              ],
              "episodes": [],
              "next_up": {
                "id": "cccccccccccccccccccccccccccccccc",
                "name": "Pilot",
                "type": "Episode",
                "overview": "",
                "runtime_s": 1400,
                "genres": [],
                "series_id": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                "series_name": "A Series",
                "season_id": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                "season": 1,
                "episode": 1,
                "is_folder": false,
                "played": false,
                "favorite": false,
                "position_s": 120,
                "progress": 0.086,
                "playable": true
              }
            }
            """.trimIndent()
        )

        assertEquals("Series", series.type)
        assertEquals(true, series.is_folder)
        assertEquals(2, series.child_count)
        assertEquals(5, series.unplayed)
        assertEquals("Season 1", series.seasons?.first()?.name)
        assertEquals("Season", series.seasons?.first()?.type)
        assertTrue(series.episodes?.isEmpty() == true)
        assertEquals("Pilot", series.next_up?.name)
        assertEquals(1, series.next_up?.season)
        assertEquals(1, series.next_up?.episode)
        assertEquals("A Series", series.next_up?.series_name)
        assertClose(120.0, series.next_up?.position_s)
    }

    @Test
    fun homeHasResumeNextUpViewsAndLatestShelves() {
        val home = HubJson.decodeFromString(
            JfHome.serializer(),
            """
            {
              "resume": [
                {"id": "cccccccccccccccccccccccccccccccc", "name": "Pilot", "type": "Episode", "overview": "", "runtime_s": 1400, "genres": [], "is_folder": false, "played": false, "favorite": false, "position_s": 120, "progress": 0.086, "playable": true}
              ],
              "next_up": [],
              "views": [
                {"id": "dddddddddddddddddddddddddddddddd", "name": "Movies", "type": "CollectionFolder", "collection_type": "movies", "overview": "", "runtime_s": 0, "genres": [], "is_folder": true, "played": false, "favorite": false, "position_s": 0, "progress": 0, "playable": false}
              ],
              "latest": [
                {
                  "view": {"id": "dddddddddddddddddddddddddddddddd", "name": "Movies", "type": "CollectionFolder", "collection_type": "movies", "overview": "", "runtime_s": 0, "genres": [], "is_folder": true, "played": false, "favorite": false, "position_s": 0, "progress": 0, "playable": false},
                  "items": [
                    {"id": "0f9a1b2c3d4e5f6a7b8c9d0e1f2a3b4c", "name": "Big Buck Bunny", "type": "Movie", "overview": "", "runtime_s": 596, "genres": [], "is_folder": false, "played": false, "favorite": false, "position_s": 0, "progress": 0, "playable": true}
                  ]
                }
              ]
            }
            """.trimIndent()
        )

        assertEquals("Pilot", home.resume[0].name)
        assertClose(120.0, home.resume[0].position_s)
        assertTrue(home.next_up.isEmpty())
        assertEquals("CollectionFolder", home.views[0].type)
        assertEquals("movies", home.views[0].collection_type)
        assertEquals("Movies", home.latest[0].view.name)
        assertEquals("Big Buck Bunny", home.latest[0].items[0].name)
    }

    @Test
    fun itemsListKeepsTheTotalAndSearchDoesNotNeedIt() {
        val page = HubJson.decodeFromString(
            JfItemList.serializer(),
            """
            {
              "items": [
                {"id": "0f9a1b2c3d4e5f6a7b8c9d0e1f2a3b4c", "name": "Big Buck Bunny", "type": "Movie", "overview": "", "runtime_s": 596, "genres": [], "is_folder": false, "played": false, "favorite": false, "position_s": 0, "progress": 0, "playable": true}
              ],
              "total": 137
            }
            """.trimIndent()
        )

        assertEquals(1, page.items.size)
        assertEquals(137L, page.total)

        val search = HubJson.decodeFromString(
            JfItemList.serializer(),
            """
            {"items": [{"id": "0f9a1b2c3d4e5f6a7b8c9d0e1f2a3b4c", "name": "Big Buck Bunny", "type": "Movie", "overview": "", "runtime_s": 596, "genres": [], "is_folder": false, "played": false, "favorite": false, "position_s": 0, "progress": 0, "playable": true}]}
            """.trimIndent()
        )

        assertEquals(1, search.items.size)
        assertNull(search.total)
    }

    @Test
    fun playResponseSaysHowToBuildTheSource() {
        val play = HubJson.decodeFromString(
            JfPlay.serializer(),
            """
            {
              "session": "wc-jellyfin-session-0001",
              "method": "Transcode",
              "kind": "hls",
              "url": "/api/jellyfin/stream/session/master.m3u8",
              "start_s": 42.5,
              "duration_s": 596.0,
              "audio": [{"index": 1, "label": "English AAC 5.1", "lang": "eng", "default": true}],
              "subtitles": [{"index": 2, "label": "English", "lang": "eng", "default": false, "forced": false, "external": true, "text": true, "url": "/api/jellyfin/subtitle/2.vtt"}],
              "audio_index": 1,
              "subtitle_index": 2,
              "transcode_reasons": ["VideoCodecNotSupported"],
              "item": {
                "id": "0f9a1b2c3d4e5f6a7b8c9d0e1f2a3b4c",
                "name": "Big Buck Bunny",
                "type": "Movie",
                "overview": "",
                "runtime_s": 596,
                "genres": [],
                "is_folder": false,
                "played": false,
                "favorite": false,
                "position_s": 42.5,
                "progress": 0.071,
                "playable": true
              },
              "next": null
            }
            """.trimIndent()
        )

        assertEquals("Transcode", play.method)
        assertEquals("hls", play.kind)
        assertEquals("/api/jellyfin/stream/session/master.m3u8", play.url)
        assertClose(42.5, play.start_s)
        assertClose(596.0, play.duration_s)
        assertEquals(1, play.audio.size)
        assertEquals("English AAC 5.1", play.audio[0].label)
        assertEquals(1, play.subtitles.size)
        assertEquals("/api/jellyfin/subtitle/2.vtt", play.subtitles[0].url)
        assertEquals(1, play.audio_index)
        assertEquals(2, play.subtitle_index)
        assertEquals(listOf("VideoCodecNotSupported"), play.transcode_reasons)
        assertEquals("Big Buck Bunny", play.item.name)
        assertNull(play.next)
    }

    @Test
    fun playRequestSendsTheDeviceCapabilities() {
        val body = JfPlayIn(
            caps = JfCaps(
                hevc = true,
                av1 = false,
                vp9 = true,
                ac3 = true,
                surround = false,
                hdr = true,
                max_height = 2160,
            ),
            start_s = 42.5,
            audio_index = 1,
        )
        val encoded = HubJson.encodeToString(JfPlayIn.serializer(), body)

        assertTrue(encoded.contains("\"max_height\":2160"))
        assertTrue(encoded.contains("\"hevc\":true"))
        assertTrue(encoded.contains("\"start_s\":42.5"))
        assertTrue(encoded.contains("\"audio_index\":1"))
        // Unset optional fields are left out, so the server picks its own default.
        assertFalse(encoded.contains("subtitle_index"))
        assertFalse(encoded.contains("force_transcode"))
        assertFalse(encoded.contains("max_bitrate"))
    }
}
