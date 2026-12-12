package org.watchcraft.android.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.watchcraft.android.model.JfCaps
import org.watchcraft.android.model.JfPlayIn
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.JfProgressIn
import org.watchcraft.android.net.getOrNull

/** The `/api/jellyfin` calls `jellyfin/api.ts` makes: shelves, browsing, and one title's playback session. */
class JellyfinRepositoryTest : RepositoryTest() {
    private val repo get() = JellyfinRepository(api)

    private val caps = JfCaps(
        hevc = true,
        av1 = false,
        vp9 = false,
        ac3 = true,
        surround = false,
        hdr = false,
        max_height = 2160,
    )

    @Test
    fun statusSaysWhetherThisProfileMayUseJellyfin() = runBlocking {
        enqueueJson(Fixtures.JF_STATUS)

        val status = repo.status().getOrNull()

        assertEquals(true, status?.linked)
        assertEquals("jelly", status?.server_name)
        assertEquals("/api/jellyfin/status", takeRequest().target)
    }

    @Test
    fun viewsListsTheLibraries() = runBlocking {
        enqueueJson("[${Fixtures.JF_ITEM}]")

        val views = repo.views().getOrNull()

        assertEquals("Heat", views?.single()?.name)
        assertEquals("/api/jellyfin/views", takeRequest().target)
    }

    @Test
    fun homeReadsTheShelves() = runBlocking {
        enqueueJson(Fixtures.JF_HOME)

        val home = repo.home().getOrNull()

        assertEquals(1, home?.resume?.size ?: 0)
        assertEquals("Heat", home?.latest?.single()?.view?.name)
        assertEquals("/api/jellyfin/home", takeRequest().target)
    }

    @Test
    fun itemsSendsEveryFilterTheGridSetsAndDropsTheFalseSwitches() = runBlocking {
        enqueueJson("""{"items":[${Fixtures.JF_ITEM}],"total":1}""")

        val page = repo.items(
            JfItemsQuery(
                parentId = "a1b2c3",
                types = "Movie",
                sort = "SortName",
                descending = false,
                start = 0,
                limit = 60,
                q = "heat",
                unplayed = false,
                favorite = false,
                genre = "Crime",
                maxAge = 12,
            )
        ).getOrNull()

        assertEquals(1, page?.total?.toInt())
        // `qs()` drops `false`, and the server's own defaults are `False`, so neither is sent.
        assertEquals(
            "/api/jellyfin/items?parent_id=a1b2c3&types=Movie&sort=SortName&start=0&limit=60&q=heat&genre=Crime&max_age=12",
            takeRequest().target,
        )
    }

    @Test
    fun itemsSendsTheTrueSwitches() = runBlocking {
        enqueueJson("""{"items":[]}""")

        repo.items(JfItemsQuery(descending = true, unplayed = true, favorite = true))

        assertEquals(
            "/api/jellyfin/items?descending=true&unplayed=true&favorite=true",
            takeRequest().target,
        )
    }

    @Test
    fun itemsWithoutFiltersAsksTheServersOwnDefaults() = runBlocking {
        enqueueJson("""{"items":[]}""")

        val page = repo.items().getOrNull()

        assertNull(page?.total)
        assertEquals("/api/jellyfin/items", takeRequest().target)
    }

    @Test
    fun itemReadsOneTitle() = runBlocking {
        enqueueJson(Fixtures.JF_ITEM)

        val item = repo.item("a1b2c3").getOrNull()

        assertEquals(1995, item?.year)
        assertEquals(true, item?.favorite)
        assertEquals("/api/jellyfin/items/a1b2c3", takeRequest().target)
    }

    @Test
    fun episodesCanBeAskedPerSeason() = runBlocking {
        enqueueJson("""{"items":[]}""")
        enqueueJson("""{"items":[]}""")

        repo.episodes(seriesId = "s1", seasonId = "se1")
        repo.episodes(seriesId = "s1")

        assertEquals("/api/jellyfin/shows/s1/episodes?season_id=se1", takeRequest().target)
        assertEquals("/api/jellyfin/shows/s1/episodes", takeRequest().target)
    }

