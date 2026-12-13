package org.watchcraft.android.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import org.watchcraft.android.BuildConfig
import org.watchcraft.android.ServerAddress
import org.watchcraft.android.WatcherMessaging
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.ui.menu.HubMenuActions
import org.watchcraft.android.ui.menu.HubMenuOverlay
import org.watchcraft.android.ui.menu.rememberHubMenuController
import org.watchcraft.android.ui.menu.rememberHubNavigator
import org.watchcraft.android.ui.nav.HubContent
import org.watchcraft.android.ui.nav.HubShell
import org.watchcraft.android.ui.nav.Route
import org.watchcraft.android.ui.nav.WatcherUpdates
import org.watchcraft.android.ui.nav.WebActions
import org.watchcraft.android.ui.nav.WebRouteMapper
import org.watchcraft.android.ui.nav.WebSurface
import org.watchcraft.android.ui.nav.canonicalServer
import org.watchcraft.android.ui.nav.startRoute
import org.watchcraft.android.ui.theme.HubTheme
import org.watchcraft.android.ui.web.NativeRouteGate
import org.watchcraft.android.ui.web.SetupScreen
import org.watchcraft.android.ui.web.WebFallbackHandle
import org.watchcraft.android.ui.web.WebFallbackScreen
import org.watchcraft.android.data.WebViewProfileHint
import kotlinx.coroutines.launch

/**
 * The native shell's activity — Compose, `HubShell`, and the device-level jobs the WebView shell also did:
 * read the saved settings before choosing a first screen, route a Watcher notification, decide what Back
 * means at the root, and keep the window edge-to-edge.
 *
 * **This is the app's entry point.** The LAUNCHER, LEANBACK_LAUNCHER and HOME intent filters live on this
 * activity in `AndroidManifest.xml`, and the Java WebView shell that carried them before is deleted — it is no
 * longer a component of this APK, so `adb shell am start -n org.watchcraft.android/.MainActivity` now fails
 * instead of opening an older UI next to this one. Everything the shipped app does starts here: on a phone from
 * the app drawer, on a television from the apps row, and on a set that made The Hub its home screen, as the
 * `CATEGORY_HOME` launch [`isHomeApp`] watches for.
 *
 * ### What it wires
 *
 * - **Settings before routing**: a DataStore flow plus the one-time legacy import (`AppContainer.settingsReady`).
 *   DataStore's first emission is the *empty* file, so routing on it alone is what showed setup for a frame on a
 *   device that has had a server for a year.
 * - **The container's network and repositories.** `AppContainer.wiring` follows the settings; this activity only
 *   collects `container.server` and `container.repositories`, waits for them once when a server is saved, and
 *   hands the result to the shell as [HubContent] — the home screen's two repositories, the profile, and the watch
 *   screen's `WatchDeps`.
 * - **Who is watching.** The screens are built on `container.activeProfile`: this activity feeds them the display
 *   key (`profileKey`, so a profile switched in the page reshapes the home instead of leaving it cached under the
 *   old key), hands the page's reader its WebView, and installs the app's one `401` listener
 *   ([ApiResult.onUnauthorized]), which marks that session gone. The shell's `HubAuthGate` turns "session gone"
 *   and "open mode with no known profile" into the page's own login/picker, which is what the web renders on `/`
 *   for a viewer who cannot be served.
 * - **The menus (N-11).** One `HubMenuController` and one `HubNavigator` per shell: the navigator is passed to
 *   `HubShell`, which binds it to its own `NavHostController`, and this activity reads `navigator.location` back
 *   for the sheets. The header's "More" opens *page options*, the last tab's opens *Your Hub*, and the "/" slot
 *   opens *Watch* — three different sheets, as in the Java shell.
 * - **The updater.** One `Updater` on `container.appScope`, so a download survives this activity going away:
 *   `silent = true` for the launch check the page asks for, `silent = false` for the menu's row.
 * - **One WebView handle.** The same `WebFallbackHandle` is given to the page layer and to the sheets, which is
 *   what makes `Refresh`, `Share this page` and `Open in browser` reach the WebView v0.1.29's sheets talked to.
 * - **The Watcher.** `WatcherMessaging` posts a notification whose intent opens `/watcher#watch-updates`, but only
 *   for a notification from our own server (`opensWatcher`). A cold launch makes that the start route;
 *   `onNewIntent` pushes it on top of whatever is open.
 * - **Back.** The shell's `BackHandler` decides and calls [finish]; while settings are still loading there is no
 *   shell, so Back does what the platform does with a single activity.
 * - **The window and the theme.** `enableEdgeToEdge` plus `WindowInsets.safeDrawing` inside the shell replace the
 *   Java's `setOnApplyWindowInsetsListener` and cover the IME the same way; the whole composition sits inside
 *   `HubTheme`, because every Hub screen reads its colours from there and `ui/theme` provides no defaults.
 * - **Configuration changes** are declared in the manifest exactly as the Java activity declares them (plus `screenLayout` for
 *   picture-in-picture), so a rotation does not recreate this activity — and, once the WebView lives here, does
 *   not reload a page. The device class is a process-level value (`AppContainer.deviceClass`).
 */
