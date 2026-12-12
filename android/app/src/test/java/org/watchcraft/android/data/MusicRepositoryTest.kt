package org.watchcraft.android.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.model.HubJson
import org.watchcraft.android.model.MusicTrack
import org.watchcraft.android.net.getOrNull

/**
 * The `/api/music` calls of `music/api.ts`: the reads a music screen makes and the two writes — favourites and play
 * reports — whose bodies the backend parses field by field.
 */
class MusicRepositoryTest : RepositoryTest() {
    private val repo get() = MusicRepository(api)

    private val track: MusicTrack = HubJson.decodeFromString(MusicTrack.serializer(), Fixtures.MUSIC_TRACK)

    /** What `slim()` in `music/api.ts` puts on the wire: the seven fields the backend stores. */
    private val slimTrack =
        """{"video_id":"kXYiU_JCYtU","title":"Roygbiv","artist":"Boards of Canada","artist_id":"UC1","views":1000,"duration_s":150.0,"thumbnail":"/api/thumb/kXYiU_JCYtU?q=hq"}"""

    @Test
    fun homeReadsTheShelvesTheOfflineSummaryAndTheCurators() = runBlocking {
        enqueueJson(Fixtures.MUSIC_HOME)

        val home = repo.home().getOrNull()

        assertEquals(1, home?.favorites?.tracks?.size ?: 0)
        assertEquals("Nova", home?.curators?.single()?.name)
        assertEquals(2, home?.offline?.saved)
        assertEquals(true, home?.ai)
        assertEquals("/api/music/home", takeRequest().target)
    }

    @Test
    fun searchSendsTheQueryAsTheSearchParameter() = runBlocking {
        enqueueJson("""{"tracks":[${Fixtures.MUSIC_TRACK}]}""")

        val found = repo.search("roygbiv").getOrNull()

        assertEquals("Roygbiv", found?.tracks?.single()?.title)
        assertEquals("/api/music/search?q=roygbiv", takeRequest().target)
    }

    @Test
    fun artistSendsTheNameAsANameParameter() = runBlocking {
        enqueueJson("""{"name":"Boards of Canada","fav":true,"tracks":[${Fixtures.MUSIC_TRACK}]}""")

        val artist = repo.artist("Boards of Canada").getOrNull()

        assertEquals(true, artist?.fav)
        val request = takeRequest()
        assertEquals("Boards of Canada", request.url.queryParameter("name"))
        assertTrue(request.target.orEmpty().startsWith("/api/music/artist?name="))
    }

    @Test
    fun radioPutsTheSeedInThePath() = runBlocking {
        enqueueJson("""{"tracks":[]}""")

        repo.radio("kXYiU_JCYtU")

        assertEquals("/api/music/radio/kXYiU_JCYtU", takeRequest().target)
    }

    @Test
    fun forYouOnlyAsksForARefreshWhenTheScreenDoes() = runBlocking {
        enqueueJson("""{"loved":[],"fresh":[],"generated_at":1767225600}""")
        enqueueJson("""{"loved":[],"fresh":[],"generated_at":1767225600}""")

        val forYou = repo.forYou().getOrNull()
        repo.forYou(refresh = true)

        assertEquals(1767225600.0, forYou?.generated_at)
        assertEquals("/api/music/for-you", takeRequest().target)
        assertEquals("/api/music/for-you?refresh=true", takeRequest().target)
    }

    @Test
    fun favouritesReadsTheTracksAndTheArtists() = runBlocking {
        enqueueJson("""{"tracks":[${Fixtures.MUSIC_TRACK}],"artists":[{"name":"Boards of Canada","artist_id":"UC1","key":"boards"}],"disliked":[],"less":[]}""")

        val favorites = repo.favorites().getOrNull()

        assertEquals(1, favorites?.tracks?.size ?: 0)
        assertEquals("boards", favorites?.artists?.single()?.key)
        assertEquals("/api/music/favorites", takeRequest().target)
    }

    @Test
    fun favouritingATrackSendsTheSlimTrack() = runBlocking {
        enqueueJson("""{"tracks":[],"artists":[]}""")

        repo.favoriteTrack(track, on = true)

        val request = takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/music/favorites", request.target)
        assertEquals("""{"kind":"track","on":true,"track":$slimTrack}""", request.bodyText())
    }

    @Test
    fun favouritingAnArtistSendsTheNameAndTheId() = runBlocking {
        enqueueJson("""{"tracks":[],"artists":[]}""")

        repo.favoriteArtist("Boards of Canada", on = false, artistId = "UC1")

        assertEquals(
            """{"kind":"artist","on":false,"artist":"Boards of Canada","artist_id":"UC1"}""",
            takeRequest().bodyText(),
        )
    }

    @Test
    fun teachingTheDjAwayFromATrackSendsTheDislikeKind() = runBlocking {
        enqueueJson("""{"tracks":[],"artists":[]}""")

        repo.dislike(track, on = true)

        assertEquals("""{"kind":"dislike","on":true,"track":$slimTrack}""", takeRequest().bodyText())
    }

    @Test
    fun playingAnArtistLessSendsTheLessKind() = runBlocking {
        enqueueJson("""{"tracks":[],"artists":[]}""")

        repo.lessArtist("Boards of Canada", on = true)

        assertEquals(
            """{"kind":"less","on":true,"artist":"Boards of Canada","artist_id":""}""",
            takeRequest().bodyText(),
        )
    }

    @Test
    fun aPlayReportSaysWhetherItWasSkipped() = runBlocking {
        enqueueJson("""{"ok":true}""")

        val reported = repo.play("kXYiU_JCYtU", skipped = true).getOrNull()

        assertEquals(true, reported?.ok)
        val request = takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/music/plays", request.target)
        assertEquals("""{"video_id":"kXYiU_JCYtU","skipped":true}""", request.bodyText())
    }

    @Test
    fun mixesListsThemAndOneMixCarriesItsTracks() = runBlocking {
        enqueueJson("""{"mixes":[${Fixtures.MUSIC_MIX}]}""")
        enqueueJson(Fixtures.MUSIC_MIX)

        val mixes = repo.mixes().getOrNull()
        val mix = repo.mix(5).getOrNull()

        assertEquals("Late night", mixes?.mixes?.single()?.name)
        assertEquals(12, mix?.count)
        assertEquals("/api/music/mixes", takeRequest().target)
        assertEquals("/api/music/mixes/5", takeRequest().target)
    }

    @Test
    fun lyricsKeepTheSyncedLinesAndTheirWords() = runBlocking {
        enqueueJson(Fixtures.LYRICS)

        val lyrics = repo.lyrics("kXYiU_JCYtU").getOrNull()

        assertEquals("found", lyrics?.status)
        assertEquals(true, lyrics?.synced)
        assertEquals("hello", lyrics?.lines?.single()?.text)
        assertEquals("hello", lyrics?.lines?.single()?.words?.single()?.text)
        assertEquals("/api/music/lyrics/kXYiU_JCYtU", takeRequest().target)
    }
}
