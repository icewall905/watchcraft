package org.watchcraft.android.player

import androidx.media3.datasource.ResolvingDataSource
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.net.FakeCookieStore
import org.watchcraft.android.net.HubHttpClient
import org.watchcraft.android.net.HubHttpConfig

/**
 * The media transport: Media3's `OkHttpDataSource` over the app's one `OkHttpClient`, wrapped in the
 * [ResolvingDataSource] that stamps the identity headers.
 *
 * "Media shares the API client's pool, cache and TLS session" is a claim about object identity, so it is
 * asserted as one: the whole point of the swap is that a media request reuses the connections the JSON
 * calls are already using, rather than opening a second HTTP stack beside them.
 */
class MediaHttpTest {
    private val server = "https://hub.example/".toHttpUrl()

    private val client: OkHttpClient = HubHttpClient.builder(
        HubHttpConfig(
            server = server,
            versionName = "0.2.0",
            cookieStore = FakeCookieStore(),
            profileId = { 7L },
        )
    ).build()

    private val config = HubHttpConfig(
        server = server,
        versionName = "0.2.0",
        cookieStore = FakeCookieStore(),
        profileId = { 7L },
    )

    private var hub: MockWebServer? = null

    @After
    fun stopHub() {
        hub?.close()
    }

    @Test
    fun theMediaClientIsTheSharedClientInEveryWayThatMatters() {
        val media = MediaHttp.mediaClient(client)

        // Same instances, not copies: one pool, one cache, one dispatcher, one cookie jar, one interceptor
        // chain — so media reuses the API's TCP connections and TLS sessions.
        assertSame(client.connectionPool, media.connectionPool)
        assertSame(client.dispatcher, media.dispatcher)
        assertSame(client.cookieJar, media.cookieJar)
        assertSame(client.cache, media.cache)
        // The lists are rebuilt by newBuilder(); the interceptor instances inside them are the same ones.
        assertEquals(client.interceptors, media.interceptors)
        assertEquals(client.networkInterceptors, media.networkInterceptors)
        assertSame(client.authenticator, media.authenticator)
        assertNotSame("a longer read timeout needs its own instance", client, media)
    }

    @Test
    fun theOnlyDifferenceIsTheManifestReadTimeout() {
        val media = MediaHttp.mediaClient(client)

        // A cold `/manifest.mpd` can outlast the API client's 15 s; a read timeout bounds the wait for the
        // server's first byte, which is exactly that window.
        assertEquals(MediaHttp.READ_TIMEOUT_MS, media.readTimeoutMillis.toLong())
        assertEquals(HubHttpClient.TIMEOUT_SECONDS * 1_000, client.readTimeoutMillis.toLong())
        assertEquals(client.connectTimeoutMillis, media.connectTimeoutMillis)
        assertEquals(client.writeTimeoutMillis, media.writeTimeoutMillis)
    }

    @Test
    fun everyDataSourceIsTheResolvingWrapperOverOkHttp() {
        val factory = MediaHttp.dataSourceFactory(client, config)

        // The wrapper is what applies MediaRequestHeaders per request; dropping it would silently stop the
        // explicit cookie/profile stamping even though the jar would still be there.
        assertTrue(factory.createDataSource() is ResolvingDataSource)
        assertNotNull(factory.createDataSource())
    }

    @Test
    fun theMediaClientStillSendsTheSessionsCookieAndProfile() {
        // Object identity says the plumbing is shared; this says it works: a request through the derived
        // client carries the cookie the WebView signed in with, plus the two headers the API client adds.
        val mock = MockWebServer().also { it.start() }
        hub = mock
        val origin = mock.url("/")
        val store = FakeCookieStore()
        store.setCookie(origin, "wc_s_abc=token; Path=/")
        val shared = HubHttpClient.create(
            HubHttpConfig(server = origin, versionName = "0.2.0", cookieStore = store, profileId = { 7L })
        ).client
        mock.enqueue(MockResponse.Builder().code(200).body("mpd").build())

        MediaHttp.mediaClient(shared).newCall(
            Request.Builder()
                .url(origin.newBuilder().addPathSegments("api/video/dQw4w9WgXcQ/manifest.mpd").build())
                .build()
        ).execute().use { response -> assertTrue(response.isSuccessful) }

        val recorded = mock.takeRequest()
        assertEquals("wc_s_abc=token", recorded.headers["Cookie"])
        assertEquals("7", recorded.headers["X-Profile-Id"])
        assertEquals("WatchCraftAndroid/0.2.0 WatcherNtfy/2", recorded.headers["User-Agent"])
    }
}
