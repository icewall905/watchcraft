package org.watchcraft.android.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.getOrNull

/** `GET /api/profiles` and `POST /api/profiles/{id}/unlock`, PIN errors included. */
class ProfileRepositoryTest : RepositoryTest() {
    private val repo get() = ProfileRepository(api)

    @Test
    fun profilesReadsTheHousehold() = runBlocking {
        enqueueJson("[${Fixtures.PROFILE}]")

        val profiles = repo.profiles().getOrNull()

        assertEquals(1, profiles?.size ?: 0)
        assertEquals("Ana", profiles?.first()?.name)
        assertEquals("🦊", profiles?.first()?.emoji)
        assertEquals(false, profiles?.first()?.pin_required)
        val request = takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/profiles", request.target)
    }

    @Test
    fun unlockPostsThePinToTheProfileItBelongsTo() = runBlocking {
        enqueueJson("""{"ok":true}""")

        val result = repo.unlock(id = 4, pin = "1234").getOrNull()

        assertEquals(true, result?.ok)
        val request = takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/profiles/4/unlock", request.target)
        assertEquals("""{"pin":"1234"}""", request.bodyText())
    }

    @Test
    fun aWrongPinIsA403WithTheServersMessage() = runBlocking {
        enqueueJson("""{"detail":"Incorrect PIN. Try again."}""", code = 403)

        assertEquals(
            ApiResult.HttpError(403, "Incorrect PIN. Try again."),
            repo.unlock(id = 4, pin = "0000"),
        )
    }

    @Test
    fun tooManyAttemptsKeepsTheRetryWait() = runBlocking {
        enqueueJson("""{"detail":"Too many attempts. Wait 30 seconds and try again."}""", code = 429)

        val result = repo.unlock(id = 4, pin = "0000")

        val error = result as? ApiResult.HttpError
        assertEquals(429, error?.code)
        assertTrue(error?.message.orEmpty().startsWith("Too many attempts"))
    }

    @Test
    fun aLostSessionIsUnauthorized() = runBlocking {
        enqueueJson("""{"detail":"auth required"}""", code = 401)

        assertEquals(ApiResult.Unauthorized, repo.profiles())
    }
}
