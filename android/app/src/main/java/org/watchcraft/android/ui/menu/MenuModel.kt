package org.watchcraft.android.ui.menu

import org.watchcraft.android.Feature
import org.watchcraft.android.Navigation
import org.watchcraft.android.ServerAddress
import org.watchcraft.android.app.DeviceMode
import org.watchcraft.android.ui.nav.encode
import org.watchcraft.android.ui.nav.pathOf

/**
 * What each sheet contains, as plain values — the part of N-11 a unit test can hold.
 *
 * The Java built these sheets by looping over `Feature.ALL` and appending rows
 * (`MainActivity.showMenu`, `showTvMenu`, `pageOptions`, `connectionOptions`, `navigationSettings`,
 * `chooseShortcut`, `chooseLanding`, `featureRows`) with the strings inline. Those strings and that row order
 * are the parity surface the plan asks for, so they live here, in functions, and `MenuModelTest` asserts every
 * word and every selection. The composables in `HubMenus.kt` only draw what these functions return.
 *
 * Nothing here touches Android: `Feature`, `Navigation` and `ServerAddress` are the app's own Java classes,
 * and the two path helpers are `ui/nav`'s (`pathOf`, `encode`), so the sheet and the shell cannot disagree
 * about what a page path is.
 */

/** Every string the sheets show, in one place — see `MenuModelTest`. */
internal object MenuText {

    const val YOUR_HUB = "Your Hub"
    const val WATCH = "Watch"
    const val SERVER_AND_APP = "Server & app"

    const val BOTTOM_BAR = "Bottom bar"
    const val BOTTOM_BAR_SUBTITLE = "Pick what the four buttons open. More always stays last."
    const val CUSTOMIZE_BOTTOM_BAR = "Customize bottom bar"
    const val RESET_DEFAULTS = "Reset defaults"
    const val BUTTON_PREFIX = "Button "

    const val START_PAGE = "Start page"
    const val START_PAGE_SUBTITLE = "The Hub opens here when you launch the app."
    const val START_PAGE_BUTTON_PREFIX = "Start page: "
    const val START_PAGE_TOAST_PREFIX = "The Hub will open on "

    const val DONE = "Done"
    const val BACK = "Back"
    const val SHORTCUT_SUBTITLE = "Choose what this button opens."

    const val SEARCH = "Search"
    const val SHARE = "Share this page"
    const val SHARE_CHOOSER = "Share The Hub page"
    const val REFRESH = "Refresh"
    const val OPEN_IN_BROWSER = "Open in browser"

    const val CHANGE_SERVER = "Change server"
    const val CHECK_FOR_UPDATES = "Check for updates"
    const val ANDROID_SETTINGS = "Android settings"
    const val ANDROID_SETTINGS_DETAIL = "Wi-Fi, Developer options and the apps on this device"
    const val NATIVE_SCREENS = "Native screens"

    const val SYSTEM = "System"
    const val SYSTEM_DETAIL = "Settings, Wi-Fi, Developer options and device mode, without a touchscreen"
    const val SYSTEM_DEVELOPER = "Developer options"
    const val SYSTEM_WIFI = "Wi-Fi"
    const val SYSTEM_HOME_APP = "Choose home app"
    const val SYSTEM_GOOGLE_TV = "Open Google TV home"
    const val SYSTEM_DEVICE_MODE = "Device mode"
    const val SYSTEM_RELEASE_TO_OPEN = "Release Back to open System"
    const val SYSTEM_UNLOCK_DEVELOPER = "Press Build 7 times to unlock Developer options"

    const val SEARCH_TITLE = "Find something good"
    const val SEARCH_HINT = "Search your Hub"
    const val SEARCH_CONFIRM = "Search"
    const val SEARCH_CANCEL = "Cancel"

    const val NO_SETTINGS_APP = "This device has no Settings app."
    const val LINK_NOT_SUPPORTED = "This link type is not supported."
    const val NO_APP_FOR_LINK = "No app is available to open this link."

    /** The bottom bar's label for The Screen: `f.path.equals("/") ? "Watch" : f.title`. */
    const val WATCH_BUTTON = "Watch"
}

