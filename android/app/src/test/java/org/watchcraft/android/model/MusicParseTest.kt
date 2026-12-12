package org.watchcraft.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Payloads shaped like `GET /music/home`, `/music/mixes/{id}`, `/music/for-you` and `/music/lyrics/{id}`. */
class MusicParseTest {
    @Test
    fun trackCarriesTheMarksAndTheOfflineFlag() {
        val track = HubJson.decodeFromString(
            MusicTrack.serializer(),
            """
            {
              "video_id": "dQw4w9WgXcQ",
              "title": "Never gonna give you up",
              "artist": "Rick Astley",
              "artist_id": "UCuAXFkgsw1L7xaCfnd5JJOw",
              "views": 1400000000,
              "duration_s": 213,
              "thumbnail": "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg",
              "fav": true,
              "fav_artist": false,
              "reason": "you asked for 80s pop",
              "disliked": false,
              "less_artist": false,
              "offline": true,
              "dj_line": "This one never gets old."
            }
            """.trimIndent()
        )

        assertEquals("dQw4w9WgXcQ", track.video_id)
        assertEquals("Rick Astley", track.artist)
        assertEquals(1400000000L, track.views)
        assertClose(213.0, track.duration_s)
        assertEquals(true, track.fav)
        assertEquals(false, track.fav_artist)
        assertEquals("you asked for 80s pop", track.reason)
        assertEquals(true, track.offline)
        assertEquals("This one never gets old.", track.dj_line)

        val bare = HubJson.decodeFromString(
            MusicTrack.serializer(),
            """
            {
              "video_id": "aqz-KE-bpKQ",
              "title": "Big Buck Bunny",
              "artist": "Blender",
              "artist_id": "UCblfuW_4rakIf2h6aqANefA",
              "views": 20000000,
              "duration_s": 596,
              "thumbnail": "https://i.ytimg.com/vi/aqz-KE-bpKQ/mqdefault.jpg"
            }
            """.trimIndent()
        )
        assertNull(bare.fav)
        assertNull(bare.fav_artist)
        assertNull(bare.reason)
        assertNull(bare.disliked)
        assertNull(bare.less_artist)
        assertNull(bare.offline)
        assertNull(bare.dj_line)
    }

    @Test
    fun musicHomeCarriesFavoritesMixesCuratorsAndMoods() {
        val home = HubJson.decodeFromString(
            MusicHome.serializer(),
            """
            {
              "favorites": {
                "tracks": [
                  {
                    "video_id": "dQw4w9WgXcQ",
                    "title": "Never gonna give you up",
                    "artist": "Rick Astley",
                    "artist_id": "UCuAXFkgsw1L7xaCfnd5JJOw",
                    "views": 1400000000,
                    "duration_s": 213,
                    "thumbnail": "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg",
                    "fav": true
                  }
                ],
                "artists": [{"name": "Rick Astley", "artist_id": "UCuAXFkgsw1L7xaCfnd5JJOw", "key": "rick astley"}],
                "disliked": ["deadbeef001"],
                "less": [{"name": "Some Band", "artist_id": "", "key": "some band"}]
              },
              "mixes": [
                {
                  "id": 5,
                  "name": "Sunday morning",
                  "kind": "curator",
                  "emoji": "☕",
                  "description": "mellow",
                  "curator": "jazz",
                  "curator_name": "The Jazz Cat",
                  "color": "#ffb547",
                  "blurb": "Smooth for a slow start.",
                  "seed_video_id": "",
                  "status": "ready",
                  "error": "",
                  "count": 12,
                  "created_at": 1767000000.0,
                  "refreshed_at": 1767000100.0,
                  "last_played_at": 0,
                  "covers": ["https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg"]
                }
              ],
              "recent": [],
              "recent_mixes": [],
              "ai": true,
              "curators": [{"key": "jazz", "name": "The Jazz Cat", "emoji": "🎷", "color": "#ffb547", "taste": "cool and mellow"}],
              "moods": [{"key": "mellow", "name": "Mellow", "emoji": "🌙", "description": "Slow and soft"}],
              "offline": {"wanted": 40, "saved": 12, "pending": 28}
            }
            """.trimIndent()
        )

        assertEquals(1, home.favorites.tracks.size)
        assertEquals("dQw4w9WgXcQ", home.favorites.tracks[0].video_id)
        assertEquals("rick astley", home.favorites.artists[0].key)
        assertEquals(listOf("deadbeef001"), home.favorites.disliked)
        assertEquals("some band", home.favorites.less?.first()?.key)
        assertEquals(1, home.mixes.size)
        assertEquals("curator", home.mixes[0].kind)
        assertEquals("The Jazz Cat", home.mixes[0].curator_name)
        assertEquals("Smooth for a slow start.", home.mixes[0].blurb)
        assertClose(1767000000.0, home.mixes[0].created_at)
        assertEquals(12, home.mixes[0].count)
        assertNull(home.mixes[0].tracks)
        assertNull(home.mixes[0].offline)
        assertTrue(home.recent.isEmpty())
        assertTrue(home.recent_mixes.isEmpty())
        assertEquals(true, home.ai)
        assertEquals("cool and mellow", home.curators[0].taste)
        assertEquals("mellow", home.moods?.first()?.key)
        assertEquals(40, home.offline.wanted)
        assertEquals(28, home.offline.pending)
    }

