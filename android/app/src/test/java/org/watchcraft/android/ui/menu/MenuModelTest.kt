package org.watchcraft.android.ui.menu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.Feature
import org.watchcraft.android.Navigation

/**
 * Every sheet's contents: the words, the order, and which row is the one you are on.
 *
 * These are the Java's own lists and strings (`MainActivity.showMenu`, `showTvMenu`, `pageOptions`,
 * `connectionOptions`, `navigationSettings`, `chooseShortcut`, `chooseLanding`, `search`), so this class is the
 * parity lock: a reworded row, a reordered group or a selection rule that no longer matches `Navigation.matches`
 * fails here instead of being discovered on the television.
 */
class MenuModelTest {

    // ------------------------------------------------------------------ Your Hub

    @Test
    fun `your hub is every menu feature in Feature ALL order, grouped`() {
        val sections = yourHubSections("/")

        assertEquals(listOf("Watch", "Explore", "Research", "Workshop", "Manage"), sections.map { it.heading })
        assertEquals(
            listOf(
                "The Screen", "The Scroll", "The Jukebox", "The Marquee", "Subscriptions",
                "The Front Page", "The Finds", "The Wire", "The Boards", "The Commons", "The Stacks",
                "The Almanac", "The Dispatch", "The Watcher", "Alerts",
                "The Study", "The Scout",
                "Agent activity", "Curators", "Sources", "Video AI", "Statistics",
                "Settings",
            ),
            sections.flatMap { section -> section.features.map { it.feature.title } },
        )
    }

    @Test
    fun `the row for the current page is the selected one`() {
        val selected = yourHubSections("/music").flatMap { it.features }.filter { it.selected }

        assertEquals(listOf("The Jukebox"), selected.map { it.feature.title })
        assertEquals("music", selected.single().row.icon)
        assertTrue(selected.single().row.selected)
    }

    @Test
    fun `a query string does not stop the page matching`() {
        // `pagePath()` stripped the query before `Navigation.matches`, so a tabbed page still lights its row.
        val selected = yourHubSections("/settings?tab=categories").flatMap { it.features }.filter { it.selected }

        assertEquals(listOf("Settings"), selected.map { it.feature.title })
    }

    @Test
    fun `a detail page under a feature lights that feature`() {
        val selected = yourHubSections("/news/some-article").flatMap { it.features }.filter { it.selected }

        assertEquals(listOf("The Wire"), selected.map { it.feature.title })
    }

    @Test
    fun `a page with no feature lights nothing`() {
        val selected = yourHubSections("/watch/9fA").flatMap { it.features }.filter { it.selected }

        assertTrue(selected.isEmpty())
    }

    @Test
    fun `the hidden page is not in the menu`() {
        // Meme Radar is `menu = false`: reachable as a shortcut, absent from "Your Hub" (`Feature.ALL`).
        val titles = yourHubSections("/").flatMap { section -> section.features.map { it.feature.title } }

        assertFalse(titles.contains("Meme Radar"))
    }

    // ------------------------------------------------------------------ Watch

    @Test
    fun `the watch sheet is the Java's five rows in order`() {
        val entries = watchEntries("/")

        assertEquals(
            listOf("The Screen", "Playlists", "The Scroll", "The Jukebox", "The Marquee"),
            entries.map { it.row.title },
        )
        assertEquals(
            listOf("/", "/settings?tab=categories", "/shorts", "/music", "/jellyfin"),
            entries.map { it.path },
        )
        assertEquals(listOf("tv", "list", "play", "music", "screen"), entries.map { it.row.icon })
    }

    @Test
    fun `the watch sheet marks the page you are on`() {
        assertEquals(listOf("The Jukebox"), watchEntries("/music").filter { it.row.selected }.map { it.row.title })
        assertEquals(listOf("The Scroll"), watchEntries("/shorts").filter { it.row.selected }.map { it.row.title })
        assertEquals(listOf("The Marquee"), watchEntries("/jellyfin/item/1").filter { it.row.selected }.map { it.row.title })
    }