/** One row: what the sheet's list draws, and nothing about what clicking it does. */
internal data class MenuRow(
    val icon: String,
    val title: String,
    val detail: String? = null,
    val selected: Boolean = false,
)

/** A destination under a heading. */
internal data class MenuFeature(val feature: Feature, val selected: Boolean) {
    val row: MenuRow get() = featureRow(feature, selected)
}

/** A heading and the destinations under it, in the Java's `Feature.ALL` order. */
internal data class MenuSection(val heading: String, val features: List<MenuFeature>)

/** A row that goes somewhere in the app. */
internal data class WatchEntry(val row: MenuRow, val path: String)

/** The five page actions of `pageOptions` (`MainActivity.java:759`). */
internal enum class PageOption { Search, Share, Refresh, Browser, Server }

internal data class PageOptionEntry(val option: PageOption, val row: MenuRow)

/** The device-level actions of `connectionOptions` (`MainActivity.java:780`), plus the kill switch. */
internal enum class ServerOption { ChangeServer, CheckUpdates, AndroidSettings, NativeScreens, System }

internal data class ServerOptionEntry(val option: ServerOption, val row: MenuRow)

/** One customisable bottom-bar button. */
internal data class SlotEntry(val slot: Int, val row: MenuRow)

/** `Feature` → row, the shape `sheetRow(sheet, f.icon, f.title, null, on, …)` built. */
internal fun featureRow(feature: Feature, selected: Boolean): MenuRow =
    MenuRow(icon = feature.icon, title = feature.title, detail = null, selected = selected)

/**
 * "Your Hub" (`showMenu`, `MainActivity.java:750`): every feature the menu lists (`f.menu`), grouped, with the
 * row for the page you are on highlighted.
 *
 * `Navigation.matches` is the Java's own test, so `/watch/abc` lights nothing here (no feature lives under
 * `/watch`) while `/settings` lights Settings and `/settings/foo` would too.
 */
internal fun yourHubSections(location: String): List<MenuSection> {
    val path = pathOf(location)
    return grouped(Feature.ALL.filter { feature -> feature.menu }) { feature ->
        Navigation.matches(feature.path, path)
    }
}

/**
 * `featureRows` (`MainActivity.java:290`): every feature of [features], grouped, with an exact-path selection.
 *
 * This is the bottom-bar picker ([Navigation.choices], which drops `/alerts`) and the start-page picker
 * (`Feature.ALL`), and the Java compared `f.path.equals(selected)` — no prefix matching — which is why this is
 * a separate function from [yourHubSections] rather than a flag.
 */
internal fun featureSections(features: Array<Feature>, selected: String): List<MenuSection> =
    grouped(features.asList()) { feature -> feature.path == selected }

/**
 * The Watch sheet (`showTvMenu`, `MainActivity.java:297`): five fixed destinations, in the Java's order.
 *
 * Playlists is the odd one: it is `/settings?tab=categories`, and the Java marked it selected by string
 * prefix on the whole location (`currentPath.startsWith(w[1])`), because the query is part of that page's
 * identity. Everything else uses `Navigation.matches` on the path alone.
 */
internal fun watchEntries(location: String): List<WatchEntry> {
    val path = pathOf(location)
    return WatchRows.map { row ->
        WatchEntry(
            row = MenuRow(
                icon = row.icon,
                title = row.title,
                selected = if (row.path.startsWith("/settings")) {
                    location.startsWith(row.path)
                } else {
                    Navigation.matches(row.path, path)
                },
            ),
            path = row.path,
        )
    }
}

private data class WatchRow(val icon: String, val title: String, val path: String)

/** `WATCH` (`MainActivity.java:293`), name for name. */
private val WatchRows = listOf(
    WatchRow(icon = "tv", title = "The Screen", path = "/"),
    WatchRow(icon = "list", title = "Playlists", path = "/settings?tab=categories"),
    WatchRow(icon = "play", title = "The Scroll", path = "/shorts"),
    WatchRow(icon = "music", title = "The Jukebox", path = "/music"),
    WatchRow(icon = "screen", title = "The Marquee", path = "/jellyfin"),
)

