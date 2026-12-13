package org.watchcraft.android.app

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.watchcraft.android.data.ActiveProfile
import org.watchcraft.android.net.WebViewCookieStore
import org.watchcraft.android.player.PlayerSettings
import org.watchcraft.android.ui.video.WatchDeps

/** The one settings file. A `Context` property, so repeated container creation reuses one DataStore. */
internal val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * The app's hand-rolled dependency container — no Hilt, no service locator, one instance owned by
 * `HubApp` and reached as `HubApp.container`.
 *
 * It holds what the whole process shares: the settings store, the detected device class, a scope that
 * outlives an Activity, the one HTTP stack ([network]) and the repositories built over it
 * ([repositories]).
 *
 * ### The network is derived from the settings, once
 *
 * [wiring] is the single place that turns a saved [Settings] into a client: it normalises and migrates the
 * address (`serverSettingOf`), writes the migrated value back the way `MainActivity.java:130` does, installs
 * the client ([AppNetwork.install]) and, when that produced a *different* client, rebuilds [repositories] over
 * it. It waits for [settingsReady] first, so the import of the WebView shell's `connection` preferences has
 * landed before the first address is judged — otherwise the container would install "no server" for a device
 * that has had one for a year, and only fix it a frame later.
 *
 * A repository set therefore never mixes one server's client with another's, and the screens only ever read
 * `container.repositories`: null means "no usable server", which is the setup screen, not an error.
 *
 * ### Where the profile comes from
 *
 * `X-Profile-Id` is [activeProfile]: `wc_profile_<account>` from the WebView's cookie, with
 * [Settings.activeProfileId] as the fallback, so a profile switched inside the page is what the next native
 * request carries and a fresh install without a web session still behaves. [wire] binds it to each settings
 * snapshot and hands the same object to [AppNetwork.install], whose interceptor reads it in memory.
 *
 * ### What is still somebody else's
 *
 * Composing `ui/nav`'s `HubAuthGate` around the shell's screens, and recording a `401` through
 * [ActiveProfile.markUnauthorized] where `net` maps one: those two lines are what hand a viewer with no profile,
 * or a lost session, to the web's `/welcome`.
 *
 * Constructing the container does no disk work: DataStore opens its file on the first read inside
 * [appScope], and the legacy preferences are opened inside [settingsReady].
 */
class AppContainer(context: Context) {
    /** Application context: a container must never hold an Activity. */
    val context: Context = context.applicationContext

    /** Lives as long as the process: cache warmers, migrations, progress beacons. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val deviceClass: DeviceClass = detectDeviceClass(context)

    val settings = SettingsStore(context.settingsDataStore)

    /**
     * Who is watching, as the WebView's cookies say: `wc_profile_<account>`, with the DataStore value as the
     * fallback. One instance for the process, because two would disagree the moment the web switches a profile —
     * [wire] binds it to every settings snapshot and [network] stamps its in-memory answer on each request, and
     * `ui/nav`'s gate reads the same flows.
     */
    val activeProfile = ActiveProfile(WebViewCookieStore())

    /**
     * The one HTTP stack: the client for the saved server, its config, the API over it and the image loader.
     * `AppNetwork` is an object because OkHttp's connection pool and the cookie jar are process-wide by nature;
     * this property is how the rest of the app reaches it without naming a singleton.
     */
    val network: AppNetwork = AppNetwork

    /**
     * The one-time import of the WebView shell's `connection` preferences. Readers collect
     * [SettingsStore.settings], which emits the imported values as soon as this finishes, so nobody
     * has to block on it. Both the prefs file and the DataStore write happen on [appScope].
     */
    val settingsReady: Job = appScope.launch {
        val legacy = context.getSharedPreferences(Legacy.FILE, Context.MODE_PRIVATE)
        settings.importLegacy(SharedPreferencesReader(legacy))
    }

    private val _server = MutableStateFlow<String?>(null)

