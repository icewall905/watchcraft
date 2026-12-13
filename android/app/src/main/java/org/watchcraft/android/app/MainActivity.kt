package org.watchcraft.android.app

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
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
import androidx.compose.runtime.key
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
import org.watchcraft.android.player.MediaSourceFactory
import org.watchcraft.android.player.PlaybackWarmer
import org.watchcraft.android.ui.menu.HubMenuActions
import org.watchcraft.android.ui.menu.HubMenuOverlay
import org.watchcraft.android.ui.menu.MenuText
import org.watchcraft.android.ui.menu.openAndroidSettings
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
 *   not reload a page. The device class is `AppContainer.deviceClass`, a flow that follows the System sheet's device mode.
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

    /**
     * How many times the System sheet has been asked for since launch, by the Menu key or a held Back. The shell
     * opens the sheet on each increment, the way [watcherClicks] opens the Watcher page — state the composition
     * observes, so a key handled here reaches a sheet drawn there without either owning the other.
     */
    private var systemRequests by mutableIntStateOf(0)

    /** Whether the shell is composed, so there is a sheet to open; before that a hold goes straight to Settings. */
    private var shellReady = false

    private val backHold = BackHold()
    private val handler = Handler(Looper.getMainLooper())
    private val backHoldCheck = Runnable { if (backHold.poll(SystemClock.uptimeMillis())) holdReached() }

    /**
     * The remote-only way into Android's settings, ahead of every screen.
     *
     * `dispatchKeyEvent` is the first thing a key reaches, before the WebView, the player's key map or any
     * Compose handler, so these two gestures work wherever focus is. Both leave ordinary keys alone:
     *
     * - **Menu** opens the System sheet on its down and swallows the rest of the press. (A Google TV remote has
     *   no Menu key; other remotes and `adb shell input keyevent 82` do.)
     * - **Back** (API 32 and older; from 33 the platform hands Back to the callback dispatcher, from 34 to [BackHoldCallback], and it never
     *   arrives here) is never consumed by a short press — its down and up flow to the page, the player or Compose
     *   exactly as before. The hold is only timed here, by a timer and by any auto-repeat. At
     *   [BackHold.THRESHOLD_MS] a toast says "release", from then on the repeats are swallowed, and the *release*
     *   opens the sheet and is swallowed too. Opening on the release rather than at the 2 s mark is deliberate:
     *   the sheet is a `Dialog` window, and a key-up that arrives after it appeared would be delivered to the
     *   dialog as a Back press and close it at once.
     *
     * A Compose `Dialog` is its own window and gets keys directly, so the gesture is not heard while another sheet
     * is open; each sheet has Done and the rail has System, so that is a smaller problem than the alternative of
     * stealing Back from the player.
     *
     * Lint's two objections are suppressed on purpose: `ComponentActivity.dispatchKeyEvent` is `@RestrictedApi`
     * only to discourage overriding it, and there is no other hook that runs ahead of a focused WebView; and the
     * Back check is about the back *gesture* migrating to callbacks — this does not consume a short press, so the
     * shell's `BackHandler` and the predictive-back callbacks still see every ordinary Back.
     */
    @SuppressLint("RestrictedApi", "GestureBackNavigation")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        when (event.keyCode) {
            // The screen gets Menu first (home opens Your Hub with it); only a Menu nobody wanted opens System.
            KeyEvent.KEYCODE_MENU -> {
                if (super.dispatchKeyEvent(event)) return true
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) openSystem()
                return true
            }

            KeyEvent.KEYCODE_BACK -> when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                    // A new press, whatever state a lost key-up left behind.
                    handler.removeCallbacks(backHoldCheck)
                    backHold.cancel()
                    backHold.down(event.eventTime)
                    handler.postDelayed(backHoldCheck, BackHold.THRESHOLD_MS)
                } else if (backHold.swallowing) {
                    return true
                } else if (backHold.poll(event.eventTime)) {
                    holdReached()
                    return true
                }

                KeyEvent.ACTION_UP -> {
                    handler.removeCallbacks(backHoldCheck)
                    if (backHold.up()) {
                        openSystem()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** Two seconds of Back: tell the viewer the release will open the sheet. */
    private fun holdReached() {
        Toast.makeText(this, MenuText.SYSTEM_RELEASE_TO_OPEN, Toast.LENGTH_SHORT).show()
    }

    /** The sheet when the shell is up; Android's settings straight away when it is not (still loading). */
    private fun openSystem() {
        if (shellReady) {
            systemRequests++
        } else {
            openAndroidSettings(this) { message -> Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
        }
    }

    /**
     * Back on Android 14+, where it never reaches [dispatchKeyEvent].
     *
     * With `enableOnBackInvokedCallback` on (kept on: turning it off would hand Back to Compose's focus system as
     * a key, which can spend it on leaving a focus group instead of going back), the platform routes the Back key
     * to the top `OnBackInvokedCallback`: `onBackStarted` on the key's down, `onBackInvoked` on its up,
     * `onBackCancelled` if the press is cancelled. This callback sits above `androidx.activity`'s (overlay
     * priority), times the hold with the same [BackHold], and hands every short press to
     * [onBackPressedDispatcher] — so `BackHandler`s, the web view's callback and the default finish behave
     * exactly as they did when the platform called them directly.
     */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private inner class BackHoldCallback : OnBackAnimationCallback {
        override fun onBackStarted(backEvent: BackEvent) {
            Log.d(BACK_TAG, "onBackStarted")
            handler.removeCallbacks(backHoldCheck)
            backHold.cancel()
            backHold.down(SystemClock.uptimeMillis())
            handler.postDelayed(backHoldCheck, BackHold.THRESHOLD_MS)
        }

        override fun onBackProgressed(backEvent: BackEvent) = Unit

        override fun onBackCancelled() {
            handler.removeCallbacks(backHoldCheck)
            backHold.cancel()
        }

        override fun onBackInvoked() {
            Log.d(BACK_TAG, "onBackInvoked held=${backHold.swallowing}")
            handler.removeCallbacks(backHoldCheck)
            if (backHold.up()) openSystem() else onBackPressedDispatcher.onBackPressed()
        }
    }

    /** A system panel or dialog took the keys mid-hold: its key-up will never arrive here. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            handler.removeCallbacks(backHoldCheck)
            backHold.cancel()
        }
    }

    override fun onPause() {
        handler.removeCallbacks(backHoldCheck)
        backHold.cancel()
        super.onPause()
    }

    private fun setShellReady(ready: Boolean) {
        shellReady = ready
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_OVERLAY,
                BackHoldCallback(),
            )
        }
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
            val deviceClass by container.deviceClass.collectAsState()
            // Choosing another device mode in the System sheet changes this, and the layout (rail or bottom bar,
            // type scale) is chosen from it once, here. Keyed so the whole shell is built again under the new
            // class instead of half of it holding the old one; that is as heavy as a restart and as rare.
            key(deviceClass) {
            // Every Hub screen reads its colours, type scale and focus look from the theme, and `ui/theme` errors
            // rather than falling back — so the shell is inside `HubTheme` from its first line.
            HubTheme(deviceClass = deviceClass.toHubDeviceClass()) {
                HubActivityContent(
                    container = container,
                    updater = updater,
                    watcherClicks = watcherClicks,
                    systemRequests = systemRequests,
                    onShellReady = ::setShellReady,
                    onSystemHandled = { systemRequests = 0 },
                    openedByWatcher = openedByWatcher,
                    launchIntent = launchIntent,
                    isHomeApp = homeApp,
                    onSettingsSeen = { value -> seen = value },
                    onFinish = { finish() },
                )
            }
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
    systemRequests: Int,
    onShellReady: (Boolean) -> Unit,
    onSystemHandled: () -> Unit,
    openedByWatcher: Boolean,
    launchIntent: Intent?,
    isHomeApp: Boolean,
    onSettingsSeen: (Settings) -> Unit,
    onFinish: () -> Unit,
) {
    val settings = rememberShellSettings(container)
    val wiredServer by container.server.collectAsState()
    val repositories by container.repositories.collectAsState()

    // A held Back or the Menu key can only open the sheet while the shell below is composed; until then the
    // activity sends it to Android's settings instead.
    DisposableEffect(Unit) { onDispose { onShellReady(false) } }

    val known = settings
    val wired = repositories
    // Two waits, both a spinner rather than a screen: the settings (the legacy import plus the first DataStore
    // emission), and — for a device that has a server saved — the container's wiring, which is what the client and
    // the repositories are built from. A device with no server never waits for the second.
    if (known == null || (canonicalServer(known) != null && wired == null)) {
        SideEffect { onShellReady(false) }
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
    SideEffect { onShellReady(true) }
    LaunchedEffect(systemRequests) {
        // One-shot: a rebuilt shell (device mode change, back from loading) must not reopen a sheet already shown.
        if (systemRequests > 0) {
            menus.openSystem()
            onSystemHandled()
        }
    }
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
    // The home screen's prefetch (hero, then the first card of each row) asks this to build those manifests on the
    // server ahead of a press: a cold `/manifest.mpd` extracts and probes the streams, which was most of a TV's
    // multi-second start. One per wiring, on the app scope, so it outlives the home screen's own view model.
    val warmer = remember(wired) {
        wired?.let { live ->
            PlaybackWarmer.forClient(
                client = live.http.client,
                sources = MediaSourceFactory(live.http.baseUrl, container.deviceClass.value),
                scope = scope,
            )
        }
    }
    DisposableEffect(warmer) { onDispose { warmer?.release() } }
    val content = remember(wired, profileId) {
        wired?.let { live ->
            HubContent(
                feed = live.feed,
                history = live.history,
                baseUrl = live.http.baseUrl.toString(),
                profileId = profileId,
                watchDeps = container.watchDeps(live),
                jellyfin = live.jellyfin,
                warmVideo = { id, force ->
                    Log.d("HubPlay", "warm $id force=$force")
                    warmer?.warm(id, force)
                },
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
            setDeviceMode = { mode -> scope.launch { container.settings.setDeviceMode(mode) } },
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
        onOpenSystem = menus::openSystem,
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
                onNativePlayer = { nativePath, url -> actions.onNativePlayer(nativePath, url) },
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

/** `adb logcat -s HubBack` shows whether the platform reports the Back key's down, which the hold needs. */
private const val BACK_TAG = "HubBack"