/** The page options sheet (`pageOptions`, `MainActivity.java:759`), in the Java's order. */
internal fun pageOptionEntries(): List<PageOptionEntry> = listOf(
    PageOptionEntry(PageOption.Search, MenuRow(icon = "search", title = MenuText.SEARCH)),
    PageOptionEntry(PageOption.Share, MenuRow(icon = "share", title = MenuText.SHARE)),
    PageOptionEntry(PageOption.Refresh, MenuRow(icon = "refresh", title = MenuText.REFRESH)),
    PageOptionEntry(PageOption.Browser, MenuRow(icon = "globe", title = MenuText.OPEN_IN_BROWSER)),
    PageOptionEntry(PageOption.Server, MenuRow(icon = "server", title = MenuText.SERVER_AND_APP)),
)

/**
 * The Server & app sheet (`connectionOptions`, `MainActivity.java:780`) plus the kill switch the 0.2.0 cut
 * adds, in the order a viewer reads them: what this device is connected to, whether there is a new build, what
 * the app is allowed to do, then the way out to Android's own settings.
 */
internal fun serverOptionEntries(
    server: String,
    versionName: String,
    nativeScreens: Boolean,
): List<ServerOptionEntry> = listOf(
    ServerOptionEntry(
        ServerOption.ChangeServer,
        MenuRow(icon = "server", title = MenuText.CHANGE_SERVER, detail = changeServerDetail(server)),
    ),
    ServerOptionEntry(
        ServerOption.CheckUpdates,
        MenuRow(icon = "refresh", title = MenuText.CHECK_FOR_UPDATES, detail = "The Hub $versionName"),
    ),
    ServerOptionEntry(
        ServerOption.AndroidSettings,
        MenuRow(icon = "settings", title = MenuText.ANDROID_SETTINGS, detail = MenuText.ANDROID_SETTINGS_DETAIL),
    ),
    ServerOptionEntry(
        ServerOption.NativeScreens,
        MenuRow(
            icon = "tv",
            title = MenuText.NATIVE_SCREENS,
            detail = nativeScreensDetail(nativeScreens),
            selected = nativeScreens,
        ),
    ),
    ServerOptionEntry(
        ServerOption.System,
        MenuRow(icon = "settings", title = MenuText.SYSTEM, detail = MenuText.SYSTEM_DETAIL),
    ),
)

/** What the device-mode row says: the stored choice, and what it does. */
internal fun deviceModeDetail(mode: DeviceMode): String = when (mode) {
    DeviceMode.AUTO -> "Auto. The layout follows what this device reports."
    DeviceMode.TV -> "TV. Always the remote-first layout with the side rail."
    DeviceMode.TOUCH -> "Touch. Phone or tablet layout with the bottom bar."
}

/** The System sheet's rows, in the order a viewer reaches for them; the Google TV row only when [googleTv]. */
internal fun systemEntries(googleTv: Boolean, mode: DeviceMode): List<SystemEntry> = buildList {
    add(SystemEntry(SystemItem.AndroidSettings, MenuRow(icon = "settings", title = MenuText.ANDROID_SETTINGS)))
    add(SystemEntry(SystemItem.DeveloperOptions, MenuRow(icon = "settings", title = MenuText.SYSTEM_DEVELOPER)))
    add(SystemEntry(SystemItem.Wifi, MenuRow(icon = "globe", title = MenuText.SYSTEM_WIFI)))
    add(SystemEntry(SystemItem.HomeApp, MenuRow(icon = "tv", title = MenuText.SYSTEM_HOME_APP)))
    if (googleTv) add(SystemEntry(SystemItem.GoogleTvHome, MenuRow(icon = "tv", title = MenuText.SYSTEM_GOOGLE_TV)))
    add(
        SystemEntry(
            SystemItem.DeviceMode,
            MenuRow(icon = "screen", title = MenuText.SYSTEM_DEVICE_MODE, detail = deviceModeDetail(mode)),
        ),
    )
}

