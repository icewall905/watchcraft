package org.watchcraft.android.ui.nav

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import org.watchcraft.android.Feature
import org.watchcraft.android.ui.home.HomeRoute
import org.watchcraft.android.ui.jellyfin.JellyfinPlayerScreen
import org.watchcraft.android.ui.theme.HubTheme
import org.watchcraft.android.ui.video.WatchDeps
import org.watchcraft.android.ui.video.WatchScreen

/**
 * The navigation graph: one destination per [Route], keyed by [Routes.destination].
 *
 * Every screen the plan names is registered here, whether or not this build draws it yet, so a link, a saved
 * route or a rail button can be routed now and a screen can be filled in later without touching the graph. A
 * screen that lands replaces its `RoutePlaceholder` line with the real composable; nothing else here changes.
 *
 * Two routes are drawn by the page layer rather than by this package: [Route.Web] and [Route.Setup] go through
 * [WebSurface], so `ui/nav` never imports `ui/web` and the shell can be rendered without an Activity.
 *
 * @param start the first route of this launch ([startRoute], or the Watcher link when a notification opened
 *   the app).
 * @param web the page layer; see [WebSurface].
 * @param actions the calls a page makes into the shell; [HubShell] builds them.
 * @param onSetupConfigured the address screen accepted and saved a server: show the start page against it.
 * @param onSetupBackToHub "Back to The Hub" from the address screen, when a server already exists.
 * @param content the app's data for the destinations this build draws natively ([HubContent]); `null` in a
 *   preview or a test that renders the shell without a container, which is what leaves those two
 *   placeholders on screen.
 * @param onWatchClosed the watch screen asked to leave and there was nothing under it — possible when a page was
 *   replaced by a `/watch` link and the player ended up as the root of the stack. The shell answers with its
 *   landing page, the same place its own Back handler goes.
 */