    @Test
    fun `playlists is selected by whole location, because its query is its identity`() {
        // `currentPath.startsWith("/settings?tab=categories")`: the tab-less settings page is not Playlists.
        assertEquals(
            listOf("Playlists"),
            watchEntries("/settings?tab=categories").filter { it.row.selected }.map { it.row.title },
        )
        assertTrue(watchEntries("/settings").none { it.row.selected && it.row.title == "Playlists" })
    }

    // ------------------------------------------------------------------ page options

    @Test
    fun `the page options sheet is the Java's five rows in order`() {
        val entries = pageOptionEntries()

        assertEquals(
            listOf(PageOption.Search, PageOption.Share, PageOption.Refresh, PageOption.Browser, PageOption.Server),
            entries.map { it.option },
        )
        assertEquals(
            listOf("Search", "Share this page", "Refresh", "Open in browser", "Server & app"),
            entries.map { it.row.title },
        )
        assertEquals(listOf("search", "share", "refresh", "globe", "server"), entries.map { it.row.icon })
        assertTrue(entries.none { it.row.selected })
    }

    @Test
    fun `the page options title is the page's own name`() {
        assertEquals("Settings", pageTitle("/settings"))
        assertEquals("Search", pageTitle("/find?q=cats"))
        assertEquals("Now playing", pageTitle("/watch/9fA?t=42"))
        assertEquals("The Hub", pageTitle("/something-new"))
    }

    // ------------------------------------------------------------------ server and app

    @Test
    fun `the server sheet reads server, update, Android settings, native screens`() {
        val entries = serverOptionEntries("https://hub.tdgs.org", "0.2.0", nativeScreens = true)

        assertEquals(
            listOf(
                ServerOption.ChangeServer,
                ServerOption.CheckUpdates,
                ServerOption.AndroidSettings,
                ServerOption.NativeScreens,
                ServerOption.System,
            ),
            entries.map { it.option },
        )
        assertEquals(
            listOf("Change server", "Check for updates", "Android settings", "Native screens", "System"),
            entries.map { it.row.title },
        )
        assertEquals("The Hub 0.2.0", entries[1].row.detail)
        assertEquals("Wi-Fi, Developer options and the apps on this device", entries[2].row.detail)
    }

    @Test
    fun `the change-server row names the server without its scheme`() {
        assertEquals(
            "Connected to hub.tdgs.org. Your profile and settings belong to this server.",
            changeServerDetail("https://hub.tdgs.org"),
        )
        assertEquals(
            "Connected to 192.168.1.4:8080. Your profile and settings belong to this server.",
            changeServerDetail("http://192.168.1.4:8080"),
        )
    }

    @Test
    fun `the native-screens row shows the switch and says what it does`() {
        val on = serverOptionEntries("https://hub.tdgs.org", "0.2.0", nativeScreens = true)
            .single { it.option == ServerOption.NativeScreens }
        val off = serverOptionEntries("https://hub.tdgs.org", "0.2.0", nativeScreens = false)
            .single { it.option == ServerOption.NativeScreens }

        assertTrue(on.row.selected)
        assertFalse(off.row.selected)
        assertEquals("On. The shell opens the native home and player.", on.row.detail)
        // Off is the WebView UI, and it applies immediately: the shell re-routes the screen the viewer is on.
        assertEquals("Off. Every screen is the web page again, starting with this one.", off.row.detail)
    }

    // ------------------------------------------------------------------ bottom bar

    @Test
    fun `unset slots read as the shell's four defaults`() {
        val slots = restoredSlots(List(4) { null })

        assertEquals(listOf("/", "/today", "/news", "/memes"), slots)
        val entries = slotEntries(slots)
        assertEquals(listOf("Watch", "The Front Page", "The Wire", "Meme Radar"), entries.map { it.row.title })
        assertEquals(listOf("Button 1", "Button 2", "Button 3", "Button 4"), entries.map { it.row.detail })
        assertEquals(listOf(0, 1, 2, 3), entries.map { it.slot })
    }

    @Test
    fun `a saved slot list is restored before it is shown`() {
        // The same guard the shell applies: a stale path cannot become a dead picker row.
        val slots = restoredSlots(listOf("/", "/gone", "/news", null))

        assertEquals(listOf("/", "/today", "/news", "/memes"), slots)
    }