internal data class SystemEntry(val item: SystemItem, val row: MenuRow)

/** `"Connected to " + server.replaceFirst("^https?://", "") + "…"` — the Java's own sentence. */
internal fun changeServerDetail(server: String): String =
    "Connected to ${server.replaceFirst(Regex("^https?://"), "")}. " +
        "Your profile and settings belong to this server."

/**
 * What the kill switch does — and therefore what its subtitle may claim.
 *
 * `settings.nativeScreens` reaches the shell as `HubShell(nativeScreens = …)` and is applied in one place
 * (`ui/nav/ShellConfig.routeFor`): on, a destination with a native screen opens it; off, every destination is
 * the page itself, which is v0.1.29's WebView UI behind the same bar. It takes effect at once — `HubShell`
 * turns the screen the viewer is on into its web route when the switch is turned off — so the row must not
 * ask for a restart. Turned back on, the page stays until the next navigation, which is the direction the
 * shell documents and the paragraph below repeats honestly.
 */
internal fun nativeScreensDetail(enabled: Boolean): String = if (enabled) {
    "On. The shell opens the native home and player."
} else {
    "Off. Every screen is the web page again, starting with this one."
}

/** `navigationSettings` (`MainActivity.java:304`): the four buttons, restored and labelled. */
internal fun slotEntries(slots: List<String>): List<SlotEntry> = slots.mapIndexed { index, path ->
    val feature = Navigation.feature(path)
    SlotEntry(
        slot = index,
        row = MenuRow(
            icon = feature?.icon ?: "arrow",
            title = if (path == "/") MenuText.WATCH_BUTTON else feature?.title ?: Feature.titleFor(path),
            detail = MenuText.BUTTON_PREFIX + (index + 1),
        ),
    )
}

/** `shortcutPaths()` (`MainActivity.java:281`) once the settings layer has handed its four slots over. */
internal fun restoredSlots(navSlots: List<String?>): List<String> =
    Navigation.restore(navSlots.toTypedArray()).toList()

/** `"Button " + (slot + 1)` — both the picker's title and each row's detail. */
internal fun buttonLabel(slot: Int): String = MenuText.BUTTON_PREFIX + (slot + 1)

/**
 * `pageUrl()` (`MainActivity.java:777`): the address `Share this page` and `Open in browser` use.
 *
 * The Java fell back to the server root whenever the WebView's URL was not our own origin — a blank
 * [webUrl], a page that failed to load, or a page that navigated elsewhere — so a share can never leak a
 * foreign address.
 */
internal fun pageLocation(webUrl: String?, server: String): String =
    if (webUrl != null && ServerAddress.sameOrigin(server, webUrl)) webUrl else "$server/"

/** `"Start page: " + Feature.titleFor(landing())` — the button under "Your Hub". */
internal fun landingButtonLabel(landing: String): String =
    MenuText.START_PAGE_BUTTON_PREFIX + Feature.titleFor(Navigation.landing(landing))

/** `"The Hub will open on " + f.title` — the toast after picking a start page. */
internal fun landingToast(title: String): String = MenuText.START_PAGE_TOAST_PREFIX + title

/** The page options sheet's title: `Feature.titleFor(pagePath())`. */
internal fun pageTitle(location: String): String = Feature.titleFor(pathOf(location))

/**
 * `navigate("/find?q=" + Uri.encode(query.trim()))` (`MainActivity.java:806`), with `ui/nav`'s encoder so the
 * path the search route carries is the one `WebRouteMapper` decodes back.
 */
internal fun searchPath(query: String): String = "/find?q=${encode(query.trim())}"

/** Groups [features] by `Feature.group`, keeping the array's order and its first-seen heading order. */
private fun grouped(features: List<Feature>, selected: (Feature) -> Boolean): List<MenuSection> {
    val sections = LinkedHashMap<String, MutableList<MenuFeature>>()
    for (feature in features) {
        sections.getOrPut(feature.group) { mutableListOf() } += MenuFeature(feature, selected(feature))
    }
    return sections.map { (heading, entries) -> MenuSection(heading, entries) }
}
