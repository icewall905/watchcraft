package org.watchcraft.android.ui.nav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import org.watchcraft.android.Feature
import org.watchcraft.android.R
import org.watchcraft.android.app.Settings
import org.watchcraft.android.data.ActiveProfile
import org.watchcraft.android.ui.menu.HubNavigator
import org.watchcraft.android.ui.menu.WatcherPairingDialog
import org.watchcraft.android.ui.menu.rememberHubNavigator
import org.watchcraft.android.ui.menu.rememberWatcherPairing
import org.watchcraft.android.ui.theme.HubDeviceClass
import org.watchcraft.android.ui.theme.HubTheme

/**
 * The Watcher's update page: the notification has to land on the updates tab of a web screen
 * (`MainActivity.WATCHER_UPDATES`, `MainActivity.java:80`), fragment and all.
 */
internal val WatcherUpdates = Route.Web("/watcher#watch-updates")

/**
 * The Compose shell around every screen: header, navigation, the `NavHost`, insets and Back.
 *
 * This is the part of `MainActivity.java` that is not the WebView — the header with the page title
 * (`MainActivity.java:256-262`), the bottom bar (a rail on TV), the window insets the Java applied to its root
 * view (`MainActivity.java:113`), and `goBack()`/`historyBack()` (`MainActivity.java:922-935`).
 *
 * Back, in order: the page gets it first. `ui/web` registers its own `OnBackPressedCallback` after this shell's
 * `BackHandler` does, and the dispatcher asks the last added callback first, so a page with history goes back
 * in history; when the page has nothing left it disables itself and re-dispatches, and *this* handler pops the
 * route (`BackOrderTest` pins that ordering). After that: the landing page, then finish unless this is the home
 * app.
 *
 * The screens sit inside [HubAuthGate]: 0.2.0 signs in and picks a profile in the page, so "who is watching" is a
 * cookie, and a device without one belongs on `/welcome` rather than on a home feed with no rows. The gate never
 * hides the address screen, the pages, or Back — the header, rail and bars stay put while it hands over.
 *
 * @param settings what this device remembered: the nav slots and the start page.
 * @param server the origin the page is on — the *same* string `ui/web` was handed (`app/MainActivity`'s
 *   `server`), never a second derivation of it. The Watcher gate asks that string questions (`sameOrigin`,
 *   `startsWith("https://")`) and the pairing validates and saves against it, so two values would let a link
 *   clicked on one origin be paired to another; the Java had exactly one `server` field for this reason.
 * @param activeProfile who is watching, from the same container the HTTP client stamps `X-Profile-Id` with. The
 *   screens are drawn inside [HubAuthGate]: it re-reads that profile's cookies whenever a native route gains
 *   focus (a profile picked in the page shows up here on the next navigation, no restart) and, when the WebView
 *   has no profile for this device or a call came back `401`, it sends the viewer to [AuthGate.Welcome] — the
 *   web's sign-in and profile picker — instead of drawing a screen there is nobody for.
 * @param start the first route of this launch, computed once by the activity ([startRoute], or [WatcherUpdates]
 *   when a notification opened the app).
 * @param nativeScreens the "Native screens" kill switch. Off means every destination is the page — v0.1.29's
 *   WebView UI behind this shell's bar — as [routeFor] enforces in one place.
 * @param watcherClicks how many Watcher notifications have arrived *since* launch. Each one pushes
 *   [WatcherUpdates], the same navigation `onNewIntent` performs in the Java shell.
 * @param isHomeApp whether this launch came from the HOME intent filter. Used only by Back: a device whose home
 *   screen *is* The Hub must not close when Back is pressed at the start page, because the system would only
 *   restart the app.
 * @param onFinish what Back does at the root when this is not the home app.
 * @param web the page layer; see [WebSurface].
 * @param onOpenMenu the last tab, "More", which opens *Your Hub*: every destination, then the app options
 *   (`MainActivity.showMenu`, `MainActivity.java:750`). `null` draws no such button rather than a dead one.
 * @param onOpenPageOptions the header's "More", which is a different sheet — the page's own actions
 *   (`pageOptions`, `MainActivity.java:235` and `:759`). Passing the same lambda as [onOpenMenu] would show the
 *   wrong menu, which is why the two are separate parameters.
 * @param onOpenWatch the slot that holds `/`: in the Java shell that tab opened the Watch sheet and never
 *   navigated (`buildBottomBar`'s `tab[2].equals("/") ? showTvMenu(v) : navigate(...)`,
 *   `MainActivity.java:274`), and its first row, The Screen, is how the viewer got home from it. `null` keeps
 *   today's behaviour, where the slot navigates to the home screen.
 * @param onOpenSystem the rail's last item, the System sheet. The activity also opens that sheet from the Menu key
 *   and a held Back; the rail item is the visible route for a viewer who has not been told about either.
 * @param onLaunchUpdateCheck the update check the page asks for once after a launch (`WebActions`), which the
 *   activity points at `app/Updater`.
 * @param navigator the menus' view of the shell: where the page is, and how to route a path. The shell binds it
 *   itself ([HubNavigator.bind]) because it owns the `NavHostController`; the activity passes the same instance
 *   to the sheets.
 * @param content the app's data for the native destinations, or `null` when there is none (a preview, a device
 *   with no server yet); see [HubContent]. The screens that need it draw their placeholder without it.
 */