    /**
     * The canonical origin the app is wired to — `ServerAddress.normalize` then `migrate` applied to the saved
     * value — or `null` while this device has no usable server (or before [wiring] has seen the settings).
     *
     * This is the address the one client was built for, and the one the migration was written back as, so it is
     * also what the WebView shell loads: one rule, one value, whichever half of the app asks.
     */
    val server: StateFlow<String?> = _server.asStateFlow()

    private val _repositories = MutableStateFlow<AppRepositories?>(null)

    /**
     * The repositories over [network]'s live client, or `null` while this device has no usable server.
     *
     * A flow rather than a plain field so a screen that is already composed follows a server change: the
     * value is replaced whenever a different server builds a different client.
     */
    val repositories: StateFlow<AppRepositories?> = _repositories.asStateFlow()

    /**
     * Keeps [network], [server] and [repositories] in line with the settings for the life of the process — the job
     * the WebView shell did inline on every launch and the Compose shell did in a `LaunchedEffect`, now in one
     * place that also runs while no Activity exists (an update check, a Watcher notification).
     *
     * Exposed like [settingsReady] so a later ticket (or a test with a `Context`) can await the first application
     * instead of guessing when the client is there.
     */
    val wiring: Job = appScope.launch {
        settingsReady.join()
        settings.settings.collect { value -> wire(value) }
    }

    /**
     * Coil's singleton loader, over [network]. Called from `HubApp.onCreate`, because it has to exist before the
     * first card composes and has to outlive any Activity.
     */
    fun installImageLoader() = network.installImageLoader()

    /**
     * Everything the watch screen needs, over [repositories] and the client they belong to.
     *
     * Built here rather than in the screen for the same reason the repositories are: the player's progress
     * writes and up-next rows have to share the one client and the one feed cache with the home rows.
     *
     * @param playerSettings the player's SponsorBlock and ladder preferences. Nothing loads the server's
     *   `/settings` payload yet, so the default is the app's own defaults; the ticket that adds them swaps the
     *   lambda here and no screen changes.
     */
    fun watchDeps(
        repositories: AppRepositories,
        playerSettings: () -> PlayerSettings = { PlayerSettings() },
    ): WatchDeps = WatchDeps(
        http = repositories.http,
        config = repositories.config,
        video = repositories.video,
        feed = repositories.feed,
        history = repositories.history,
        deviceClass = deviceClass,
        playerSettings = playerSettings,
        // "Save to playlist": `POST /api/candidates`, the endpoint the web's add-to-playlist dialog posts
        // (`api.ts` `addCandidate`). The chip is drawn because this is non-null — see `WatchDetailPanel`.
        addToPlaylist = { videoId, categoryId -> repositories.feed.addCandidate(videoId, categoryId) },
    )

    /**
     * One settings snapshot applied to the process: canonical address, persisted migration, client, repositories.
     *
     * `settings.setServer` is called only when the migration changed something, so this is not a DataStore write
     * per launch, and the write it does make re-enters here once with nothing left to change.
     */
    private suspend fun wire(value: Settings) {
        val setting = serverSettingOf(value.server, value.httpAllowed)
        // `MainActivity.java:130`: the migrated address is written back, so the next launch reads the canonical
        // one. Only a real difference is written — this re-enters here once with nothing left to change.
        setting.stored?.let { migrated -> settings.setServer(migrated) }
        // The profile the client stamps as `X-Profile-Id`: the WebView's `wc_profile_<account>` cookie, with the
        // DataStore value as the fallback, bound to the origin this client is about to be built for.
        val client = network.install(
            context,
            setting.origin,
            activeProfile.bind(setting.origin, value.activeProfileId),
        )
        val config = network.config()
        _server.value = setting.origin
        val current = _repositories.value
        if (client == null || config == null) {
            _repositories.value = null
            return
        }
        if (current == null || current.http !== client) _repositories.value = AppRepositories(client, config)
    }
}
