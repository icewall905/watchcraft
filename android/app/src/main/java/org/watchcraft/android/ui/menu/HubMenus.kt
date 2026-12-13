package org.watchcraft.android.ui.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.watchcraft.android.Feature
import org.watchcraft.android.Navigation
import org.watchcraft.android.app.DeviceMode
import org.watchcraft.android.app.Settings
import org.watchcraft.android.ui.common.hubFocusVisual
import org.watchcraft.android.ui.common.rememberFocusVisual
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme

/**
 * N-11's menus: the "Your Hub" and Watch sheets, the page options, "Server & app" (with the update check and
 * the native-screens kill switch), the bottom-bar and start-page sheets the Java already had, and the search
 * prompt — the Compose port of `MainActivity.showMenu`/`showTvMenu`/`pageOptions`/`connectionOptions`/
 * `navigationSettings`/`chooseShortcut`/`chooseLanding`/`search` (`MainActivity.java:750-809`).
 *
 * ### How the shell uses it
 *
 * ```kotlin
 * val menus = rememberHubMenuController()          // once, in the activity
 * val navigator = rememberHubNavigator()           // bound by HubShell; see HubNavigator
 * val handle = remember { WebFallbackHandle() }    // the shell already has one for ui/web
 * val updater = remember { Updater.create(activity, lifecycleScope) }
 * val actions = remember(navigator) {
 *     HubMenuActions(
 *         navigate = navigator::open,
 *         refresh = handle::reload,
 *         changeServer = navigator::openSetup,
 *         checkForUpdates = { updater.checkForUpdate(silent = false) },
 *         setNativeScreens = { enabled -> store.setNativeScreens(enabled) },
 *         setNavSlots = { slots -> store.setNavSlots(slots) },
 *         setLanding = { path -> store.setLanding(path) },
 *         toast = { message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() },
 *     )
 * }
 * HubShell(…, navigator = navigator, onOpenMenu = menus::openYourHub)
 * HubMenuOverlay(                                  // draws nothing until a sheet is open
 *     controller = menus,
 *     settings = settings,
 *     server = server,   // the same string the web view was given
 *     versionName = BuildConfig.VERSION_NAME,
 *     location = navigator.location,               // the current page's web path, query included
 *     actions = actions,
 *     pageUrl = handle::pageUrl,
 * )
 * ```
 *
 * `location` is the page the shell is showing, as its web path: the Watch sheet's Playlists row compares the
 * whole location (`/settings?tab=categories`), and the page options sheet titles itself with
 * `Feature.titleFor`. `pageUrl` is the WebView's own address, read when the share row is pressed.
 *
 * ### How the shell reaches them
 *
 * Three entry points, as in the Java: the header's "More" opens *page options* (`MainActivity.java:235`), the last
 * tab's opens *"Your Hub"* (`:274`), and the slot holding `/` opens *Watch* (`showTvMenu`, `:274`) — `HubShell`
 * takes one callback each (`onOpenPageOptions`, `onOpenMenu`, `onOpenWatch`) and binds this package's
 * [HubNavigator] to its own `NavHostController` in a `SideEffect`. `app/MainActivity` remembers one controller and
 * one navigator and passes them to both the shell and this overlay.
 *
 * ### What each sheet does
 *
 * Every row dismisses the sheet and acts, as the Java's did (`menu.dismiss(); …`) — except the kill switch,
 * which stays open so the viewer can watch the row change and read what it now means. That one write is
 * `actions.setNativeScreens(!settings.nativeScreens)`: a single DataStore edit, never a second write to the
 * old `connection` preferences, whose keys the settings layer imported once and no longer follows.
 */

/** Which sheet is open. Exactly the Java's `openSheet` calls, plus the search prompt. */
sealed interface HubSheet {

    /** Nothing is open; the overlay draws nothing at all. */
    data object None : HubSheet

    /** The "More" button: every destination in the menu, then the app's own options. */
    data object YourHub : HubSheet

    /** The Watch tab's menu: the five watch surfaces. */
    data object Watch : HubSheet

