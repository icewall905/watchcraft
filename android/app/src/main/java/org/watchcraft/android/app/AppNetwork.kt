package org.watchcraft.android.app

import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.watchcraft.android.BuildConfig
import org.watchcraft.android.net.HubApi
import org.watchcraft.android.net.HubHttpClient
import org.watchcraft.android.net.HubHttpConfig
import org.watchcraft.android.net.WebViewCookieStore

/**
 * The app's one HTTP stack: the [HubHttpClient] built for the saved server, the [HubHttpConfig] it was built
 * from, the [HubApi] over it, and the one Coil image loader that fetches thumbnails through the same client.
 *
 * `AppContainer` owns this object as `container.network` and is the only caller of [install]: one collector on
 * the container's scope follows the settings, so a saved server, a changed server or a profile switch reaches
 * the client without any screen asking. The screens then read [client], [config] and [api], or — normally — the
 * repositories the container built over them (`AppRepositories`).
 *
 * Two things are deliberate:
 *
 * - **One client for images and JSON.** Coil fetches thumbnails through the same OkHttp client as the API
 *   (the documented contract of `ui/common`'s `imageLoader` parameter: one cookie jar, one connection pool, one
 *   50 MB disk cache). The client is the auth: `/api/thumb/{id}` is served to the session cookies the WebView
 *   created.
 * - **The profile id is not read from the cookie yet.** `X-Profile-Id` comes from the DataStore value, so a
 *   profile switched inside the WebView is not reflected in native requests until the app is restarted. That is
 *   T-222/N-24's job (`data/ActiveProfile.kt` reads `wc_profile_<account>` through the cookie store); this
 *   object then takes the flow instead of [install]'s value.
 */
object AppNetwork {

    /** The saved origin the current client was built for, or `null` when this device has no usable server. */
    @Volatile
    private var origin: String? = null

    @Volatile
    private var instance: HubHttpClient? = null

    @Volatile
    private var liveConfig: HubHttpConfig? = null

    @Volatile
    private var liveApi: HubApi? = null

    /**
     * The active profile for `X-Profile-Id`, refreshed on every [install]. Read on OkHttp's threads, never from
     * disk, exactly as `HubHttpConfig.profileId` requires.
     */
    @Volatile
    private var profile: Long? = null

    /** Stands in before a server is configured: a request without cookies, rather than a crash in Coil. */
    private val unauthenticated: OkHttpClient by lazy { OkHttpClient() }

    /** The app's client, or `null` while this device has no server (setup screen). */
    fun client(): HubHttpClient? = instance

    /** The config [client] was built from — what `WatchDeps` needs — or `null` with no server. */
    fun config(): HubHttpConfig? = liveConfig

    /** The Hub's API over [client], or `null` while this device has no server. */
    fun api(): HubApi? = liveApi

    /** The loader every `AsyncImage` uses: `SingletonImageLoader.get(context)` in Coil's own terms. */
    fun imageLoader(context: Context): ImageLoader = SingletonImageLoader.get(context)

    /**
     * Brings the client, its config and its API in line with the saved settings. Idempotent and cheap to call on
     * every settings change: a new saved [origin] builds a new client (a different Hub is a different cookie
     * scope and base URL), the same one only refreshes [profileId].
     *
     * @param origin the canonical saved origin (`https://hub.example`), or `null` when there is none yet.
     * @return the live client, or `null` when there is no usable server — the caller builds the repositories
     *   over exactly the instance it hands back, so the client and the repositories cannot disagree.
     */
    @Synchronized
    fun install(context: Context, origin: String?, profileId: Long?): HubHttpClient? {
        profile = profileId
        val current = instance
        if (origin == null) {
            clear()
            return null
        }
        if (this.origin == origin && current != null) return current
        val url = origin.toHttpUrlOrNull() ?: run {
            clear()
            return null
        }
        val config = HubHttpConfig(
            server = url,
            versionName = BuildConfig.VERSION_NAME,
            cookieStore = WebViewCookieStore(),
            profileId = { profile },
            // No account id is stored on the device yet; the `wc_active` cookie decides (N-24).
            account = { null },
            cacheDir = context.applicationContext.cacheDir,
        )
        val built = HubHttpClient.create(config)
        instance = built
        liveConfig = config
        liveApi = HubApi.create(built)
        this.origin = origin
        return built
    }

    /** No server: every reader answers `null` again, and Coil falls back to the unauthenticated stand-in. */
    @Synchronized
    private fun clear() {
        origin = null
        instance = null
        liveConfig = null
        liveApi = null
    }

    /**
     * Registers the app-wide image loader, once, from `HubApp.onCreate`.
     *
     * The fetcher asks for the call factory per request instead of capturing a client, because the client cannot
     * exist before the saved server is read (DataStore, off the main thread). By the time a screen draws a
     * thumbnail the client is there; before that, the unauthenticated stand-in fails the request and the card
     * falls back to its gradient, which is what `ui/common` already does without an image.
     */
    fun installImageLoader() {
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context)
                .components { add(OkHttpNetworkFetcherFactory(callFactory = { callFactory() })) }
                .build()
        }
    }

    /** `Call.Factory` per image request: the live client, so a server change needs no loader rebuild. */
    private fun callFactory(): Call.Factory = instance?.client ?: unauthenticated
}
