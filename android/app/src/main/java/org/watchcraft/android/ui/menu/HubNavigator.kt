package org.watchcraft.android.ui.menu

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * The shell's own answer to the two questions a menu asks: where am I, and take me there.
 *
 * `HubShell` builds and owns its `NavHostController` (`rememberNavController`), so nothing outside it can route
 * a path — and every row in these sheets *is* a path. This object is the seam that fixes that, in the same shape
 * as `WebFallbackHandle` in `ui/web`: the shell binds itself where the controller lives, the menus hold the
 * object and call it.
 *
 * ```kotlin
 * // ui/nav/HubShell.kt: one new parameter…
 * navigator: HubNavigator = rememberHubNavigator(),
 * // …and three lines after the shell has worked out `location` and its `open(path)`:
 * SideEffect {
 *     navigator.bind(
 *         location = location,
 *         openPath = { path -> open(path) },                       // the shell's own open(): kill switch honoured
 *         openSetup = { navController.push(Route.Setup) },          // no web path stands for setup
 *     )
 * }
 * ```
 *
 * Then in the activity:
 *
 * ```kotlin
 * val navigator = rememberHubNavigator()
 * HubShell(…, navigator = navigator, onOpenMenu = menus::openYourHub)
 * HubMenuOverlay(…, location = navigator.location, actions = HubMenuActions(navigate = navigator::open, …))
 * ```
 *
 * Until the shell binds, both calls are no-ops and [location] stays `"/"` — a menu opened in a preview or before
 * the first frame cannot crash or invent a route. Binding happens in a `SideEffect`, never during composition:
 * [location] is read by the activity's composition and written here, and a write during composition is the one
 * way to make Compose recompose itself in a loop.
 *
 * [openPath] is a *web path*, because that is what a menu row stands for; the shell resolves it through
 * `WebRouteMapper.destination`, exactly as it resolves a rail button. Setup is the one screen with no web path
 * (`WebRouteMapper.toPath` answers `null` for it), which is why it has its own entry point.
 */
@Stable
class HubNavigator {

    /**
     * The page the shell is showing, as a web path with its query (`/settings?tab=categories`).
     *
     * The sheets use it three ways: which row in "Your Hub" is the page you are on, which page options sheet to
     * title, and whether Playlists is the current Watch surface. The shell's own `location` is the same string
     * its rail and Back handling use, so the menu can never disagree with the chrome.
     */
    var location: String by mutableStateOf("/")
        private set

    private var openPath: ((String) -> Unit)? = null
    private var openSetup: (() -> Unit)? = null

    /** Called by the shell with its live controller; see the class comment for the three lines. */
    internal fun bind(location: String, openPath: (String) -> Unit, openSetup: () -> Unit) {
        this.location = location
        this.openPath = openPath
        this.openSetup = openSetup
    }

    /** Show the page a menu row stands for. A no-op until the shell has bound itself. */
    fun open(path: String) {
        openPath?.invoke(path)
    }

    /** The "Change server" row: the setup screen, which no path stands for. */
    fun openSetup() {
        openSetup?.invoke()
    }
}

/** One navigator per shell, beside the controller the sheets use. */
@Composable
fun rememberHubNavigator(): HubNavigator = remember { HubNavigator() }