    /** The header's page options: search, share, refresh, open in browser, server & app. */
    data object PageOptions : HubSheet

    /** Device-level options: server, update check, Android settings, native screens. */
    data object ServerAndApp : HubSheet

    /** The remote-only way out: Android settings, Wi-Fi, Developer options, home app, device mode. */
    data object System : HubSheet

    /** The four bottom-bar buttons and their reset. */
    data object BottomBar : HubSheet

    /** One button's destination, opened from [BottomBar]; its corner button returns there. */
    data class Shortcut(val slot: Int) : HubSheet

    /** The page The Hub opens on. */
    data object StartPage : HubSheet

    /** The "Find something good" prompt. */
    data object Search : HubSheet
}

/**
 * The one piece of state N-11 owns: which sheet is showing.
 *
 * Remember one of these in the shell and hand it to both `HubShell`'s `onOpenMenu` and [HubMenuOverlay]; Back
 * inside a sheet goes through the dialog's `onDismissRequest` to [close], which is what the Java's `goBack`
 * did first (`if (menu != null && menu.isShowing()) { menu.dismiss(); return; }`).
 */
@Stable
class HubMenuController {

    var sheet: HubSheet by mutableStateOf(HubSheet.None)
        private set

    /** The last rail/bottom-bar item, and the Java's "More" tab (`showMenu`). */
    fun openYourHub() {
        sheet = HubSheet.YourHub
    }

    /** The header's "More" button, which the Java called "Page options" (`pageOptions`). */
    fun openPageOptions() {
        sheet = HubSheet.PageOptions
    }

    /** The Java's first bottom-bar tab, "Watch ▴" (`showTvMenu`). */
    fun openWatch() {
        sheet = HubSheet.Watch
    }

    /** The permanent escape hatch; opened by the rail's System item and by the global Menu / hold-Back key. */
    fun openSystem() {
        sheet = HubSheet.System
    }

    fun open(sheet: HubSheet) {
        this.sheet = sheet
    }

    fun close() {
        sheet = HubSheet.None
    }
}

/** One controller per shell; survives recomposition, not process death — a sheet is not a destination. */
@Composable
fun rememberHubMenuController(): HubMenuController = remember { HubMenuController() }

/**
 * What the shell gives the sheets: how to get somewhere, and how to change a setting.
 *
 * One callback per thing a sheet cannot do on its own. The sheet code owns the words and the intents it can
 * build (share, open in browser, Android settings); everything that belongs to the shell — a route, a settings
 * write, the update check — is a lambda here. Remember the instance across recompositions
 * (`remember(...) { HubMenuActions(...) }`), so a sheet does not re-create it on every frame.
 *
 * @param navigate a web path: the sheet's own destinations go through the shell's route mapper, which decides
 *   whether this build draws them or hands them to the WebView.
 * @param refresh the page's own reload (`MainActivity.pageOptions`'s Refresh).
 * @param changeServer the setup screen; `HubNavigator.openSetup()` is the route for it.
 * @param checkForUpdates the menu's update check: `updater.checkForUpdate(silent = false)`.
 * @param setNativeScreens the kill switch, one settings write.
 * @param setNavSlots the four bottom-bar buttons, one list write.
 * @param setLanding the start page, one write.
 * @param setDeviceMode the System sheet's device-mode override, one write.
 * @param toast a message from a sheet, in the shell's own voice (`Toast.makeText(…, LENGTH_LONG)`).
 */
class HubMenuActions(
    val navigate: (String) -> Unit = {},
    val refresh: () -> Unit = {},
    val changeServer: () -> Unit = {},
    val checkForUpdates: () -> Unit = {},
    val setNativeScreens: (Boolean) -> Unit = {},
    val setNavSlots: (List<String?>) -> Unit = {},
    val setLanding: (String) -> Unit = {},
    val setDeviceMode: (DeviceMode) -> Unit = {},
    val toast: (String) -> Unit = {},
)

