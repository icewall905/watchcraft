package org.watchcraft.android.net

import okhttp3.Cache
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Everything the shared client needs from the app, all of it passed in: the saved server, the version name
 * `BuildConfig` would give, the WebView's cookie store and the two active ids. Nothing is read from a static,
 * so the client builds — and is tested against MockWebServer — without a `Context`.
 *
 * @property profileId the active profile for `X-Profile-Id`. Called on an OkHttp thread for every request to
 *   the Hub, so return a value the app already holds (N-06 keeps one in memory as the DataStore flows arrive);
 *   never block on disk or a suspend function there.
 * @property account the active account's public id for `X-Account`. The server prefers it over the `wc_active`
 *   cookie (`accounts.resolve`), which is how a device signed into two accounts never silently acts as the
 *   other one. An empty string counts as "no account", like the falsy check in `frontend/src/lib/api.ts`.
 * @property cacheDir directory for the 50 MB disk cache, normally `context.cacheDir`; `null` keeps the client
 *   in memory only.
 */
class HubHttpConfig(
    val server: HttpUrl,
    val versionName: String,
    val cookieStore: CookieStore,
    val profileId: () -> Long? = { null },
    val account: () -> String? = { null },
    val cacheDir: File? = null,
)

/**
 * The app's HTTP stack: the one [OkHttpClient] — shared cookies with the WebView, the Hub headers, a disk
 * cache — plus the [baseUrl] Retrofit resolves `/api/...` against.
 *
 * The container (N-06) creates it once per saved server and hands the same instance to Retrofit, to Coil and
 * to every raw call, so thumbnails and JSON share one cookie jar, one connection pool and one cache.
 */
class HubHttpClient(val baseUrl: HttpUrl, val client: OkHttpClient) {
    companion object {
        /** Connect, read and write timeout: the Hub is on the LAN or one domain away. */
        const val TIMEOUT_SECONDS = 15L

        /** Disk cache budget, shared by thumbnails and JSON. */
        const val CACHE_BYTES = 50L * 1024 * 1024

        /** The notification token the WebView already sends (`MainActivity.java:253`). */
        const val NOTIFICATION_SUFFIX = "WatcherNtfy/2"

        /**
         * `WatchCraftAndroid/<versionName> WatcherNtfy/2`.
         *
         * Both tokens matter and in this order: the server labels the session "Android app" by the
         * `WatchCraftAndroid/` prefix (`_label` in `backend/bt/auth.py:108`) and the web UI offers its
         * native-only options by `WatcherNtfy/2` (`frontend/src/lib/navigation.ts`).
         */
        fun userAgent(versionName: String): String = "WatchCraftAndroid/$versionName $NOTIFICATION_SUFFIX"

        /**
         * The saved server as a base URL: Retrofit needs the trailing slash, and a saved address carries no
         * path, query or fragment.
         */
        fun baseUrl(server: HttpUrl): HttpUrl =
            server.newBuilder().encodedPath("/").query(null).fragment(null).build()

        /** The client builder, so a test can aim it at MockWebServer or swap the cache directory. */
        fun builder(config: HubHttpConfig): OkHttpClient.Builder = OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .cookieJar(WebViewCookieJar(config.cookieStore, config.server))
            .addInterceptor(UserAgentInterceptor(config.versionName))
            .addNetworkInterceptor(
                HubHeadersInterceptor(config.server, config.profileId, config.account)
            )
            .apply { config.cacheDir?.let { cache(Cache(it, CACHE_BYTES)) } }

        /** The app's client: [builder] built, with the base URL it belongs to. */
        fun create(config: HubHttpConfig): HubHttpClient =
            HubHttpClient(baseUrl(config.server), builder(config).build())
    }
}

/**
 * The app's User-Agent on every request that does not carry its own, as early as possible: `User-Agent` is
 * what the server records for the session and the sign-in screens show (`_label` in `backend/bt/auth.py`).
 */
private class UserAgentInterceptor(private val versionName: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header(USER_AGENT) != null) return chain.proceed(request)
        val stamped = request.newBuilder().header(USER_AGENT, HubHttpClient.userAgent(versionName)).build()
        return chain.proceed(stamped)
    }
}

/**
 * Adds the two identity headers to requests for the Hub: `X-Profile-Id`, the active profile
 * (`backend/bt/access.py:46`), and `X-Account` (`accounts.resolve` in `backend/bt/accounts.py`).
 *
 * They go to the Hub's own origin only: a signed `googlevideo.com` URL, an image on another host or a
 * redirect has no business learning which profile is watching. This is a network interceptor rather than an
 * application one for exactly that reason — OkHttp re-runs it on every redirect hop, so a hop to another host
 * starts without the profile id the first request legitimately carried. A header the caller set itself wins,
 * like `opts.headers` beats `accountHeaders()` in `request()`.
 */
private class HubHeadersInterceptor(
    private val origin: HttpUrl,
    private val profileId: () -> Long?,
    private val account: () -> String?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.sameOriginAs(origin)) return chain.proceed(request)
        val builder = request.newBuilder()
            .stamp(request, PROFILE_ID, profileId()?.toString())
            .stamp(request, ACCOUNT, account()?.takeIf { it.isNotEmpty() })
        return chain.proceed(builder.build())
    }

    private fun Request.Builder.stamp(request: Request, name: String, value: String?): Request.Builder {
        if (value != null && request.header(name) == null) header(name, value)
        return this
    }
}

private const val USER_AGENT = "User-Agent"
private const val PROFILE_ID = "X-Profile-Id"
private const val ACCOUNT = "X-Account"
