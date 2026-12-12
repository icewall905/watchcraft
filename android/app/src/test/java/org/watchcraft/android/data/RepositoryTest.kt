package org.watchcraft.android.data

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Before
import org.watchcraft.android.net.FakeCookieStore
import org.watchcraft.android.net.HubApi
import org.watchcraft.android.net.HubHttpConfig

/**
 * The plumbing every repository test needs: a [MockWebServer] on a loopback port, the app's own HTTP stack
 * aimed at it, and the [HubApi] built from that stack.
 *
 * Nothing is stubbed but the server: each test enqueues the answer the Hub would give and asserts the request
 * that reached it, so the URL, query names and body under test are the ones Retrofit and OkHttp really put on
 * the wire — not a fake's idea of them.
 */
abstract class RepositoryTest {
    protected val store = FakeCookieStore()
    protected lateinit var server: MockWebServer
    protected lateinit var api: HubApi

    @Before
    fun startHub() {
        server = MockWebServer()
        server.start()
        api = HubApi.create(
            HubHttpConfig(
                server = server.url("/"),
                versionName = "0.1.29",
                cookieStore = store,
                profileId = { PROFILE_ID },
            )
        )
    }

    @After
    fun stopHub() {
        server.close()
    }

    /** Answers the next request with [body] as JSON. */
    protected fun enqueueJson(body: String, code: Int = 200) {
        server.enqueue(json(body, code))
    }

    /** A JSON [MockResponse], as the Hub sends them. */
    protected fun json(body: String, code: Int = 200): MockResponse = MockResponse.Builder()
        .code(code)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()

    /** The request the code under test just made. */
    protected fun takeRequest(): RecordedRequest = server.takeRequest()

    companion object {
        /** The active profile the config hands every request as `X-Profile-Id`. */
        const val PROFILE_ID = 7L
    }
}

/** The request body as text, which is what a body assertion compares. */
fun RecordedRequest.bodyText(): String = body?.utf8().orEmpty()