/**
 * Draws whichever sheet [controller] says is open, over the shell.
 *
 * Call it once per shell, inside `HubTheme`, after `HubShell` in the same composition (a `Box` is not required:
 * the sheet is its own window). It draws nothing while [HubSheet.None] is open.
 *
 * @param settings the current settings snapshot. The sheets read it for the selected state, the kill switch,
 *   the start page and the four buttons; they never hold a copy, so a settings write shows up on the next
 *   composition.
 * @param server the canonical server origin (`canonicalServer`), or `""` before one is saved; the "Change
 *   server" row prints its host.
 * @param versionName `BuildConfig.VERSION_NAME`, shown beside "Check for updates".
 * @param location the page the shell is on, as a web path with its query (`/settings?tab=categories`).
 * @param pageUrl the WebView's current address, read on demand; blank when no page is loaded.
 */
@Composable
fun HubMenuOverlay(
    controller: HubMenuController,
    settings: Settings,
    server: String,
    versionName: String,
    location: String,
    actions: HubMenuActions,
    pageUrl: () -> String = { "" },
) {
    val slots = remember(settings.navSlots) { restoredSlots(settings.navSlots) }
    when (val sheet = controller.sheet) {
        HubSheet.None -> Unit

        HubSheet.YourHub -> YourHubSheet(controller, settings, location, actions)

        HubSheet.Watch -> WatchSheet(controller, location, actions)

        HubSheet.PageOptions -> PageOptionsSheet(
            controller = controller,
            server = server,
            location = location,
            pageUrl = pageUrl,
            actions = actions,
        )

        HubSheet.ServerAndApp -> ServerAndAppSheet(
            controller = controller,
            server = server,
            versionName = versionName,
            nativeScreens = settings.nativeScreens,
            actions = actions,
        )

        HubSheet.System -> SystemSheet(controller, settings.deviceMode, versionName, actions)

        HubSheet.BottomBar -> BottomBarSheet(controller, slots, actions)

        is HubSheet.Shortcut -> ShortcutSheet(
            controller = controller,
            slots = slots,
            slot = sheet.slot,
            actions = actions,
        )

        HubSheet.StartPage -> StartPageSheet(controller, settings, actions)

        HubSheet.Search -> SearchPrompt(controller, actions)
    }
}

/** The sheet's first focusable row, focused once the sheet is on screen. */
@Composable
private fun rememberInitialFocus(): FocusRequester {
    val requester = remember { FocusRequester() }
    LaunchedEffect(requester) {
        // The node may not be attached on the first pass; if this fails the dialog's own focus order applies.
        runCatching { requester.requestFocus() }
    }
    return requester
}

// ------------------------------------------------------------------ Your Hub

/** `showMenu` (`MainActivity.java:750`): every destination, then the three app options. */
@Composable
private fun YourHubSheet(
    controller: HubMenuController,
    settings: Settings,
    location: String,
    actions: HubMenuActions,
) {
    val sections = remember(location) { yourHubSections(location) }
    val firstFocus = rememberInitialFocus()
    MenuSheet(
        title = MenuText.YOUR_HUB,
        cornerLabel = MenuText.DONE,
        onCorner = controller::close,
        onDismiss = controller::close,
        tall = true,
    ) {
        var first = true
        for (section in sections) {
            MenuHeading(section.heading)
            for (entry in section.features) {
                MenuRowView(
                    row = entry.row,
                    focusRequester = if (first) firstFocus else null,
                    onClick = {
                        controller.close()
                        actions.navigate(entry.feature.path)
                    },
                )
                first = false
                MenuRowGap()
            }
        }
        Spacer(Modifier.height(24.dp))
        MenuAction(label = MenuText.CUSTOMIZE_BOTTOM_BAR, onClick = { controller.open(HubSheet.BottomBar) })
        Spacer(Modifier.height(12.dp))
        MenuAction(
            label = landingButtonLabel(settings.landing),
            onClick = { controller.open(HubSheet.StartPage) },
        )
        Spacer(Modifier.height(12.dp))
        MenuAction(label = MenuText.SERVER_AND_APP, onClick = { controller.open(HubSheet.ServerAndApp) })
        Spacer(Modifier.height(12.dp))
        // Also on a phone's More menu: the bottom bar is the only route there, and it has no System slot.
        MenuAction(label = MenuText.SYSTEM, onClick = { controller.open(HubSheet.System) })
    }
}