class MainActivity : ComponentActivity() {

    private val app: HubApp get() = application as HubApp

    /** Watcher notifications that arrived while this activity is alive; each one opens [WatcherUpdates]. */
    private var watcherClicks by mutableIntStateOf(0)

    /** Whether this *cold* launch is a Watcher notification. The origin check waits for the settings. */
    private var openedByWatcher = false

    /**
     * Whether this launch came from the HOME intent filter, read once from the launch intent.
     *
     * A Watcher notification arrives as `onNewIntent`, and its intent carries no `CATEGORY_HOME` — reading the
     * *current* intent would silently turn a television's home app into an ordinary app whose Back closes it
     * (`isHomeApp`, `MainActivity.java:936`).
     */
    private var homeApp = false

    /**
     * The last settings the shell got, so `onNewIntent` can check a notification's server without reading DataStore
     * from a callback. Settings only ever arrive from the composition, so this is not a cache.
     */
    private var seen: Settings? = null

    /**
     * The self-updater, on the container's scope: the download and the install prompt have to survive this activity
     * going away, which is what v0.1.29's own executor did *not* (`Updater`'s note on `scope`).
     */
    private val updater: Updater by lazy { Updater.create(this, app.container.appScope) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app's one `401` listener (`net/ApiResult.kt` records every session-scoped `401` through it). The
        // object it feeds is the session the screens are already built on: `ActiveProfile` answers "who is
        // watching" and, once told the session is gone, is what makes `ui/nav`'s gate open the web's `/welcome`.
        // Installed here rather than in `HubApp` because this is where the container is first in hand and because
        // only the shell reacts to it; a recreated activity sets the same lambda again.
        ApiResult.onUnauthorized(app.container.activeProfile::markUnauthorized)
        enableEdgeToEdge()
        // A restored activity keeps its own state: a notification that opened it is already in `start`.
        openedByWatcher = savedInstanceState == null && intent?.action == WatcherMessaging.OPEN
        homeApp = intent?.hasCategory(Intent.CATEGORY_HOME) == true
        val launchIntent = intent

        setContent {
            val container = app.container
            // Every Hub screen reads its colours, type scale and focus look from the theme, and `ui/theme` errors
            // rather than falling back — so the shell is inside `HubTheme` from its first line.
            HubTheme(deviceClass = container.deviceClass.toHubDeviceClass()) {
                HubActivityContent(
                    container = container,
                    updater = updater,
                    watcherClicks = watcherClicks,
                    openedByWatcher = openedByWatcher,
                    launchIntent = launchIntent,
                    isHomeApp = homeApp,
                    onSettingsSeen = { value -> seen = value },
                    onFinish = { finish() },
                )
            }
        }
    }

