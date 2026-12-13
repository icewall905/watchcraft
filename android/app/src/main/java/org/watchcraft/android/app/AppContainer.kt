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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
 * [activeProfile] answers it, in the two shapes the server has: in accounts mode no header is sent at all (the
 * server resolves the same `wc_active` and `wc_profile_` cookies the page wrote, `backend/bt/access.py:58-66`); in
 * open mode `X-Profile-Id` is the profile the page stores in `localStorage['bt.profile']`, read through the
 * retained WebView (`data/PageProfileHint.kt`) and remembered here in [Settings.activeProfileId] so the next
 * launch does not need the page to answer before it can draw a feed.
 *
 * [wire] binds it to each settings snapshot and hands the same object to [AppNetwork.install], whose interceptor
 * reads its in-memory answer. The page's reader is attached by the shell (`ActiveProfile.attach`), because the
 * WebView outlives this container's reach — see [rememberPageProfile] for the remembering half.
 *
 * The same object carries the *display* key (`ActiveProfile.profileKey`) that the activity collects for
 * `HubContent`: which profile the screens belong to — a different question from which header to send, and one that
 * must never be stamped on a request.
 *
 * Constructing the container does no disk work: DataStore opens its file on the first read inside
 * [appScope], and the legacy preferences are opened inside [settingsReady].
 */
class AppContainer(context: Context) {
    /** Application context: a container must never hold an Activity. */
    val context: Context = context.applicationContext

    /** Lives as long as the process: cache warmers, migrations, progress beacons. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settings = SettingsStore(context.settingsDataStore)

    /**
     * The layout this device gets: detection, unless the viewer forced a mode in the System sheet.
     *
     * A flow rather than a startup value because the override is the escape from a wrong detection, so it has to
     * take effect when it is chosen, not at the next launch. It starts on plain detection and corrects itself
     * on the first settings emission, which the shell waits for before drawing anything.
     */
    val deviceClass: StateFlow<DeviceClass> = settings.settings
        .map { saved -> detectDeviceClass(context, saved.deviceMode) }
        .distinctUntilChanged()
        .stateIn(appScope, SharingStarted.Eagerly, detectDeviceClass(context))

    /**
     * Who is watching: no header in accounts mode (the server resolves it), the page's own `localStorage` choice in
     * open mode, with [Settings.activeProfileId] as the value this device remembered from the last time the page
     * answered. One instance for the process, because two would disagree the moment the page switches a profile —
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
     * Remembers the profile the page has chosen, in open mode, so a launch that has no page to ask yet still
     * draws the right feed: [ActiveProfile.pageProfile] emits when a refresh reads `localStorage['bt.profile']`
     * through the WebView, and this writes it to [Settings.activeProfileId] — the key that also fed the header
     * before this existed.
     *
     * Only a value the page actually gave is written, and only when it is new: the store's own emission re-enters
     * [wire] once with nothing left to change. In accounts mode `pageProfile` is always `null`, so nothing is
     * written at all.
     */
    private val rememberPageProfile: Job = appScope.launch {
        settingsReady.join()
        activeProfile.pageProfile.collect { chosen ->
            if (chosen != null && chosen != settings.current().activeProfileId) settings.setActiveProfile(chosen)
        }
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
        deviceClass = deviceClass.value,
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
        // Who is watching, bound to the origin this client is about to be built for: the page's choice in open
        // mode, nothing at all in accounts mode (the server reads those cookies itself), and the remembered value
        // while the page has not answered yet.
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