@Composable
fun HubShell(
    settings: Settings,
    server: String,
    activeProfile: ActiveProfile,
    start: Route,
    deviceClass: HubDeviceClass,
    nativeScreens: Boolean,
    watcherClicks: Int,
    isHomeApp: Boolean,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
    web: WebSurface = PlaceholderWebSurface,
    onOpenMenu: (() -> Unit)? = null,
    onOpenPageOptions: (() -> Unit)? = null,
    onOpenWatch: (() -> Unit)? = null,
    onOpenSystem: (() -> Unit)? = null,
    onLaunchUpdateCheck: () -> Unit = {},
    navigator: HubNavigator = rememberHubNavigator(),
    content: HubContent? = null,
) {
    val navController = rememberNavController()
    val television = deviceClass == HubDeviceClass.TV
    val destinations = remember(settings.navSlots) { navDestinations(settings) }
    val landing = remember(settings, nativeScreens) { landingRoute(settings, nativeScreens) }
    val landingLocation = remember(landing) { locationOf(landing).ifEmpty { "/" } }

    // The Watcher pairing (`ui/menu/WatcherPairing.kt`): `pairWatcher`/`saveWatcher` plus the settings page's
    // enable/disable link. Its server is `server`, the page's own value, so the gate and the pairing cannot
    // disagree while "Change server" is in flight; the connection a viewer is confirming outlives a
    // recomposition here, as `pendingWatcher` did on the activity.
    val watcher = rememberWatcherPairing(server = server)

    val entry by navController.currentBackStackEntryAsState()
    val current = entry?.route()

    /**
     * Where the page says it is. While a Web route is showing, its own location — not the route's argument —
     * drives the header and the lit tab, because the page navigates inside itself (`updateLocation`). The route
     * argument goes stale the moment the user follows a link, and the Java's `currentPath` never did.
     */
    var pageLocation by remember(entry?.id) { mutableStateOf<String?>(null) }
    val location = if (current is Route.Web) {
        pageLocation ?: locationOf(current).ifEmpty { "/" }
    } else {
        locationOf(current).ifEmpty { "/" }
    }
    val selected = selectedSlot(location, destinations.map { it.path })

    /**
     * The player fills the window: no header, no rail, no bottom bar.
     *
     * The watch screen hides the system bars itself (`WatchWindowEffects`) and asks for the whole content area;
     * a header and a lit rail over a video is the thing that looks wrong at ten feet. Back is unaffected — it is
     * the screen's own `BackHandler` first, then this shell's (see the screen's key map).
     */
    val fullscreen = fillsWindow(current, location)

    /**
     * A navigation the shell initiates — a rail button, a bottom-bar slot, the bell.
     *
     * On a page, another page is opened *inside* the page (the Java's `navigate()`, an anchor click), so the
     * tab row behaves as it always has and Back keeps meaning the page's history first. From a native screen a
     * route is pushed instead. [routeFor] applies the kill switch either way.
     */
    fun open(path: String) {
        val route = routeFor(path, nativeScreens)
        if (route is Route.Web && current is Route.Web) web.open(route.path) else navController.openTab(route)
    }

    /**
     * A tab: the one place that decides between a sheet and a destination.
     *
     * The slot holding "/" opens the Watch sheet instead of navigating, because that is what the old shell's
     * first tab did ([onOpenWatch]); every other slot is [open]. The two bars are built from one destination list
     * ([HubDestination]), so they cannot disagree about which slot that is.
     */
    fun select(destination: HubDestination) {
        when {
            onOpenWatch != null && destination.path == "/" -> onOpenWatch()
            else -> open(destination.path)
        }
    }

    val actions = WebActions(
        onLocationChanged = { reported -> pageLocation = reported },
        // `shouldOverrideUrlLoading`: a link with a native screen replaces the page it was followed from. The
        // url's query is kept — `/watch/{id}?t=` is a resume position, not decoration.
        onNativeRoute = { path, url ->
            val query = url.substringAfter('?', "").substringBefore('#').takeIf { it.isNotEmpty() }
            navController.replaceCurrent(nativeRoute(path, query, nativeScreens))
        },
        onNativePlayer = { path, url ->
            val query = url.substringAfter('?', "").substringBefore('#').takeIf { it.isNotEmpty() }
            val route = nativeRoute(path, query, nativeScreens)
            if (route !is Route.Web) navController.push(route)
        },
        onChangeServer = { navController.push(Route.Setup) },
        // The Watcher settings page's link (`MainActivity.java:469-481`): the policy in `ui/web` has already
        // refused anything that was not a real click on that page over https at this origin, so this is only
        // the action plus the link's own `endpoint`/`since` — the Java's `pairWatcher(url)` and
        // `WatcherStore.disable(this)`.
        onWatcherLink = { action, url -> watcher.onLink(action, url) },
        // The launch check the page fires once: the activity points this at `app/Updater`.
        onLaunchUpdateCheck = onLaunchUpdateCheck,
    )

    // A notification that arrives while the app is open (`onNewIntent` in the Java shell). One that *opened* the
    // app is the start route instead, so it never shows up here.
    LaunchedEffect(watcherClicks) {
        if (watcherClicks > 0) navController.push(WatcherUpdates)
    }

    // The start route is fixed for the launch, so a switch flipped afterwards has to take effect here: with native
    // screens turned off, the screen the user is on becomes its page, immediately. Turned back on, nothing is
    // forced — the page they are reading stays until the next navigation, which is the less surprising direction.
    LaunchedEffect(nativeScreens) {
        if (!nativeScreens && current !is Route.Web && current != Route.Setup && current != null) {
            navController.resetTo(routeFor(location, nativeScreens = false))
        }
    }

    BackHandler {
        when {
            navController.previousBackStackEntry != null -> navController.popBackStack()
            location != landingLocation -> navController.resetTo(landing)
            !isHomeApp -> onFinish()
        }
    }

    // The menus asked the shell to be their navigator: they hold this object, the controller lives here. Bound in a
    // side effect and never during composition, because `location` is read by the activity's composition and a
    // write during composition would recompose this shell in a loop (see `HubNavigator`).
    SideEffect {
        navigator.bind(
            location = location,
            openPath = { path -> open(path) },
            openSetup = { navController.push(Route.Setup) },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(HubTheme.colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        if (!fullscreen) {
            HubHeader(
                title = Feature.titleFor(pathOf(location)),
                onOpenNotifications = { open("/alerts") },
                onOpenPageOptions = onOpenPageOptions,
            )
        }
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (television && !fullscreen) {
                HubNavRail(
                    destinations = destinations,
                    selected = selected,
                    onSelect = { select(it) },
                    onOpenMenu = onOpenMenu,
                    onOpenSystem = onOpenSystem,
                )
            }
            // `route = current` is `null` until the `NavHost` below has installed its graph and a start
            // destination, and the gate allows a `null` route — so the screens are composed (and the stack exists)
            // before the gate can ask for a navigation it would have no graph to make. That is what keeps a device
            // that opens straight onto a gated screen from being reset before it has a stack.
            HubAuthGate(
                activeProfile = activeProfile,
                route = current,
                onWelcome = { navController.resetTo(AuthGate.Welcome) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) {
                HubNavHost(
                    navController = navController,
                    start = start,
                    modifier = Modifier.fillMaxSize(),
                    web = web,
                    actions = actions,
                    onSetupConfigured = { navController.resetTo(landing) },
                    onSetupBackToHub = { if (!navController.popBackStack()) navController.resetTo(landing) },
                    content = content,
                    onWatchClosed = { navController.resetTo(landing) },
                )
            }
        }
        if (!television && !fullscreen) {
            HubBottomBar(
                destinations = destinations,
                selected = selected,
                onSelect = { select(it) },
                onOpenMenu = onOpenMenu,
            )
        }
    }

    // The Watcher pairing's confirm dialog (`MainActivity.pairWatcher`), drawn over the shell. It draws nothing
    // unless a settings page asked to pair this device, so it costs one nullable read per frame.
    WatcherPairingDialog(watcher)
}

/**
 * A tab: a rail button, a bottom-bar slot, the bell at the top of the shell.
 *
 * The destination becomes the top of the stack and everything above the start destination is dropped, so tapping
 * between tabs does not grow the history the Java never kept (`MainActivity.navigate` loaded the page in place).
 */
private fun NavHostController.openTab(route: Route) {
    navigate(Routes.destination(route)) {
        popUpTo(graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** A push on top of what is open: the Watcher page a notification asks for, the server address screen. */
private fun NavHostController.push(route: Route) {
    navigate(Routes.destination(route)) { launchSingleTop = true }
}

/** A link that has a native screen: the page it was followed from is replaced, not stacked under it. */
private fun NavHostController.replaceCurrent(route: Route) {
    val replacing = currentBackStackEntry?.id
    navigate(Routes.destination(route)) {
        if (replacing != null) popUpTo(replacing) { inclusive = true }
        launchSingleTop = true
    }
}

/**
 * The stack becomes exactly [route]: Back from there leaves the shell (or finishes), never walks a history the
 * old shell never kept.
 *
 * Three callers, one rule: Back at the root away from the start page (the Java re-navigated to the landing page,
 * `historyBack`, `MainActivity.java:931`), the address screen accepting a server (show the start page against
 * it), and the kill switch being flipped off while a native screen is showing.
 */
private fun NavHostController.resetTo(route: Route) {
    navigate(Routes.destination(route)) {
        popUpTo(graph.startDestinationId) { inclusive = true }
        launchSingleTop = true
    }
}

/**
 * The 52 dp bar of the Java shell: the badge, the page title (`Feature.titleFor`), the notification bell and
 * "More". It stays with the navigation layer rather than the page, and follows the page's own location as
 * `ui/web` reports it.
 */
@Composable
private fun HubHeader(
    title: String,
    onOpenNotifications: () -> Unit,
    onOpenPageOptions: (() -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(HeaderHeight).padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_badge),
            contentDescription = null,
            modifier = Modifier.size(30.dp),
        )
        Text(
            text = title,
            style = HubTheme.typography.titleMedium,
            color = HubTheme.colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 10.dp),
        )
        HeaderButton(icon = "bell", description = "Notifications", onClick = onOpenNotifications)
        if (onOpenPageOptions != null) {
            HeaderButton(icon = "more", description = "Page options", onClick = onOpenPageOptions)
        }
    }
}

@Composable
private fun HeaderButton(icon: String, description: String, onClick: () -> Unit) {
    val shape = HubTheme.shapes.pill
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .size(HeaderButtonSize)
            .clip(shape)
            .onFocusChanged { focused = it.isFocused }
            .hubFocusRing(focused, shape)
            .clickable(onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        LineGlyph(name = icon, tint = HubTheme.colors.text, size = 24.dp)
    }
}

private val HeaderHeight = 52.dp
private val HeaderButtonSize = 48.dp

/**
 * Whether [route] (at the page's own [location]) takes the whole window: the native player, and The Marquee's
 * web player (`/jellyfin/play/…`), which never asks the WebView for fullscreen and otherwise played inside the
 * header and the rail on a television.
 */
internal fun fillsWindow(route: Route?, location: String): Boolean =
    route is Route.Watch || route is Route.JellyfinPlay || location.startsWith(JELLYFIN_PLAYER_PATH)

private const val JELLYFIN_PLAYER_PATH = "/jellyfin/play/"
