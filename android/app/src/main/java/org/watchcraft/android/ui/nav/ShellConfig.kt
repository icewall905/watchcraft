package org.watchcraft.android.ui.nav

import org.watchcraft.android.Feature
import org.watchcraft.android.Navigation
import org.watchcraft.android.ServerAddress
import org.watchcraft.android.app.Settings
import org.watchcraft.android.app.serverSettingOf

/**
 * One button in the shell's navigation. On a phone it is a bottom-bar tab, on a TV a rail item; both are
 * driven by the same list, so the two layouts cannot disagree about what a slot means.
 *
 * [path] is a *web* path from `Feature.ALL`, because that is what the old shell stored in
 * `navigation_slot_*` (`MainActivity.shortcutPaths`, `MainActivity.java:287`) and what the settings
 * migration (N-06) copied over. [WebRouteMapper.destination] decides what tapping it does today.
 */
data class HubDestination(
    val path: String,
    val label: String,
    val icon: String,
)

/**
 * The four customisable slots, restored — the shell's only guard against a stale or hand-edited path.
 *
 * `Navigation.restore` (`Navigation.java:16`) keeps a saved path only if it is one of
 * [Navigation.choices] and not already used, and fills anything left over from [Navigation.DEFAULTS]. A
 * stored `/old-page` therefore cannot produce a dead button, and a stored duplicate cannot highlight two
 * tabs at once.
 */
fun navDestinations(settings: Settings): List<HubDestination> {
    val paths = Navigation.restore(settings.navSlots.toTypedArray())
    return paths.map { path ->
        // `restore` only returns choices, so the feature is always there; `titleFor` is the fallback that
        // keeps a future choice from rendering an empty label if the two lists ever drift.
        val feature = Navigation.feature(path)
        HubDestination(
            path = path,
            label = feature?.title ?: Feature.titleFor(path),
            icon = feature?.icon ?: ICON_FALLBACK,
        )
    }
}

/**
 * Which slot the current page belongs to, or [noSlot] for "More" — the port of the old shell's tab
 * highlighting (`MainActivity.updateLocation`, `MainActivity.java:393-411`).
 *
 * [location] is the page's path plus query, because the old rule needed `?tab=categories` to treat
 * Playlists as a Watch surface. The first slot showing `/` lights up for every watch page — the player,
 * a category, a channel, shorts, music, Jellyfin — so Back from the player always lands on a selected tab
 * rather than on nothing.
 */
fun selectedSlot(location: String, slots: List<String>): Int {
    val path = pathOf(location)
    val playlists = path == "/settings" && queryParameter(location, "tab") == "categories"
    val watchPage = playlists || path == "/" || path == "/tv" ||
        path.startsWith("/watch/") || path.startsWith("/category/") || path.startsWith("/channel/") ||
        path == "/shorts" || path.startsWith("/shorts/") ||
        path == "/music" || path.startsWith("/music/") ||
        path == "/jellyfin" || path.startsWith("/jellyfin/")
    val more = noSlot(slots)
    var selected = more
    for (index in slots.indices) {
        val destination = slots[index]
        val home = destination == "/"
        if ((home && watchPage && selected == more) ||
            (!home && !playlists && Navigation.matches(destination, path))
        ) {
            selected = index
        }
    }
    return selected
}

/** The index of "More": the slot after the last custom one, as in the Java shell's fifth tab. */
fun noSlot(slots: List<String>): Int = slots.size

/**
 * The page the shell opens on: the saved start page when it is still a known destination, else The Screen
 * (`Navigation.landing`, `Navigation.java:38`). Read once per launch, like the Java did.
 */
fun landingPath(settings: Settings): String = Navigation.landing(settings.landing)

/**
 * The server origin the shell works with, or `null` when this device has no usable server address.
 *
 * `ServerAddress.normalize` is the app's single address rule (`ServerAddress.java:11`) and throws on
 * anything that is not a bare http(s) origin, so a corrupted value lands the viewer on setup instead of a
 * blank WebView. [ServerAddress.migrate] follows the household's move from `wc.tdgs.org`, which an install
 * saved years ago still has to resolve.
 *
 * The rule itself lives in `app/ServerSetting.kt` (`serverSettingOf`), because the container has to apply the
 * same one *and* persist the migrated value (`MainActivity.java:130`); this is the shell's read of it, so the
 * two cannot disagree.
 */
fun canonicalServer(settings: Settings): String? =
    serverSettingOf(settings.server, settings.httpAllowed).origin

/**
 * Where a destination path lands.
 *
 * With native screens on this is [WebRouteMapper.destination]: the native route when this build draws it, the
 * page otherwise. With the "Native screens" switch **off** it is always the page — the kill switch has to give
 * v0.1.29 back, and a single native screen left in the way would be a broken promise
 * (`settings.nativeScreens`, N-06).
 */
fun routeFor(path: String?, nativeScreens: Boolean = true): Route =
    if (nativeScreens) WebRouteMapper.destination(path) else WebRouteMapper.webRoute(path)

/**
 * Where an intercepted link lands: its path *and* query, so `/watch/{id}?t=42` keeps the resume position the web
 * player linked with. With the kill switch off a link never leaves the page, and the answer is the page itself.
 */
fun nativeRoute(path: String?, query: String?, nativeScreens: Boolean = true): Route =
    if (nativeScreens) WebRouteMapper.destination(path, query) else WebRouteMapper.webRoute(path, query)

/**
 * The first screen of this launch: setup when there is no usable server, else wherever the start page
 * points — natively when this build draws it and the kill switch is on, in the WebView otherwise.
 */
fun startRoute(settings: Settings, nativeScreens: Boolean = true): Route =
    if (canonicalServer(settings) == null) Route.Setup else routeFor(landingPath(settings), nativeScreens)

/**
 * The route Back returns to at the root of the stack (`MainActivity.historyBack`,
 * `MainActivity.java:931`).
 */
fun landingRoute(settings: Settings, nativeScreens: Boolean = true): Route =
    routeFor(landingPath(settings), nativeScreens)

/** The path alone: no query, no fragment. `Feature.titleFor` and `Navigation.matches` both want this. */
internal fun pathOf(location: String): String =
    location.substringBefore('?').substringBefore('#').ifEmpty { "/" }

/** The page's path and query, as the tab selection wants it. */
internal fun locationOf(route: Route?): String = route?.let { WebRouteMapper.toPath(it) }.orEmpty()

/** One `&`-separated query value, decoded enough for comparisons (`categories`). */
internal fun queryParameter(location: String, name: String): String? {
    val query = location.substringAfter('?', "")
    if (query.isEmpty()) return null
    return query.split('&')
        .firstOrNull { it.substringBefore('=') == name }
        ?.substringAfter('=', "")
        ?.takeIf { it.isNotEmpty() }
}

private const val ICON_FALLBACK = "arrow"
