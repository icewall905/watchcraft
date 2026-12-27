package org.watchcraft.android.app

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.watchcraft.android.net.FakeCookieStore
import org.watchcraft.android.net.HubHttpClient
import org.watchcraft.android.net.HubHttpConfig
import org.watchcraft.android.net.getOrNull

/**
 * The container's wiring, as far as it can be checked without Android: the address rule that decides what the
 * app connects to, and the repository set that must all speak through the one client.
 *
 * `AppContainer` itself needs a `Context` and DataStore, so the two things it composes are tested where they
 * live — [serverSettingOf] as a pure function, and `AppRepositories` against a [MockWebServer] with the real
 * `HubHttpClient` the container builds. What this pins is that the set is not a bag of independently-wired
 * repositories: every call below reaches the same origin, carrying the same cookies, User-Agent and profile
 * header, which is the property the screens depend on.
 */
class AppWiringTest {

    private lateinit var server: MockWebServer
    private lateinit var http: HubHttpClient
    private lateinit var config: HubHttpConfig
    private lateinit var repositories: AppRepositories

    /** What the WebView's cookie jar would hold: the session the whole test speaks as. */
    private val store = FakeCookieStore()

    @Before
    fun startHub() {
        server = MockWebServer()
        server.start()
        config = HubHttpConfig(
            server = server.url("/"),
            versionName = "0.2.0",
            cookieStore = store,
            profileId = { 7L },
        )
        http = HubHttpClient.create(config)
        repositories = AppRepositories(http, config)
    }

    @After
    fun stopHub() {
        server.close()
    }

    // ---- the address rule the container applies to the saved setting ---------------------------------

    @Test
    fun `the saved address is normalised and the migration is what gets stored`() {
        assertEquals("https://hub.tdgs.org", serverSettingOf("https://hub.tdgs.org", false).origin)
        // Nothing to write: the saved value is already the canonical one.
        assertNull(serverSettingOf("https://hub.tdgs.org", false).stored)
    }

    @Test
    fun `a bare host is stored with its scheme`() {
        val setting = serverSettingOf("HUB.tdgs.org/", false)
        assertEquals("https://hub.tdgs.org", setting.origin)
        // `MainActivity.java:130`: the normalised value is written back, not just used in memory.
        assertEquals("https://hub.tdgs.org", setting.stored)
    }

    @Test
    fun `an install saved against the old host moves, and the move is written back`() {
        val setting = serverSettingOf("wc.tdgs.org", false)
        assertEquals("https://hub.tdgs.org", setting.origin)
        assertEquals("https://hub.tdgs.org", setting.stored)
    }

    @Test
    fun `an http address without the option is no address at all`() {
        assertEquals(ServerSetting.None, serverSettingOf("http://hub.local", false))
        assertEquals(ServerSetting.None, serverSettingOf("", false))
        assertEquals(ServerSetting.None, serverSettingOf("https://hub.tdgs.org/watch/abc", false))
        assertEquals("http://hub.local", serverSettingOf("http://hub.local", true).origin)
    }

    // ---- the repositories, over that one client -------------------------------------------------------

    @Test
    fun `every repository speaks through the container's client`() = runBlocking {
        enqueueJson("""{"ok":true}""")
        assertTrue(repositories.auth.health().getOrNull()?.ok == true)
        val health = takeRequest()
        assertEquals("/api/health", health.target)
        assertEquals("WatchCraftAndroid/0.2.0 WatcherNtfy/2", health.headers["User-Agent"])
        assertEquals("7", health.headers["X-Profile-Id"])

        enqueueJson("[]")
        enqueueJson("[]")
        assertNotNull(repositories.feed.home(profileId = 7L, perRow = 24).getOrNull())
        assertEquals(setOf("/api/feed/home?per_row=24", "/api/feed/latest"), setOf(takeRequest().target, takeRequest().target))

        enqueueJson("[]")
        assertNotNull(repositories.history.history().getOrNull())
        assertEquals("/api/history?limit=60", takeRequest().target)

        enqueueJson("[]")
        assertNotNull(repositories.search.search("cats").getOrNull())
        assertEquals("/api/search?q=cats&n=24", takeRequest().target)
    }

    @Test
    fun `a session cookie set by one repository is sent by the others`() = runBlocking {
        // One cookie jar is what makes the set one session: signing in through the WebView (or through this
        // client) has to reach the history write the player makes, without a second jar to keep in step.
        enqueueJson("""{"ok":true}""", setCookie = "wc_s_demo=abc; Path=/")
        repositories.auth.health()

        enqueueJson("[]")
        repositories.history.history()

        val first = takeRequest()
        assertNull(first.headers["Cookie"])
        val second = takeRequest()
        assertEquals("wc_s_demo=abc", second.headers["Cookie"])
        assertEquals(1, store.flushes)
    }

    private fun enqueueJson(body: String, setCookie: String? = null) {
        val response = MockResponse.Builder()
            .code(200)
            .addHeader("Content-Type", "application/json")
            .body(body)
        if (setCookie != null) response.addHeader("Set-Cookie", setCookie)
        server.enqueue(response.build())
    }

    private fun takeRequest() = server.takeRequest()
}