    @Test
    fun `every row is named after its destination, and The Screen reads Watch`() {
        val entries = slotEntries(listOf("/music", "/", "/shorts", "/jellyfin"))

        assertEquals(listOf("The Jukebox", "Watch", "The Scroll", "The Marquee"), entries.map { it.row.title })
        assertEquals(listOf("music", "tv", "play", "screen"), entries.map { it.row.icon })
    }

    @Test
    fun `the picker has a title and a button number for each slot`() {
        assertEquals("Button 1", buttonLabel(0))
        assertEquals("Button 4", buttonLabel(3))
    }

    @Test
    fun `picking a destination swaps it with the button that had it`() {
        // The sheet's own write path, through the app's navigation rule (`Navigation.replace`).
        val paths = Navigation.restore(listOf("/", "/today", "/news", "/memes").toTypedArray())
        Navigation.replace(paths, 1, "/news")

        assertEquals(listOf("/", "/news", "/today", "/memes"), paths.toList())
    }

    @Test
    fun `the picker offers every destination but Alerts`() {
        // `Navigation.choices()`: Alerts is reachable from the bell, so it is not a shortcut choice.
        val titles = featureSections(Navigation.choices(), "/")
            .flatMap { section -> section.features.map { it.feature.title } }

        assertFalse(titles.contains("Alerts"))
        assertTrue(titles.contains("Meme Radar"))
        assertEquals(Feature.ALL.size - 1, titles.size)
    }

    // ------------------------------------------------------------------ start page

    @Test
    fun `the start-page button names the landing page, or The Screen when it is unset or stale`() {
        assertEquals("Start page: The Screen", landingButtonLabel("/"))
        assertEquals("Start page: The Jukebox", landingButtonLabel("/music"))
        assertEquals("Start page: The Screen", landingButtonLabel("/gone"))
        assertEquals("Start page: The Screen", landingButtonLabel(""))
    }

    @Test
    fun `the start-page toast is the Java's sentence`() {
        assertEquals("The Hub will open on The Jukebox", landingToast("The Jukebox"))
    }

    @Test
    fun `the start-page picker marks the current landing page`() {
        val selected = featureSections(Feature.ALL, "/music")
            .flatMap { it.features }
            .filter { it.selected }

        assertEquals(listOf("The Jukebox"), selected.map { it.feature.title })
    }

    @Test
    fun `the start-page picker includes the page the menu hides`() {
        val titles = featureSections(Feature.ALL, "/")
            .flatMap { section -> section.features.map { it.feature.title } }

        assertTrue(titles.contains("Meme Radar"))
        assertTrue(titles.contains("Alerts"))
    }

    // ------------------------------------------------------------------ search

    @Test
    fun `the search path encodes what the viewer typed`() {
        assertEquals("/find?q=cats", searchPath("cats"))
        assertEquals("/find?q=cats", searchPath("  cats  "))
        assertEquals("/find?q=cats%20and%20dogs", searchPath("cats and dogs"))
        assertEquals("/find?q=a%26b", searchPath("a&b"))
        assertEquals("/find?q=%23", searchPath("#"))
    }

    // ------------------------------------------------------------------ share and browser

    @Test
    fun `the shared address is the page's own when it belongs to the server`() {
        assertEquals(
            "https://hub.tdgs.org/news/one",
            pageLocation("https://hub.tdgs.org/news/one", "https://hub.tdgs.org"),
        )
    }

    @Test
    fun `the shared address falls back to the server root`() {
        // `pageUrl()`: a page that navigated elsewhere, or none at all, never leaks a foreign address.
        assertEquals("https://hub.tdgs.org/", pageLocation(null, "https://hub.tdgs.org"))
        assertEquals("https://hub.tdgs.org/", pageLocation("", "https://hub.tdgs.org"))
        assertEquals("https://hub.tdgs.org/", pageLocation("https://evil.test/x", "https://hub.tdgs.org"))
        assertEquals(
            "https://hub.tdgs.org/",
            pageLocation("http://hub.tdgs.org/x", "https://hub.tdgs.org"),
        )
    }
}
