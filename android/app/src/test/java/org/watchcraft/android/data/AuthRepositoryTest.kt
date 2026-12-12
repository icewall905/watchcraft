package org.watchcraft.android.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.Health
import org.watchcraft.android.net.getOrNull

/**
 * `GET /api/health`, `/auth/status|login|switch|logout|device/start|device/poll` as the TS client sends them,
 * and the one place this layer's error mapping is a contract: a `401` from `login` or `device/poll` is a bad
 * password or code, never a session that went away.
 */
class AuthRepositoryTest : RepositoryTest() {
    private val repo get() = AuthRepository(api)

    @Test
    fun healthAsksTheServersOwnHealthEndpoint() = runBlocking {
        enqueueJson("""{"ok":true}""")

        assertEquals(ApiResult.Ok(Health(true)), repo.health())
        assertEquals("/api/health", takeRequest().target)
    }

    @Test
    fun statusReadsTheModeAndTheSignedInAccount() = runBlocking {
        enqueueJson(Fixtures.AUTH_STATUS)

        val status = repo.status().getOrNull()

        assertEquals("accounts", status?.mode)
        assertEquals("acct-public-1", status?.active)
        assertEquals("ana", status?.account?.username)
        assertEquals("/api/auth/status", takeRequest().target)
    }

    @Test
    fun loginSendsTheUsernameThePasswordAndTheDeviceLabel() = runBlocking {
        enqueueJson("""{"public_id":"acct-public-1","account":{"id":1,"public_id":"acct-public-1","username":"ana","role":"admin"}}""")

        val login = repo.login(username = "ana", password = "hunter2", deviceLabel = "Pixel").getOrNull()

        assertEquals("acct-public-1", login?.public_id)
        assertEquals("ana", login?.account?.username)
        val request = takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/auth/login", request.target)
        assertTrue(request.headers["Content-Type"].orEmpty().startsWith("application/json"))
        assertEquals(
            """{"username":"ana","password":"hunter2","device_label":"Pixel"}""",
            request.bodyText(),
        )
    }

    @Test
    fun loginWithoutALabelLeavesTheFieldOut() = runBlocking {
        enqueueJson("""{"public_id":"acct-public-1","account":{"username":"ana","role":"admin"}}""")

        repo.login(username = "ana", password = "hunter2")

        assertEquals("""{"username":"ana","password":"hunter2"}""", takeRequest().bodyText())
    }

    @Test
    fun aWrongPasswordIsAnErrorTheSignInScreenCanShow() = runBlocking {
        enqueueJson("""{"detail":"Wrong username or password."}""", code = 401)

        val result = repo.login(username = "ana", password = "oops")

        assertEquals(ApiResult.HttpError(401, "Wrong username or password."), result)
    }

    @Test
    fun deviceStartCarriesTheLabelTheTvShowsTheCodeUnder() = runBlocking {
        enqueueJson("""{"code":"ABCD-EFGH","poll":"poll-token","expires_in":600,"link":"https://hub.example/link?code=ABCD-EFGH"}""")

        val start = repo.deviceStart("Living room TV").getOrNull()

        assertEquals("ABCD-EFGH", start?.code)
        assertEquals("poll-token", start?.poll)
        assertEquals("https://hub.example/link?code=ABCD-EFGH", start?.link)
        val request = takeRequest()
        assertEquals("/api/auth/device/start", request.target)
        assertEquals("""{"device_label":"Living room TV"}""", request.bodyText())
    }

    @Test
    fun devicePollSendsTheTokenAndKeepsTheStatus() = runBlocking {
        enqueueJson("""{"status":"pending"}""")

        val poll = repo.devicePoll("poll-token").getOrNull()

        assertEquals("pending", poll?.status)
        assertNull(poll?.public_id)
        val request = takeRequest()
        assertEquals("/api/auth/device/poll", request.target)
        assertEquals("""{"poll":"poll-token"}""", request.bodyText())
    }

    @Test
    fun aBadDeviceTokenIsAnErrorTooNotALostSession() = runBlocking {
        enqueueJson("""{"detail":"This code expired. Start again."}""", code = 401)

        val result = repo.devicePoll("stale")

        assertEquals(ApiResult.HttpError(401, "This code expired. Start again."), result)
    }

    @Test
    fun aSessionThatWentAwayStillReadsAsUnauthorizedEverywhereElse() = runBlocking {
        enqueueJson("""{"detail":"auth required"}""", code = 401)

        assertEquals(ApiResult.Unauthorized, repo.status())
    }

    @Test
    fun logoutWithNoArgumentsSendsAnEmptyObject() = runBlocking {
        enqueueJson(Fixtures.AUTH_STATUS)

        repo.logout()

        val request = takeRequest()
        assertEquals("/api/auth/logout", request.target)
        assertEquals("{}", request.bodyText())
    }

    @Test
    fun logoutCanNameTheAccountAndEverySessionOfIt() = runBlocking {
        enqueueJson(Fixtures.AUTH_STATUS)

        repo.logout(publicId = "acct-public-1", all = true)

        assertEquals(
            """{"public_id":"acct-public-1","all":true}""",
            takeRequest().bodyText(),
        )
    }

    @Test
    fun switchingAccountsPostsThePublicId() = runBlocking {
        enqueueJson("""{"ok":true}""")

        assertEquals(true, repo.switchAccount("acct-public-1").getOrNull()?.ok)
        val request = takeRequest()
        assertEquals("/api/auth/switch", request.target)
        assertEquals("""{"public_id":"acct-public-1"}""", request.bodyText())
    }
}
