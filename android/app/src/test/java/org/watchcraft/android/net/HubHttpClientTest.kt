package org.watchcraft.android.net

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The client's own contract: User-Agent, the two identity headers, the timeouts, the disk cache. */
class HubHttpClientTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val store = FakeCookieStore()
    private val servers = mutableListOf<MockWebServer>()

    @After
    fun stopServers() {
        servers.forEach { it.close() }
    }

    @Test
    fun theUserAgentNamesTheAppAndTheNotifier() {
        assertEquals("WatchCraftAndroid/0.1.29 WatcherNtfy/2", HubHttpClient.userAgent("0.1.29"))
    }

    @Test
    fun theBaseUrlIsARootPathRetrofitCanResolve() {
        val server = startServer()

        val base = HubHttpClient.baseUrl(server.url("/some/path"))

        assertEquals(server.url("/").toString(), base.toString())
        assertEquals(server.url("/api/health").toString(), base.resolve("api/health").toString())
    }

    @Test
    fun aRequestToTheHubCarriesTheUserAgentProfileAndAccount() {
        val server = startServer()
        server.enqueue(MockResponse.Builder().body("{}").build())

        val client = clientFor(server, profileId = { 7L }, account = { "acct-public-1" })
        client.newCall(Request.Builder().url(server.url("/api/feed/home")).build()).execute().close()

        val request = server.takeRequest()
        assertEquals("WatchCraftAndroid/0.1.29 WatcherNtfy/2", request.headers["User-Agent"])
        assertEquals("7", request.headers["X-Profile-Id"])
        assertEquals("acct-public-1", request.headers["X-Account"])
    }

    @Test
    fun aHeaderTheCallerSetWins() {
        val server = startServer()
        server.enqueue(MockResponse.Builder().body("{}").build())

        val client = clientFor(server, profileId = { 7L }, account = { "acct-public-1" })
        client.newCall(
            Request.Builder()
                .url(server.url("/api/feed/category/3"))
                .header("X-Profile-Id", "3")
                .header("X-Account", "acct-public-2")
                .build()
        ).execute().close()

        val request = server.takeRequest()
        assertEquals("3", request.headers["X-Profile-Id"])
        assertEquals("acct-public-2", request.headers["X-Account"])
    }

    @Test
    fun noActiveProfileAndNoAccountMeanNoIdentityHeaders() {
        val server = startServer()
        server.enqueue(MockResponse.Builder().body("{}").build())

        clientFor(server).newCall(Request.Builder().url(server.url("/api/health")).build()).execute().close()

        val request = server.takeRequest()
        assertNull(request.headers["X-Profile-Id"])
        assertNull(request.headers["X-Account"])
        assertEquals("WatchCraftAndroid/0.1.29 WatcherNtfy/2", request.headers["User-Agent"])
    }

    @Test
    fun anEmptyAccountIsNoAccount() {
        val server = startServer()
        server.enqueue(MockResponse.Builder().body("{}").build())

        clientFor(server, account = { "" }).newCall(Request.Builder().url(server.url("/api/health")).build())
            .execute().close()

        assertNull(server.takeRequest().headers["X-Account"])
    }

    @Test
    fun identityHeadersStayOnTheHubsOrigin() {
        val hub = startServer()
        val other = startServer()
        hub.enqueue(MockResponse.Builder().body("{}").build())
        other.enqueue(MockResponse.Builder().body("{}").build())

        val client = clientFor(hub, profileId = { 7L }, account = { "acct-public-1" })
        client.newCall(Request.Builder().url(other.url("/redirected")).build()).execute().close()

        val request = other.takeRequest()
        assertNull(request.headers["X-Profile-Id"])
        assertNull(request.headers["X-Account"])
        assertEquals("WatchCraftAndroid/0.1.29 WatcherNtfy/2", request.headers["User-Agent"])
    }

    @Test
    fun anOffOriginRedirectDropsTheIdentityHeaders() {
        val hub = startServer()
        val other = startServer()
        hub.enqueue(
            MockResponse.Builder().code(302).addHeader("Location", other.url("/landing").toString()).build()
        )
        other.enqueue(MockResponse.Builder().body("{}").build())

        val client = clientFor(hub, profileId = { 7L }, account = { "acct-public-1" })
        client.newCall(Request.Builder().url(hub.url("/moved")).build()).execute().close()

        val landed = other.takeRequest()
        assertEquals("/landing", landed.target)
        assertNull(landed.headers["X-Profile-Id"])
        assertNull(landed.headers["X-Account"])
        assertEquals("7", hub.takeRequest().headers["X-Profile-Id"])
    }

    @Test
    fun theTimeoutsAreFifteenSeconds() {
        val client = clientFor(startServer())

        assertEquals(15_000, client.connectTimeoutMillis)
        assertEquals(15_000, client.readTimeoutMillis)
        assertEquals(15_000, client.writeTimeoutMillis)
    }

    @Test
    fun theDiskCacheHoldsFiftyMegabytes() {
        val client = HubHttpClient.builder(
            HubHttpConfig(startServer().url("/"), "0.1.29", store, cacheDir = folder.newFolder("http"))
        ).build()

        assertEquals(HubHttpClient.CACHE_BYTES, client.cache?.maxSize())
        assertEquals(50L * 1024 * 1024, client.cache?.maxSize())
    }

    @Test
    fun withoutACacheDirectoryNothingIsCached() {
        assertNull(clientFor(startServer()).cache)
    }

    @Test
    fun aCachedGetIsServedWithoutASecondRequest() {
        val server = startServer()
        server.enqueue(
            MockResponse.Builder()
                .addHeader("Cache-Control", "max-age=60")
                .addHeader("Content-Type", "application/json")
                .body("""{"ok":true}""")
                .build()
        )
        val client = HubHttpClient.builder(
            HubHttpConfig(server.url("/"), "0.1.29", store, cacheDir = folder.newFolder("cache"))
        ).build()

        val first = client.newCall(Request.Builder().url(server.url("/api/health")).build()).execute()
        first.use { assertEquals("""{"ok":true}""", it.body.string()) }
        val second = client.newCall(Request.Builder().url(server.url("/api/health")).build()).execute()
        second.use { assertEquals("""{"ok":true}""", it.body.string()) }

        assertEquals(1, server.requestCount)
        assertTrue((client.cache?.size() ?: 0L) > 0L)
    }

    private fun startServer(): MockWebServer = MockWebServer().also {
        it.start()
        servers += it
    }

    private fun clientFor(
        server: MockWebServer,
        profileId: () -> Long? = { null },
        account: () -> String? = { null },
    ): OkHttpClient = HubHttpClient.builder(
        HubHttpConfig(server.url("/"), "0.1.29", store, profileId, account)
    ).build()
}
