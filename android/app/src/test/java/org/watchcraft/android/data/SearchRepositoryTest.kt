package org.watchcraft.android.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.getOrNull

/** `GET /api/search?q=&n=`: the query and the result count, nothing more. */
class SearchRepositoryTest : RepositoryTest() {
    private val repo get() = SearchRepository(api)

    @Test
    fun searchSendsTheQueryAndTheEndpointsOwnResultCount() = runBlocking {
        enqueueJson("[${Fixtures.VIDEO}]")

        val results = repo.search("ambient").getOrNull()

        assertEquals("Never Gonna", results?.single()?.title)
        val request = takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/search?q=ambient&n=24", request.target)
    }

    @Test
    fun theCallerDecidesHowManyResults() = runBlocking {
        enqueueJson("[${Fixtures.VIDEO}]")

        repo.search("ambient", n = 10)

        assertEquals("/api/search?q=ambient&n=10", takeRequest().target)
    }

    @Test
    fun aQueryWithSpacesArrivesWhole() = runBlocking {
        enqueueJson("[${Fixtures.VIDEO}]")

        repo.search("cozy forest")

        val request = takeRequest()
        assertEquals("cozy forest", request.url.queryParameter("q"))
        // Names, casing, order and every reserved character are the TS client's; the one difference is a
        // space, which URLSearchParams writes as '+' and OkHttp as %20. Both decode to a space.
        assertEquals("/api/search?q=cozy%20forest&n=24", request.target)
    }

    @Test
    fun aLostSessionIsUnauthorized() = runBlocking {
        enqueueJson("""{"detail":"auth required"}""", code = 401)

        assertEquals(ApiResult.Unauthorized, repo.search("ambient"))
    }
}
