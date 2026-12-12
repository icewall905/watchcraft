package org.watchcraft.android.net

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cookie jar in both directions: what the Hub sets reaches the shared store and comes back on the next
 * request, and nothing crosses to another origin.
 */
class WebViewCookieJarTest {
    private val store = FakeCookieStore()
    private val servers = mutableListOf<MockWebServer>()

    @After
    fun stopServers() {
        servers.forEach { it.close() }
    }

    @Test
    fun aCookieSetByTheHubIsStoredAndSentBack() {
        val server = startServer()
        server.enqueue(
            MockResponse.Builder()
                .addHeader("Set-Cookie", "wc_s_acctpublic1=token-1; Path=/; HttpOnly; SameSite=Lax")
                .addHeader("Content-Type", "application/json")
                .body("""{"ok":true}""")
                .build()
        )
        server.enqueue(MockResponse.Builder().body("""{"ok":true}""").build())
        val client = clientFor(server)

        client.newCall(Request.Builder().url(server.url("/api/auth/status")).build()).execute().close()
        client.newCall(Request.Builder().url(server.url("/api/feed/home")).build()).execute().close()

        val login = server.takeRequest()
        val home = server.takeRequest()
        assertEquals(listOf("wc_s_acctpublic1"), store.names(server.url("/")))
        assertNull(login.headers["Cookie"])
        assertEquals("wc_s_acctpublic1=token-1", home.headers["Cookie"])
        assertTrue("every write is flushed before the WebView reads the jar", store.flushes >= 1)
    }

    @Test
    fun aCookieFromAnotherOriginIsNeverStored() {
        val hub = startServer()
        val other = startServer()
        hub.enqueue(MockResponse.Builder().body("{}").build())
        other.enqueue(
            MockResponse.Builder().addHeader("Set-Cookie", "wc_s_evil=planted; Path=/").body("{}").build()
        )
        val client = clientFor(hub)

        client.newCall(Request.Builder().url(other.url("/api/anything")).build()).execute().close()

        assertTrue(store.storedCookies(other.url("/")).isEmpty())
        assertTrue(store.storedCookies(hub.url("/")).isEmpty())
    }

    @Test
    fun aRequestToAnotherOriginCarriesNoSessionCookie() {
        val hub = startServer()
        val other = startServer()
        store.setCookie(hub.url("/"), "wc_s_acctpublic1=token-1; Path=/")
        hub.enqueue(MockResponse.Builder().body("{}").build())
        other.enqueue(MockResponse.Builder().body("{}").build())
        val client = clientFor(hub)

        client.newCall(Request.Builder().url(other.url("/api/anything")).build()).execute().close()
        client.newCall(Request.Builder().url(hub.url("/api/feed/home")).build()).execute().close()

        assertNull(other.takeRequest().headers["Cookie"])
        assertEquals("wc_s_acctpublic1=token-1", hub.takeRequest().headers["Cookie"])
    }

    @Test
    fun everyStoredCookieGoesOutOnOneHeader() {
        val hub = startServer()
        store.setCookie(hub.url("/"), "wc_s_acctpublic1=token-1; Path=/")
        store.setCookie(hub.url("/"), "wc_active=acct-public-1; Path=/")
        hub.enqueue(MockResponse.Builder().body("{}").build())

        clientFor(hub).newCall(Request.Builder().url(hub.url("/api/health")).build()).execute().close()

        assertEquals("wc_s_acctpublic1=token-1; wc_active=acct-public-1", hub.takeRequest().headers["Cookie"])
    }

    @Test
    fun theJarReadsOnlyTheHubsOrigin() {
        val hub = startServer()
        val other = startServer()
        store.setCookie(hub.url("/"), "wc_s_acctpublic1=token-1; Path=/")
        store.setCookie(other.url("/"), "wc_s_other=token-2; Path=/")
        val jar = WebViewCookieJar(store, hub.url("/"))

        val forHub = jar.loadForRequest(hub.url("/api/feed/home"))
        val forElsewhere = jar.loadForRequest(other.url("/api/feed/home"))
        val forAnotherPath = jar.loadForRequest(hub.url("/auth/status"))

        assertEquals(listOf("wc_s_acctpublic1"), forHub.map { it.name })
        assertTrue(forElsewhere.isEmpty())
        assertEquals(listOf("wc_s_acctpublic1"), forAnotherPath.map { it.name })
    }

    @Test
    fun theJarWritesOnlyTheHubsOrigin() {
        val hub = startServer()
        val other = startServer()
        val jar = WebViewCookieJar(store, hub.url("/"))
        val cookie = checkNotNull(Cookie.parse(hub.url("/"), "wc_s_acctpublic1=token-1; Path=/; HttpOnly"))

        jar.saveFromResponse(other.url("/api/anything"), listOf(cookie))
        assertTrue(store.storedCookies(other.url("/")).isEmpty())
        assertTrue(store.storedCookies(hub.url("/")).isEmpty())

        jar.saveFromResponse(hub.url("/api/auth/status"), listOf(cookie))
        assertEquals(listOf("wc_s_acctpublic1"), store.names(hub.url("/")))
        assertEquals(1, store.flushes)
    }

    private fun startServer(): MockWebServer = MockWebServer().also {
        it.start()
        servers += it
    }

    private fun clientFor(server: MockWebServer): OkHttpClient =
        HubHttpClient.builder(HubHttpConfig(server.url("/"), "0.1.29", store)).build()

    @Test
    fun aResponseWithoutCookiesDoesNotFlushTheStore() {
        val hub = startServer()
        val jar = WebViewCookieJar(store, hub.url("/"))

        jar.saveFromResponse(hub.url("/api/thumb/abc"), emptyList())

        assertEquals(0, store.flushes)
    }
}