@Composable
fun HubNavHost(
    navController: NavHostController,
    start: Route,
    modifier: Modifier = Modifier,
    web: WebSurface = PlaceholderWebSurface,
    actions: WebActions = WebActions(),
    onSetupConfigured: () -> Unit = {},
    onSetupBackToHub: () -> Unit = {},
    content: HubContent? = null,
    onWatchClosed: () -> Unit = {},
) {
    NavHost(
        navController = navController,
        startDestination = Routes.destination(start),
        modifier = modifier,
    ) {
        composable(Patterns.Setup) {
            web.Setup(onConfigured = onSetupConfigured, onBackToHub = onSetupBackToHub)
        }
        composable(Patterns.SignIn) { ScreenRoute(it, web, actions) }
        composable(Patterns.Profiles) { ScreenRoute(it, web, actions) }

        composable(Patterns.Home) { entry ->
            val home = content
            if (home == null) {
                RoutePlaceholder(entry.route())
            } else {
                HomeRoute(
                    feed = home.feed,
                    history = home.history,
                    profileId = home.profileId,
                    baseUrl = home.baseUrl,
                    onOpenWatch = { videoId, _ -> navController.open(Route.Watch(videoId)) },
                    onOpenCategory = { id -> navController.open(Route.Category(id.toString())) },
                    onOpenWeb = { path -> navController.open(Route.Web(path)) },
                    warmVideo = home.warmVideo,
                )
            }
        }
        composable(Patterns.Shorts) { ScreenRoute(it, web, actions) }
        composable(Patterns.Music) { ScreenRoute(it, web, actions) }
        composable(Patterns.Jellyfin) { ScreenRoute(it, web, actions) }

        composable(Patterns.Category) { ScreenRoute(it, web, actions) }
        composable(Patterns.Channel) { ScreenRoute(it, web, actions) }
        composable(
            route = Patterns.Search,
            arguments = listOf(navArgument(QUERY) { type = NavType.StringType; defaultValue = "" }),
        ) { ScreenRoute(it, web, actions) }
        composable(
            route = Patterns.Watch,
            arguments = listOf(
                navArgument(VIDEO_ID) { type = NavType.StringType },
                navArgument(START_SECONDS) { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val route = entry.route()
            val deps = content?.watchDeps
            if (route !is Route.Watch || deps == null) {
                RoutePlaceholder(route)
            } else {
                WatchScreen(
                    videoId = route.videoId,
                    deps = deps,
                    // Back pops, exactly as it did out of the web player: the shell's own BackHandler then takes
                    // over at the start destination (see the play screen's key map). With nothing under the player
                    // — a page replaced by a `/watch` link — the shell's landing page is the way out.
                    onExit = { if (!navController.popBackStack()) onWatchClosed() },
                    startSeconds = route.startSeconds,
                )
            }
        }

        composable(Patterns.JellyfinLibrary) { ScreenRoute(it, web, actions) }
        composable(Patterns.JellyfinItem) { ScreenRoute(it, web, actions) }
        composable(
            route = Patterns.JellyfinPlay,
            arguments = listOf(
                navArgument(ITEM_ID) { type = NavType.StringType },
                navArgument(START) { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val route = entry.route()
            val deps = content?.watchDeps
            val jellyfin = content?.jellyfin
            if (route !is Route.JellyfinPlay || deps == null || jellyfin == null) {
                ScreenRoute(entry, web, actions)
            } else {
                JellyfinPlayerScreen(
                    itemId = route.itemId,
                    startSeconds = route.startSeconds,
                    deps = deps,
                    jellyfin = jellyfin,
                    onExit = { if (!navController.popBackStack()) onWatchClosed() },
                )
            }
        }

        composable(
            route = Patterns.Web,
            arguments = listOf(navArgument(WEB_PATH) { type = NavType.StringType; defaultValue = "" }),
        ) { ScreenRoute(it, web, actions) }
    }
}

/**
 * A push on top of what is open: a card, the hero's Play.
 *
 * `launchSingleTop` keeps a double press from stacking two copies of the same screen; the Back a screen receives
 * therefore always returns to the list it was opened from.
 */
private fun NavHostController.open(route: Route) {
    navigate(Routes.destination(route)) { launchSingleTop = true }
}

/**
 * The route of this back-stack entry, or `null` when it is not one of ours (the graph root).
 *
 * The argument reader is a lambda so that the mapping stays in [Routes.routeOf] — the pure function the unit
 * tests drive — instead of being spelled out once per destination here.
 */
internal fun NavBackStackEntry.route(): Route? =
    Routes.routeOf(destination.route) { name -> arguments?.getString(name) }

@Composable
private fun ScreenRoute(entry: NavBackStackEntry, web: WebSurface, actions: WebActions) {
    when (val route = entry.route()) {
        is Route.Web -> web.Page(route.path, Modifier.fillMaxSize(), actions)
        else -> RoutePlaceholder(route)
    }
}

/**
 * A route with no screen yet: it says which page it would be, which ticket fills it, and where the shell
 * navigated to — which is how "every route is reachable" is checked by hand on a television before the screens
 * exist.
 */
@Composable
internal fun RoutePlaceholder(route: Route?) {
    val path = route?.let { WebRouteMapper.toPath(it) }
    RouteNotice(
        title = path?.let { Feature.titleFor(it) } ?: "The Hub",
        detail = path ?: "no page",
        note = route?.let { pendingNote(it) }.orEmpty(),
    )
}

/** A named page, why it is this in this build, and what fills it — the shape of every placeholder. */
@Composable
internal fun RouteNotice(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    note: String = "",
) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = HubTheme.typography.headlineSmall,
            color = HubTheme.colors.text,
            textAlign = TextAlign.Center,
        )
        Text(
            text = detail,
            style = HubTheme.typography.bodyMedium,
            color = HubTheme.colors.textMuted,
            textAlign = TextAlign.Center,
        )
        if (note.isNotEmpty()) {
            Text(
                text = note,
                style = HubTheme.typography.bodySmall,
                color = HubTheme.colors.textFaint,
                textAlign = TextAlign.Center,
            )
        }
        androidx.compose.material3.CircularProgressIndicator(color = HubTheme.colors.accent)
    }
}

/** Which ticket fills this screen, in the plan's own numbering. */
private fun pendingNote(route: Route): String = when (route) {
    Route.Setup -> "The server setup screen is ui/web's."
    Route.SignIn, Route.Profiles -> "Native sign-in and profiles are N-10; the web's /welcome covers them until then."
    Route.Home -> "The home feed needs the container's repositories; this is what a preview shows without them."
    is Route.Category, is Route.Channel, is Route.Search -> "Category, channel and search are N-14."
    is Route.Watch -> "The player needs the container's client; this is what a preview shows without it."
    Route.Shorts -> "The Scroll is N-17."
    Route.Music -> "The Jukebox is N-18."
    Route.Jellyfin, is Route.JellyfinLibrary, is Route.JellyfinItem, is Route.JellyfinPlay -> "The Marquee is N-19."
    is Route.Web -> "The web fallback is N-08."
}

private const val QUERY = "q"
private const val VIDEO_ID = "videoId"
private const val START_SECONDS = "t"
private const val WEB_PATH = "path"
private const val ITEM_ID = "id"
private const val START = "start"