    /**
     * `onNewIntent` (`MainActivity.java:418`): a Watcher notification that arrives while the app is open pushes the
     * updates page. One from a *different* server is ignored, as the Java ignored it — the saved server can have
     * changed since the notification was posted.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val settings = seen
        if (settings != null && opensWatcher(intent, settings)) watcherClicks++
    }

    override fun onResume() {
        super.onResume()
        // `MainActivity.onResume`: a watched device reconnects on every return to the foreground.
        WatcherMessaging.start(this)
    }
}

/**
 * The shell, once the container has something to draw it with: settings, the canonical origin and the
 * repositories.
 *
 * Split out of [MainActivity.onCreate] so the two waits read as one condition instead of nested returns inside a
 * composition — and so the theme wraps the whole thing.
 */
@Composable
private fun HubActivityContent(
    container: AppContainer,
    updater: Updater,
    watcherClicks: Int,
    openedByWatcher: Boolean,
    launchIntent: Intent?,
    isHomeApp: Boolean,
    onSettingsSeen: (Settings) -> Unit,
    onFinish: () -> Unit,
) {
    val settings = rememberShellSettings(container)
    val wiredServer by container.server.collectAsState()
    val repositories by container.repositories.collectAsState()

    val known = settings
    val wired = repositories
    // Two waits, both a spinner rather than a screen: the settings (the legacy import plus the first DataStore
    // emission), and — for a device that has a server saved — the container's wiring, which is what the client and
    // the repositories are built from. A device with no server never waits for the second.
    if (known == null || (canonicalServer(known) != null && wired == null)) {
        ShellLoading()
        return
    }

    // The container's wiring is what the client was built for; before it has run, the shell derives the same value
    // with the same rule, so the page never loads a different origin from the API's.
    val server = wiredServer ?: remember(known) { canonicalServer(known).orEmpty() }
    SideEffect { onSettingsSeen(known) }

    val context = LocalContext.current
    val scope = container.appScope

    // The menus and the page layer. One controller and one navigator per shell, one WebView handle for both the page
    // and the sheets' Share / Open in browser / Refresh.
    val menus = rememberHubMenuController()
    val navigator = rememberHubNavigator()
    val handle = remember { WebFallbackHandle() }

    // Open mode has no profile cookie, so the page's own bt.profile is the answer; attached before the page
    // exists on purpose, because the reader looks the WebView up on each read. Detached by identity: a dispose
    // from a composition that has already been replaced must not clear the reader the new one installed.
    DisposableEffect(handle) {
        val installed = container.activeProfile.attach(WebViewProfileHint { handle.webView() })
        onDispose { container.activeProfile.detach(installed) }
    }
    val surface = rememberWebSurface(server = server, nativeScreens = known.nativeScreens, handle = handle)

    // What the native destinations read: the container's repositories, the profile the feed is shaped for, and the
    // player's dependencies. Rebuilt when the client or the profile changes, and never held across a server change.
    //
    // The screens are keyed on `profileKey`, never on the header value: `activeProfileId` is deliberately `null` in
    // accounts mode (the server resolves the profile itself), while the home view model and the feed cache still
    // need to know *whose* rows these are. `profileKey` is that answer — the page's choice in open mode,
    // `wc_profile_<active account>` in accounts mode — and it is display-only, never stamped on a request.
    // Collecting it is what rebuilds `HubContent`, and with it the home view model, after a switch in the page.
    val profileId by container.activeProfile.profileKey.collectAsState()
    val content = remember(wired, profileId) {
        wired?.let { live ->
            HubContent(
                feed = live.feed,
                history = live.history,
                baseUrl = live.http.baseUrl.toString(),
                profileId = profileId,
                watchDeps = container.watchDeps(live),
            )
        }
    }

    val menuActions = remember(navigator, handle) {
        HubMenuActions(
            navigate = navigator::open,
            refresh = handle::reload,
            changeServer = navigator::openSetup,
            checkForUpdates = { updater.checkForUpdate(silent = false) },
            // One settings write each, on the container's scope: a sheet dismisses itself before this runs, so the
            // write outliving the composition is the point.
            setNativeScreens = { enabled -> scope.launch { container.settings.setNativeScreens(enabled) } },
            setNavSlots = { slots -> scope.launch { container.settings.setNavSlots(slots) } },
            setLanding = { path -> scope.launch { container.settings.setLanding(path) } },
            toast = { message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() },
        )
    }

    // The start route is chosen once for this launch and never again: the `NavHost` holds it as its start
    // destination, and a settings write, a recomposition or a rotation must not move the first screen out from under
    // the viewer. The kill switch decides its shape.
    val start: Route = remember {
        if (openedByWatcher && opensWatcher(launchIntent, known)) {
            WatcherUpdates
        } else {
            startRoute(known, known.nativeScreens)
        }
    }
    HubShell(
        settings = known,
        // The page's own origin, the value `rememberWebSurface` above was built with: the Watcher gate asks
        // *this* string (same origin, https) and the pairing validates and saves against it, so it must not be
        // derived a second time inside the shell.
        server = server,
        // The session the shell's auth gate watches: the same object the HTTP client stamps as `X-Profile-Id` and
        // that `ApiResult`'s `401` listener above marks, so the screens and the requests cannot disagree about who
        // is watching.
        activeProfile = container.activeProfile,
        start = start,
        deviceClass = HubTheme.deviceClass,
        nativeScreens = known.nativeScreens,
        watcherClicks = watcherClicks,
        isHomeApp = isHomeApp,
        onFinish = onFinish,
        web = surface,
        onOpenMenu = menus::openYourHub,
        onOpenPageOptions = menus::openPageOptions,
        onOpenWatch = menus::openWatch,
        onLaunchUpdateCheck = { updater.checkForUpdate(silent = true) },
        navigator = navigator,
        content = content,
    )
    HubMenuOverlay(
        controller = menus,
        settings = known,
        server = server,
        versionName = BuildConfig.VERSION_NAME,
        location = navigator.location,
        actions = menuActions,
        pageUrl = handle::pageUrl,
    )
}

/**
 * The shell's settings, or `null` until they are worth routing on.
 *
 * Two things have to have happened: the one-time import of the WebView shell's `connection` preferences
 * (`AppContainer.settingsReady`), and a first emission from DataStore. Waiting for the import is the review's fix —
 * see the class comment.
 */
@Composable
private fun rememberShellSettings(container: AppContainer): Settings? {
    val settings by container.settings.settings.collectAsState(initial = null)
    var imported by remember { mutableStateOf(container.settingsReady.isCompleted) }
    LaunchedEffect(container) {
        container.settingsReady.join()
        imported = true
    }
    return if (imported) settings else null
}

/** Themed, and nothing else: the shell is about to replace it, so it must not look like a screen. */
@Composable
private fun ShellLoading() {
    Box(
        modifier = Modifier.fillMaxSize().background(HubTheme.colors.background),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(color = HubTheme.colors.accent)
    }
}

/** `app/DeviceClass` is this app's detection; `HubTheme` keeps its own copy so `ui/theme` stays standalone. */
private fun DeviceClass.toHubDeviceClass(): org.watchcraft.android.ui.theme.HubDeviceClass = when (this) {
    DeviceClass.TV -> org.watchcraft.android.ui.theme.HubDeviceClass.TV
    DeviceClass.TABLET -> org.watchcraft.android.ui.theme.HubDeviceClass.TABLET
    DeviceClass.PHONE -> org.watchcraft.android.ui.theme.HubDeviceClass.PHONE
}

/** `opensWatcher` (`MainActivity.java:413`): our own action, posted by our own server. */
private fun opensWatcher(intent: Intent?, settings: Settings): Boolean {
    if (intent?.action != WatcherMessaging.OPEN) return false
    val server = canonicalServer(settings) ?: return false
    return ServerAddress.sameOrigin(server, intent.getStringExtra(WatcherMessaging.EXTRA_SERVER))
}

/**
 * The page layer, over `ui/web`: the WebView fallback, its in-place navigation and the server address screen.
 *
 * One object, so `ui/nav` can hold the page as a [WebSurface] without importing `ui/web`, and so the wiring of the
 * page's callbacks lives in exactly one place. The callbacks themselves are the shell's — they arrive with every
 * page as [WebActions] — while the `WebFallbackHandle` is the shell's, because it is the same WebView for every Web
 * route (the Java created one too) and the sheets' `Refresh`, `Share this page` and `Open in browser` have to reach
 * it.
 *
 * @param server the canonical saved origin (`https://hub.example`), or `""` before one is saved.
 * @param nativeScreens the "Native screens" kill switch, handed to the page so it stops intercepting links when the
 *   user has opted out.
 * @param handle the one handle the activity remembered; `WebFallbackScreen` binds it to the retained page.
 */
@Composable
private fun rememberWebSurface(
    server: String,
    nativeScreens: Boolean,
    handle: WebFallbackHandle,
): WebSurface = remember(server, nativeScreens, handle) {
    object : WebSurface {

        @Composable
        override fun Page(path: String, modifier: Modifier, actions: WebActions) {
            WebFallbackScreen(
                server = server,
                path = path,
                modifier = modifier,
                nativeScreens = nativeScreens,
                // `isNative` answers "does this build draw it"; the page then leaves the WebView for it.
                gate = NativeRouteGate { candidate -> WebRouteMapper.isNative(candidate) },
                onLocationChanged = { reported -> actions.onLocationChanged(reported.location) },
                onNativeRoute = { nativePath, url -> actions.onNativeRoute(nativePath, url) },
                onChangeServer = actions.onChangeServer,
                onWatcherLink = { action, url -> actions.onWatcherLink(action, url) },
                onLaunchUpdateCheck = actions.onLaunchUpdateCheck,
                handle = handle,
            )
        }

        override fun open(path: String) {
            handle.open(path)
        }

        @Composable
        override fun Setup(onConfigured: () -> Unit, onBackToHub: () -> Unit) {
            SetupScreen(
                onConfigured = { onConfigured() },
                onBackToHub = onBackToHub,
            )
        }
    }
}