    @Test
    fun moodMixCarriesItsTracksAndOfflineProgress() {
        val mix = HubJson.decodeFromString(
            Mix.serializer(),
            """
            {
              "id": 6,
              "name": "Spooky season",
              "kind": "mood",
              "emoji": "🎃",
              "description": "Halloween",
              "curator": "",
              "curator_name": "",
              "color": "",
              "blurb": "",
              "seed_video_id": "",
              "status": "ready",
              "offline": {"saved": 8, "total": 10, "failed": 1, "blocked": 1, "state": "partial"},
              "error": "",
              "count": 10,
              "created_at": 1767000000.0,
              "refreshed_at": 0,
              "last_played_at": 1767000200.0,
              "covers": [],
              "tracks": [
                {
                  "video_id": "deadbeef001",
                  "title": "Monster Mash",
                  "artist": "Bobby Pickett",
                  "artist_id": "",
                  "views": 1000,
                  "duration_s": 180,
                  "thumbnail": "https://i.ytimg.com/vi/deadbeef001/mqdefault.jpg",
                  "reason": "seasonal",
                  "offline": true
                }
              ]
            }
            """.trimIndent()
        )

        assertEquals("mood", mix.kind)
        assertEquals("partial", mix.offline?.state)
        assertEquals(8, mix.offline?.saved)
        assertEquals(10, mix.offline?.total)
        assertEquals(1, mix.offline?.failed)
        assertEquals(1, mix.offline?.blocked)
        assertClose(1767000200.0, mix.last_played_at)
        assertEquals("Monster Mash", mix.tracks?.first()?.title)
        assertEquals("seasonal", mix.tracks?.first()?.reason)
        assertEquals(true, mix.tracks?.first()?.offline)
    }

    @Test
    fun forYouCarriesLovedAndFresh() {
        val forYou = HubJson.decodeFromString(
            ForYou.serializer(),
            """
            {
              "loved": [
                {"video_id": "dQw4w9WgXcQ", "title": "Never gonna give you up", "artist": "Rick Astley", "artist_id": "", "views": 1400000000, "duration_s": 213, "thumbnail": "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg", "fav": true}
              ],
              "fresh": [],
              "generated_at": 1767000000.0
            }
            """.trimIndent()
        )

        assertEquals(1, forYou.loved.size)
        assertEquals(true, forYou.loved[0].fav)
        assertTrue(forYou.fresh.isEmpty())
        assertClose(1767000000.0, forYou.generated_at)
    }

    @Test
    fun lyricsWithWordsAndTranscript() {
        val lyrics = HubJson.decodeFromString(
            Lyrics.serializer(),
            """
            {
              "video_id": "dQw4w9WgXcQ",
              "status": "found",
              "source": "lrclib",
              "synced": true,
              "lines": [
                {"t": 12.5, "end": 15.0, "text": "We're no strangers to love", "words": [{"t": 12.5, "text": "We're"}, {"t": 12.8, "text": "no"}]},
                {"t": 15.0, "end": 18.5, "text": "You know the rules and so do I"}
              ],
              "plain": "We're no strangers to love\nYou know the rules and so do I",
              "offset_ms": -250.0,
              "rate": 1.0,
              "offset_source": "user",
              "duration": 213.0,
              "transcript": {
                "status": "done",
                "progress": 100.0,
                "enabled": true,
                "lines": [{"t": 12.5, "text": "we're no strangers to love"}]
              }
            }
            """.trimIndent()
        )

        assertEquals("found", lyrics.status)
        assertEquals("lrclib", lyrics.source)
        assertEquals(true, lyrics.synced)
        assertEquals(2, lyrics.lines.size)
        assertClose(12.5, lyrics.lines[0].t)
        assertClose(15.0, lyrics.lines[0].end)
        assertEquals("We're no strangers to love", lyrics.lines[0].text)
        assertEquals(2, lyrics.lines[0].words?.size)
        assertEquals("no", lyrics.lines[0].words?.get(1)?.text)
        assertNull(lyrics.lines[1].words)
        assertClose(-250.0, lyrics.offset_ms)
        assertClose(1.0, lyrics.rate)
        assertEquals("user", lyrics.offset_source)
        assertClose(213.0, lyrics.duration)
        assertEquals("done", lyrics.transcript?.status)
        assertClose(100.0, lyrics.transcript?.progress)
        assertEquals(true, lyrics.transcript?.enabled)
        assertEquals(1, lyrics.transcript?.lines?.size)
    }

    @Test
    fun lyricsWithoutATrackAreStillLyrics() {
        val lyrics = HubJson.decodeFromString(
            Lyrics.serializer(),
            """
            {
              "video_id": "deadbeef001",
              "status": "missing",
              "source": "",
              "synced": false,
              "lines": [],
              "plain": "",
              "offset_ms": 0,
              "rate": 1,
              "offset_source": "",
              "duration": 0
            }
            """.trimIndent()
        )

        assertEquals("missing", lyrics.status)
        assertFalse(lyrics.synced)
        assertTrue(lyrics.lines.isEmpty())
        assertNull(lyrics.transcript)
    }
}
