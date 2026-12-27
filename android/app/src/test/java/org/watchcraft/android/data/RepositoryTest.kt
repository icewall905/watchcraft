package org.watchcraft.android.data

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.QueueDispatcher
import mockwebserver3.RecordedRequest
import java.util.concurrent.atomic.AtomicInteger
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

    /** `GET /api/feed/latest` runs beside the home rows, so it cannot share their queue. `null`: a server without it. */
    @Volatile
    protected var latest: String? = null
    private val counted = AtomicInteger()

    /** Requests other than `/api/feed/latest`. */
    protected val requestCount: Int get() = counted.get()

    private val hub = object : QueueDispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.target == LATEST) return json(latest ?: "{}", if (latest == null) 404 else 200)
            counted.incrementAndGet()
            return super.dispatch(request)
        }
    }

    @Before
    fun startHub() {
        server = MockWebServer()
        server.dispatcher = hub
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

    /** The request the code under test just made, `/api/feed/latest` aside. */
    protected fun takeRequest(): RecordedRequest {
        while (true) server.takeRequest().let { if (it.target != LATEST) return it }
    }

    companion object {
        /** The active profile the config hands every request as `X-Profile-Id`. */
        const val PROFILE_ID = 7L

        private const val LATEST = "/api/feed/latest"
    }
}

/** The request body as text, which is what a body assertion compares. */
fun RecordedRequest.bodyText(): String = body?.utf8().orEmpty()