// ------------------------------------------------------------------ Watch

/** `showTvMenu` (`MainActivity.java:297`): the five watch surfaces, the current one marked. */
@Composable
private fun WatchSheet(controller: HubMenuController, location: String, actions: HubMenuActions) {
    val entries = remember(location) { watchEntries(location) }
    val firstFocus = rememberInitialFocus()
    MenuSheet(
        title = MenuText.WATCH,
        cornerLabel = MenuText.DONE,
        onCorner = controller::close,
        onDismiss = controller::close,
        tall = false,
    ) {
        Spacer(Modifier.height(4.dp))
        entries.forEachIndexed { index, entry ->
            MenuRowView(
                row = entry.row,
                focusRequester = if (index == 0) firstFocus else null,
                onClick = {
                    controller.close()
                    actions.navigate(entry.path)
                },
            )
            MenuRowGap()
        }
    }
}

// ------------------------------------------------------------------ page options

/** `pageOptions` (`MainActivity.java:759`): the five things a page can be asked to do. */
@Composable
private fun PageOptionsSheet(
    controller: HubMenuController,
    server: String,
    location: String,
    pageUrl: () -> String,
    actions: HubMenuActions,
) {
    val context = LocalContext.current
    val entries = remember { pageOptionEntries() }
    val firstFocus = rememberInitialFocus()
    MenuSheet(
        title = pageTitle(location),
        cornerLabel = MenuText.DONE,
        onCorner = controller::close,
        onDismiss = controller::close,
        tall = false,
    ) {
        Spacer(Modifier.height(4.dp))
        entries.forEachIndexed { index, entry ->
            MenuRowView(
                row = entry.row,
                focusRequester = if (index == 0) firstFocus else null,
                onClick = {
                    when (entry.option) {
                        PageOption.Search -> controller.open(HubSheet.Search)
                        PageOption.Share -> {
                            val url = pageLocation(pageUrl(), server)
                            controller.close()
                            sharePage(context, url)
                        }

                        PageOption.Refresh -> {
                            controller.close()
                            actions.refresh()
                        }

                        PageOption.Browser -> {
                            val url = pageLocation(pageUrl(), server)
                            controller.close()
                            openInBrowser(context, url, actions.toast)
                        }

                        PageOption.Server -> controller.open(HubSheet.ServerAndApp)
                    }
                },
            )
            MenuRowGap()
        }
    }
}

// ------------------------------------------------------------------ server & app

/** `connectionOptions` (`MainActivity.java:780`) plus the native-screens kill switch. */
@Composable
private fun ServerAndAppSheet(
    controller: HubMenuController,
    server: String,
    versionName: String,
    nativeScreens: Boolean,
    actions: HubMenuActions,
) {
    val context = LocalContext.current
    val entries = remember(server, versionName, nativeScreens) {
        serverOptionEntries(server, versionName, nativeScreens)
    }
    val firstFocus = rememberInitialFocus()
    MenuSheet(
        title = MenuText.SERVER_AND_APP,
        cornerLabel = MenuText.DONE,
        onCorner = controller::close,
        onDismiss = controller::close,
        tall = false,
    ) {
        Spacer(Modifier.height(4.dp))
        entries.forEachIndexed { index, entry ->
            MenuRowView(
                row = entry.row,
                focusRequester = if (index == 0) firstFocus else null,
                onClick = {
                    when (entry.option) {
                        ServerOption.ChangeServer -> {
                            controller.close()
                            actions.changeServer()
                        }

                        ServerOption.CheckUpdates -> {
                            controller.close()
                            actions.checkForUpdates()
                        }

                        ServerOption.AndroidSettings -> {
                            controller.close()
                            openAndroidSettings(context, actions.toast)
                        }

                        // One write, and the sheet stays open: the row is its own confirmation.
                        ServerOption.NativeScreens -> actions.setNativeScreens(!nativeScreens)

                        ServerOption.System -> controller.open(HubSheet.System)
                    }
                },
            )
            MenuRowGap()
        }
    }
}

