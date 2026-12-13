package org.watchcraft.android.net

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.model.AuthStatus
import org.watchcraft.android.model.HubJson
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.GET

/** `GET /auth/status` as a Retrofit service, so the mapping is proved through a real call, not a fake. */
internal interface StatusApi {
    @GET("api/auth/status")
    suspend fun status(): AuthStatus
}

/** Retrofit exceptions and IO failures folded into [ApiResult], the way N-05's repositories will call it. */
class ApiResultTest {
    private val store = FakeCookieStore()
    private val servers = mutableListOf<MockWebServer>()

    @After
    fun stopServers() {
        servers.forEach { it.close() }
        // The 401 listener is process-wide by design (`app/MainActivity` installs it); a case that installs its own
        // must not leak into the next one.
        ApiResult.onUnauthorized(null)
    }

    @Test
    fun aSuccessfulCallIsOkWithTheDecodedPayload() = runBlocking {
        val server = startServer()
        server.enqueue(json("""{"mode":"open","bootstrap":false,"accounts":[]}"""))

        val result = apiCall { api(server).status() }

        assertEquals(ApiResult.Ok(AuthStatus("open", false, accounts = emptyList())), result)
    }

    @Test
    fun a401IsUnauthorized() = runBlocking {
        val server = startServer()
        server.enqueue(json("""{"detail":"auth required"}""", code = 401))

        assertEquals(ApiResult.Unauthorized, apiCall { api(server).status() })
    }

    @Test
    fun a401OnAnAuthEndpointStaysAnHttpError() = runBlocking {
        val server = startServer()
        server.enqueue(json("""{"detail":"wrong password"}""", code = 401))

        val result = apiCall(authEndpoint = true) { api(server).status() }

        assertEquals(ApiResult.HttpError(401, "wrong password"), result)
    }

    // ---- the session listener the shell's auth gate watches ------------------------------------------

    @Test
    fun aSessionScoped401IsRecordedBeforeTheCallerSeesIt() = runBlocking {
        // Order, not state afterwards: by the time `apiCall` hands the result back, the listener must already have
        // run — otherwise the shell could draw a frame of the dead session's screen before it hears about it.
        val events = mutableListOf<String>()
        ApiResult.onUnauthorized { events += "listener" }
        val server = startServer()
        server.enqueue(json("""{"detail":"auth required"}""", code = 401))

        val result = apiCall { api(server).status() }
        events += "caller"

        assertEquals(ApiResult.Unauthorized, result)
        assertEquals(listOf("listener", "caller"), events)
    }

    @Test
    fun aWrongPasswordIsNotASessionLoss() = runBlocking {
        // The sign-in screen's own 401: the listener must not send the viewer to the sign-in screen they are on.
        var recorded = 0
        ApiResult.onUnauthorized { recorded++ }
        val server = startServer()
        server.enqueue(json("""{"detail":"wrong password"}""", code = 401))

        val result = apiCall(authEndpoint = true) { api(server).status() }

        assertEquals(ApiResult.HttpError(401, "wrong password"), result)
        assertEquals(0, recorded)
    }

    @Test
    fun successAndOtherErrorsAreNotRecorded() = runBlocking {
        var recorded = 0
        ApiResult.onUnauthorized { recorded++ }
        val server = startServer()
        server.enqueue(json("""{"mode":"open","bootstrap":false,"accounts":[]}"""))
        server.enqueue(json("""{"detail":"profile PIN required"}""", code = 403))

        apiCall { api(server).status() }
        apiCall { api(server).status() }

        assertEquals(0, recorded)
    }

    @Test
    fun aClearedListenerIsNotCalled() = runBlocking {
        var recorded = 0
        ApiResult.onUnauthorized { recorded++ }
        ApiResult.onUnauthorized(null)
        val server = startServer()
        server.enqueue(json("""{"detail":"auth required"}""", code = 401))

        // No listener is a normal state (no screen is watching): recording a 401 must not fail the call.
        assertEquals(ApiResult.Unauthorized, apiCall { api(server).status() })
        assertEquals(0, recorded)
    }

    @Test
    fun anotherStatusCarriesTheFastApiDetail() = runBlocking {
        val server = startServer()
        server.enqueue(json("""{"detail":"profile PIN required"}""", code = 403))

        assertEquals(ApiResult.HttpError(403, "profile PIN required"), apiCall { api(server).status() })
    }

    @Test
    fun aBodyWithoutADetailFallsBackToTheReasonPhrase() = runBlocking {
        val server = startServer()
        server.enqueue(MockResponse.Builder().code(500).body("<html>oops</html>").build())

        val result = apiCall { api(server).status() }

        val error = result as? ApiResult.HttpError
        assertEquals(500, error?.code)
        assertTrue(error?.message.orEmpty().isNotBlank())
    }

    @Test
    fun anUnreachableServerIsNetwork() = runBlocking {
        val server = startServer()
        val service = api(server)
        server.close()
        servers.remove(server)

        assertEquals(ApiResult.Network, apiCall { service.status() })
    }

    @Test
    fun aFastApiValidationListBecomesOneMessage() {
        assertEquals(
            "field required; bad pin",
            detailOf("""{"detail":[{"loc":["body","username"],"msg":"field required"},{"msg":"bad pin"}]}""", "?")
        )
    }

    @Test
    fun aBodyThatIsNotAFastApiDetailFallsBack() {
        assertEquals("fallback", detailOf("""{"detail":{"nested":true}}""", "fallback"))
        assertEquals("fallback", detailOf("<html>nope</html>", "fallback"))
        assertEquals("fallback", detailOf("", "fallback"))
        assertEquals("fallback", detailOf(null, "fallback"))
    }

    @Test
    fun getOrNullUnwrapsOnlyTheOkCase() {
        assertEquals("rows", ApiResult.Ok("rows").getOrNull())
        assertNull(ApiResult.Network.getOrNull<String>())
        assertNull(ApiResult.Unauthorized.getOrNull<String>())
        assertNull(ApiResult.HttpError(500, "boom").getOrNull<String>())
    }

    private fun startServer(): MockWebServer = MockWebServer().also {
        it.start()
        servers += it
    }

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse.Builder()
        .code(code)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()

    private fun api(server: MockWebServer): StatusApi {
        val stack = HubHttpClient.create(HubHttpConfig(server.url("/"), "0.1.29", store))
        return Retrofit.Builder()
            .baseUrl(stack.baseUrl)
            .client(stack.client)
            .addConverterFactory(HubJson.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(StatusApi::class.java)
    }
}