    @Test
    fun playSendsWhatThisDeviceCanDecode() = runBlocking {
        enqueueJson(Fixtures.JF_PLAY)

        val play = repo.play(
            "a1b2c3",
            JfPlayIn(caps = caps, max_bitrate = 20_000_000, start_s = 0.0),
        ).getOrNull()

        assertEquals("tok-abc", play?.session)
        assertEquals("file", play?.kind)
        assertEquals("Heat", play?.item?.name)
        val request = takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/jellyfin/items/a1b2c3/play", request.target)
        assertEquals(
            """{"caps":{"hevc":true,"av1":false,"vp9":false,"ac3":true,"surround":false,"hdr":false,"max_height":2160},"max_bitrate":20000000,"start_s":0.0}""",
            request.bodyText(),
        )
    }

    @Test
    fun progressReportsThePositionOnTheSessionsToken() = runBlocking {
        enqueueJson("""{"ok":true}""")

        repo.progress(session = "tok-abc", positionS = 12.5, paused = false)

        val request = takeRequest()
        assertEquals("/api/jellyfin/progress", request.target)
        assertEquals(
            """{"session":"tok-abc","position_s":12.5,"paused":false,"event":"progress"}""",
            request.bodyText(),
        )
    }

    @Test
    fun theFinalProgressStopsTheSession() = runBlocking {
        enqueueJson("""{"ok":true}""")

        repo.progress(session = "tok-abc", positionS = 10260.0, paused = true, event = JfProgressIn.EVENT_STOPPED)

        assertEquals(
            """{"session":"tok-abc","position_s":10260.0,"paused":true,"event":"stopped"}""",
            takeRequest().bodyText(),
        )
    }

    @Test
    fun aSessionThatIsNotYoursIsA403() = runBlocking {
        enqueueJson("""{"detail":"not your playback session"}""", code = 403)

        assertEquals(
            ApiResult.HttpError(403, "not your playback session"),
            repo.progress(session = "someone-elses", positionS = 1.0, paused = false),
        )
    }

    @Test
    fun playedAndFavoritePostTheirSwitch() = runBlocking {
        enqueueJson("""{"ok":true}""")
        enqueueJson("""{"ok":true}""")

        val played = repo.played("a1b2c3", on = true).getOrNull()
        val favorite = repo.favorite("a1b2c3", on = false).getOrNull()

        assertEquals(true, played?.ok)
        assertEquals(true, favorite?.ok)
        val playedRequest = takeRequest()
        assertEquals("/api/jellyfin/items/a1b2c3/played", playedRequest.target)
        assertEquals("""{"on":true}""", playedRequest.bodyText())
        val favoriteRequest = takeRequest()
        assertEquals("/api/jellyfin/items/a1b2c3/favorite", favoriteRequest.target)
        assertEquals("""{"on":false}""", favoriteRequest.bodyText())
    }

    @Test
    fun searchSendsTheQuery() = runBlocking {
        enqueueJson("""{"items":[]}""")

        repo.search("heat")

        assertEquals("/api/jellyfin/search?q=heat", takeRequest().target)
    }

    @Test
    fun theTrailerIsReadAndFetchedAgainWithAnEmptyBody() = runBlocking {
        enqueueJson(Fixtures.TRAILER)
        enqueueJson(Fixtures.TRAILER)

        val state = repo.trailer("a1b2c3").getOrNull()
        val retried = repo.retryTrailer("a1b2c3").getOrNull()

        assertEquals("ready", state?.status)
        assertEquals("/api/jellyfin/trailer/tok/file", retried?.url)
        assertEquals("/api/jellyfin/trailer/a1b2c3", takeRequest().target)
        val retryRequest = takeRequest()
        assertEquals("POST", retryRequest.method)
        assertEquals("/api/jellyfin/trailer/a1b2c3", retryRequest.target)
        assertEquals("{}", retryRequest.bodyText())
    }
}