// ------------------------------------------------------------------ system

/**
 * The System sheet: the way out of the app that needs nothing but a D-pad.
 *
 * Each row is one launch from [systemLaunches]; the sheet closes first so Android's screen opens over the app,
 * not over a dialog. Device mode stays open and cycles, like the kill switch, because the row is its own
 * confirmation. The status line is not focusable: it is for reading an address off the TV to use with adb.
 */
@Composable
private fun SystemSheet(
    controller: HubMenuController,
    mode: DeviceMode,
    versionName: String,
    actions: HubMenuActions,
) {
    val context = LocalContext.current
    val googleTv = remember { googleTvHomeIntent(context) != null }
    val entries = remember(googleTv, mode) { systemEntries(googleTv, mode) }
    val status = remember { systemStatus(deviceIpv4(context), adbEnabled(context), versionName) }
    val firstFocus = rememberInitialFocus()
    MenuSheet(
        title = MenuText.SYSTEM,
        cornerLabel = MenuText.DONE,
        onCorner = controller::close,
        onDismiss = controller::close,
        tall = false,
        subtitle = status,
    ) {
        Spacer(Modifier.height(4.dp))
        entries.forEachIndexed { index, entry ->
            MenuRowView(
                row = entry.row,
                focusRequester = if (index == 0) firstFocus else null,
                onClick = {
                    when (entry.item) {
                        SystemItem.DeviceMode -> actions.setDeviceMode(mode.next())

                        SystemItem.GoogleTvHome -> {
                            controller.close()
                            openGoogleTvHome(context, actions.toast)
                        }

                        else -> {
                            controller.close()
                            launchSystemItem(context, entry.item, actions.toast)
                        }
                    }
                },
            )
            MenuRowGap()
        }
    }
}

// ------------------------------------------------------------------ bottom bar and start page

/** `navigationSettings` (`MainActivity.java:304`): the four buttons, and the way back to the defaults. */
@Composable
private fun BottomBarSheet(controller: HubMenuController, slots: List<String>, actions: HubMenuActions) {
    val entries = remember(slots) { slotEntries(slots) }
    val firstFocus = rememberInitialFocus()
    MenuSheet(
        title = MenuText.BOTTOM_BAR,
        subtitle = MenuText.BOTTOM_BAR_SUBTITLE,
        cornerLabel = MenuText.DONE,
        onCorner = controller::close,
        onDismiss = controller::close,
        tall = false,
    ) {
        Spacer(Modifier.height(8.dp))
        entries.forEachIndexed { index, entry ->
            MenuRowView(
                row = entry.row,
                focusRequester = if (index == 0) firstFocus else null,
                onClick = { controller.open(HubSheet.Shortcut(entry.slot)) },
            )
            MenuRowGap()
        }
        Spacer(Modifier.height(16.dp))
        MenuAction(label = MenuText.RESET_DEFAULTS, onClick = { actions.setNavSlots(Navigation.DEFAULTS.toList()) })
    }
}

