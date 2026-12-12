package org.watchcraft.android.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.watchcraft.android.net.CookieStore
import org.watchcraft.android.net.HubHttpClient
import org.watchcraft.android.net.HubHttpConfig
import org.watchcraft.android.net.sameOriginAs
import java.util.concurrent.TimeUnit

/**
 * The headers a media request carries, decided from values alone.
 *
 * This is the part of "playback must be as signed in as the API is" that can be wrong silently, so it is a
 * pure function of the URL, the server and the two ids, with no Android and no OkHttp call: a test feeds it
 * URLs and reads the headers.
 *
 * The rules, and why each one is what it is:
 *
 * - **Same origin only.** [sameOriginAs] is the app's single definition of "the Hub" (scheme, host, port),
 *   the one `WebViewCookieJar` enforces. A signed `googlevideo.com` URL — which `/api/proxy/{token}`
 *   redirects to server-side today, and which a future manifest could name directly — gets no cookie and
 *   learns nothing about who is watching.
 * - **`/api/proxy/{token}` gets nothing.** Those URLs carry their own signature in the token
 *   (`streams.sign_url`), and the proxy route reads nothing but `Range` (`bt/api/video.py:220` — `verify_token`
 *   even takes the upstream `User-Agent` from the token itself). The ticket says do not add one, and segments
 *   are the vast majority of media requests, so this is also the cheaper path.
 * - **`X-Profile-Id` on the manifest.** `/api/video/{id}/manifest.mpd` resolves the profile from the
 *   `wc_profile_<account>` cookie when no header is present (`bt/api/video.py:145`). The native client sends
 *   the header everywhere else, and sending it here too keeps one answer to "which profile is watching"
 *   instead of two that can disagree.
 * - **The device User-Agent.** `_label` in `backend/bt/auth.py:108` names the session by the
 *   `WatchCraftAndroid/` prefix; a media request with the stock `ExoPlayerLib` agent would be recorded as a
 *   different client.
 */
object MediaRequestHeaders {
    const val USER_AGENT = "User-Agent"
    const val COOKIE = "Cookie"
    const val PROFILE_ID = "X-Profile-Id"

    /** The range-proxy prefix; token-authenticated, never cookie-authenticated. */
    const val PROXY_PREFIX = "/api/proxy/"

    /**
     * The headers to add to a request for [url], or an empty map when it is not a request the app may sign.
     *
     * [cookieHeader] is a ready `Cookie` header (`CookieManager.getCookie` already answers in that shape);
     * blank counts as absent.
     */
    fun of(
        url: HttpUrl,
        server: HttpUrl,
        cookieHeader: String?,
        profileId: Long?,
        userAgent: String? = null,
    ): Map<String, String> {
        if (!url.sameOriginAs(server)) return emptyMap()
        if (url.encodedPath.startsWith(PROXY_PREFIX)) return emptyMap()
        val headers = LinkedHashMap<String, String>(3)
        if (!userAgent.isNullOrBlank()) headers[USER_AGENT] = userAgent
        if (!cookieHeader.isNullOrBlank()) headers[COOKIE] = cookieHeader
        if (profileId != null) headers[PROFILE_ID] = profileId.toString()
        return headers
    }
}

/**
 * The `DataSource.Factory` every media request in the app goes through: Media3's
 * [OkHttpDataSource] over the app's one [OkHttpClient], wrapped in a [ResolvingDataSource] that stamps the
 * per-request identity headers.
 *
 * ### Two layers, deliberately
 *
 * The client already carries the whole session — `WebViewCookieJar` over the same [CookieStore] the API
 * uses, the `WatchCraftAndroid/…` `User-Agent`, and the network interceptor that adds `X-Profile-Id` /
 * `X-Account` to Hub-origin requests. Running media through that client is what makes playback share the
 * API's connection pool, HTTP cache and TLS connections instead of opening a second stack with its own.
 *
 * [MediaRequestHeaders] stays on top of it rather than being replaced by it. The client's headers are
 * added by interceptors that run *after* the request is built and that skip a header already present, so
 * stamping the `DataSpec` here keeps the decision explicit, testable as a pure function, and identical to
 * what the client would do — one store, one origin rule, one profile id, two places that agree by
 * construction. It also keeps the `Cookie` on the manifest decided by the same five rules a reviewer can
 * read and a test can assert, rather than by whatever the jar happens to hold.
 *
 * The stamp is applied **per request, at `open()` time**, not once when the factory is built: switching
 * profile in the WebView and pressing play again must work without rebuilding the player.
 *
 * ### One number is different
 *
 * [mediaClient] derives the media client from the shared one with a longer read timeout. `newBuilder()`
 * copies every reference — `ConnectionPool`, `Cache`, `Dispatcher`, `CookieJar`, the interceptor chain,
 * the socket factory — so a media request reuses the API's connections and TLS sessions; only the timeout
 * ints differ, because the API's 15 s read timeout is applied to the socket read that waits for the DASH
 * manifest, and `/api/video/{id}/manifest.mpd` can spend longer than that extracting info, probing streams
 * and retrying twice server-side (`bt/api/video.py:144`). A 15 s cap there would turn the slowest, most
 * useful request into a playback failure and a pointless drop to the progressive fallback.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object MediaHttp {
    /**
     * How long one socket read may take while a manifest is built.
     *
     * Read timeouts are per socket read, not per call: this only bounds how long the server may think
     * before it starts answering, which is exactly the window a cold manifest needs.
     */
    const val READ_TIMEOUT_MS = 60_000L

    /**
     * A [DataSource.Factory] that opens media URLs through the app's own client, with the app's cookies.
     *
     * [client] and [config] are the two halves of the same `HubHttpClient`: it is the client every other
     * request uses, and the config is the `server`, `cookieStore`, `versionName` and `profileId` it was
     * built from, so the two layers cannot drift apart.
     */
    fun dataSourceFactory(client: OkHttpClient, config: HubHttpConfig): DataSource.Factory {
        val userAgent = HubHttpClient.userAgent(config.versionName)
        val upstream = OkHttpDataSource.Factory(mediaClient(client))
        return ResolvingDataSource.Factory(upstream, HubMediaResolver(config, userAgent))
    }

    /**
     * The shared client, with only [READ_TIMEOUT_MS] changed.
     *
     * `internal` so a test can assert that the pool, cache, cookie jar and interceptor chain really are the
     * shared instances: "shares the API client" is a claim about object identity, and it is worth pinning.
     */
    internal fun mediaClient(client: OkHttpClient): OkHttpClient = client.newBuilder()
        .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()
}

/** Stamps the per-request headers onto a [DataSpec], using [MediaRequestHeaders] for the decision. */
@androidx.annotation.OptIn(UnstableApi::class)
private class HubMediaResolver(
    private val config: HubHttpConfig,
    private val userAgent: String,
) : ResolvingDataSource.Resolver {
    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val url = dataSpec.uri.toString().toHttpUrlOrNull() ?: return dataSpec
        if (!url.sameOriginAs(config.server)) return dataSpec
        val headers = MediaRequestHeaders.of(
            url = url,
            server = config.server,
            cookieHeader = cookieOf(url, config.cookieStore),
            profileId = config.profileId(),
            userAgent = userAgent,
        )
        return if (headers.isEmpty()) dataSpec else dataSpec.withAdditionalHeaders(headers)
    }

    /** The `Cookie` header the WebView would send to [url]; a store that throws is a store with no cookies. */
    private fun cookieOf(url: HttpUrl, store: CookieStore): String? =
        runCatching { store.cookieHeader(url) }.getOrNull()
}