/** `chooseShortcut` (`MainActivity.java:316`): one button's destinations, with a corner button back. */
@Composable
private fun ShortcutSheet(
    controller: HubMenuController,
    slots: List<String>,
    slot: Int,
    actions: HubMenuActions,
) {
    val sections = remember(slot, slots) {
        featureSections(Navigation.choices(), slots.getOrNull(slot) ?: "/")
    }
    val firstFocus = rememberInitialFocus()
    MenuSheet(
        title = buttonLabel(slot),
        subtitle = MenuText.SHORTCUT_SUBTITLE,
        cornerLabel = MenuText.BACK,
        onCorner = { controller.open(HubSheet.BottomBar) },
        onDismiss = controller::close,
        tall = true,
    ) {
        var first = true
        for (section in sections) {
            MenuHeading(section.heading)
            for (entry in section.features) {
                MenuRowView(
                    row = entry.row,
                    focusRequester = if (first) firstFocus else null,
                    onClick = {
                        // `Navigation.replace` keeps the four buttons a set: picking a destination that is
                        // already on another button swaps the two (`Navigation.java:26`).
                        val paths = Navigation.restore(slots.toTypedArray())
                        Navigation.replace(paths, slot, entry.feature.path)
                        actions.setNavSlots(paths.toList())
                        controller.open(HubSheet.BottomBar)
                    },
                )
                first = false
                MenuRowGap()
            }
        }
    }
}

/** `chooseLanding` (`MainActivity.java:325`): the page The Hub opens on. */
@Composable
private fun StartPageSheet(controller: HubMenuController, settings: Settings, actions: HubMenuActions) {
    val landing = remember(settings.landing) { Navigation.landing(settings.landing) }
    val sections = remember(landing) { featureSections(Feature.ALL, landing) }
    val firstFocus = rememberInitialFocus()
    MenuSheet(
        title = MenuText.START_PAGE,
        subtitle = MenuText.START_PAGE_SUBTITLE,
        cornerLabel = MenuText.DONE,
        onCorner = controller::close,
        onDismiss = controller::close,
        tall = true,
    ) {
        var first = true
        for (section in sections) {
            MenuHeading(section.heading)
            for (entry in section.features) {
                MenuRowView(
                    row = entry.row,
                    focusRequester = if (first) firstFocus else null,
                    onClick = {
                        controller.close()
                        actions.setLanding(entry.feature.path)
                        actions.toast(landingToast(entry.feature.title))
                    },
                )
                first = false
                MenuRowGap()
            }
        }
    }
}

// ------------------------------------------------------------------ search

/**
 * `search` (`MainActivity.java:800`): "Find something good", a single-line field and Search/Cancel.
 *
 * The Java's dialog opened the keyboard on show and submitted on the IME's own Search key; both are kept. The
 * path is built by [searchPath], the same encoder the route mapper decodes with.
 */
@Composable
private fun SearchPrompt(controller: HubMenuController, actions: HubMenuActions) {
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = {
        controller.close()
        actions.navigate(searchPath(query))
    }

    Dialog(
        onDismissRequest = controller::close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .pointerInput(controller) { detectTapGestures { controller.close() } },
            )
            Column(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .background(HubTheme.colors.panel, HubShapes.hero)
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = MenuText.SEARCH_TITLE,
                    style = HubTheme.typography.headlineSmall,
                    color = HubTheme.colors.text,
                )
                SearchField(
                    query = query,
                    onQueryChange = { query = it },
                    focusRequester = focusRequester,
                    onSubmit = submit,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MenuAction(label = MenuText.SEARCH_CONFIRM, onClick = submit, primary = true)
                    MenuAction(label = MenuText.SEARCH_CANCEL, onClick = controller::close)
                }
            }
        }
    }

    LaunchedEffect(focusRequester) {
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
    }
}

/** The text field of the search prompt: `outline(BG, 14)` with `AMBER` cursor, the Java's edit text. */
@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    focusRequester: FocusRequester,
    onSubmit: () -> Unit,
) {
    val colors = HubTheme.colors
    val focus = HubTheme.focus
    var focused by remember { mutableStateOf(false) }
    val visual = rememberFocusVisual(focused, focus)
    val shape = remember { HubShapes.card }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .hubFocusVisual(visual, focus, shape)
            .background(colors.background, shape)
            .border(1.dp, colors.lineStrong, shape)
            .onFocusChanged { focused = it.isFocused }
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        if (query.isEmpty()) {
            Text(
                text = MenuText.SEARCH_HINT,
                style = HubTheme.typography.titleSmall,
                color = colors.textMuted,
            )
        }
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            singleLine = true,
            textStyle = HubTheme.typography.titleSmall.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
        )
    }
}
