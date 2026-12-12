package org.watchcraft.android.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.Feature
import org.watchcraft.android.app.Settings

/**
 * What the shell makes of this device's settings: which four buttons, which one is lit, which page it
 * opens on, and whether it can open a page at all.
 *
 * These are the rules the old shell held inline (`MainActivity.shortcutPaths`, `updateLocation`,
 * `landing`, `onCreate`), so they are pinned here rather than discovered on a television.
 */
class ShellConfigTest {

    private fun settings(
        server: String = "https://hub.tdgs.org",
        httpAllowed: Boolean = false,
        landing: String = "/",
        slots: List<String?> = List(4) { null },
    ) = Settings(server = server, httpAllowed = httpAllowed, landing = landing, navSlots = slots)

    @Test
    fun `unset slots become the shell's defaults`() {
        val destinations = navDestinations(settings())
        assertEquals(listOf("/", "/today", "/news", "/memes"), destinations.map { it.path })
        assertEquals(listOf("The Screen", "The Front Page", "The Wire", "Meme Radar"), destinations.map { it.label })
        assertEquals(listOf("tv", "today", "news", "smile"), destinations.map { it.icon })
    }

    @Test
    fun `a saved slot is kept`() {
        val destinations = navDestinations(settings(slots = listOf("/", "/music", "/boards", "/memes")))
        assertEquals(listOf("/", "/music", "/boards", "/memes"), destinations.map { it.path })
    }

    @Test
    fun `a stale path cannot become a dead button`() {
        // A path from an older release, or a hand-edited one, is replaced from the defaults instead.
        val destinations = navDestinations(settings(slots = listOf("/", "/gone", "/news", null)))
        assertEquals(listOf("/", "/today", "/news", "/memes"), destinations.map { it.path })
    }

    @Test
    fun `a duplicate slot is resolved instead of lighting two tabs`() {
        val destinations = navDestinations(settings(slots = listOf("/", "/news", "/news", "/memes")))
        assertEquals(listOf("/", "/news", "/today", "/memes"), destinations.map { it.path })
    }

    @Test
    fun `the first slot is lit for every watch page`() {
        val slots = listOf("/", "/today", "/news", "/memes")
        for (path in listOf("/", "/tv", "/watch/9fA", "/category/42", "/channel/x", "/shorts", "/music", "/jellyfin/item/1")) {
            assertEquals(path, 0, selectedSlot(path, slots))
        }
    }

    @Test
    fun `the slot containing the page is lit`() {
        val slots = listOf("/", "/today", "/news", "/memes")
        assertEquals(1, selectedSlot("/today", slots))
        assertEquals(2, selectedSlot("/news", slots))
        // `Navigation.matches` also covers the pages under a destination.
        assertEquals(2, selectedSlot("/news/2026/one-story", slots))
    }

    @Test
    fun `playlists count as a watch page`() {
        // `MainActivity.java:398`: `?tab=categories` is reached from the Watch menu, so the Watch slot stays
        // lit even when `/settings` has a slot of its own.
        val slots = listOf("/", "/settings", "/news", "/memes")
        assertEquals(0, selectedSlot("/settings?tab=categories", slots))
        assertEquals(1, selectedSlot("/settings", slots))
    }

    @Test
    fun `a page no slot contains leaves More selected`() {
        val slots = listOf("/", "/today", "/news", "/memes")
        assertEquals(4, selectedSlot("/boards", slots))
        assertEquals(4, selectedSlot("/settings", slots))
    }

    @Test
    fun `the saved start page is honoured only while it is a destination`() {
        assertEquals("/news", landingPath(settings(landing = "/news")))
        assertEquals("/", landingPath(settings(landing = "/")))
        assertEquals("/", landingPath(settings(landing = "https://elsewhere.example/")))
        assertEquals("/", landingPath(settings(landing = "/gone")))
    }

    @Test
    fun `a device without a server starts on setup`() {
        assertEquals(Route.Setup, startRoute(settings(server = "")))
        assertEquals(Route.Setup, startRoute(settings(server = "   ")))
        assertEquals(Route.Setup, startRoute(settings(server = "ftp://hub.tdgs.org")))
        assertEquals(Route.Setup, startRoute(settings(server = "http://hub.tdgs.org")))
    }

    @Test
    fun `a configured device starts on its start page`() {
        assertEquals(Route.Home, startRoute(settings(landing = "/")))
        assertEquals(Route.Web("/news"), startRoute(settings(landing = "/news")))
        // Declared, not shipped: the release cut leaves shorts to the WebView, so the start page opens the
        // web page instead of a placeholder screen.
        assertEquals(Route.Web("/shorts"), startRoute(settings(landing = "/shorts")))
    }

    @Test
    fun `back at the root returns to the start page, not to setup`() {
        assertEquals(Route.Home, landingRoute(settings(landing = "/")))
        assertEquals(Route.Web("/news"), landingRoute(settings(landing = "/news")))
    }

    @Test
    fun `with native screens off every destination is the page`() {
        // The kill switch has to give v0.1.29 back: not one native route may stay in the way.
        for (feature in Feature.ALL) {
            val route = routeFor(feature.path, nativeScreens = false)
            assertTrue("${feature.path} should be a page", route is Route.Web)
            assertEquals(feature.path, (route as Route.Web).path)
        }
        // A route's query travels with it: the kill switch must not drop a resume position.
        assertEquals(Route.Web("/watch/9fA"), routeFor("/watch/9fA", nativeScreens = false))
        assertEquals(Route.Web("/watch/9fA?t=42"), nativeRoute("/watch/9fA", "t=42", nativeScreens = false))
    }

    @Test
    fun `the kill switch keeps the start page and the setup screen`() {
        assertEquals(Route.Web("/"), startRoute(settings(landing = "/"), nativeScreens = false))
        assertEquals(Route.Web("/news"), startRoute(settings(landing = "/news"), nativeScreens = false))
        assertEquals(Route.Web("/"), landingRoute(settings(landing = "/"), nativeScreens = false))
        // No server is still no server: the address screen is not a page and the kill switch cannot fake one.
        assertEquals(Route.Setup, startRoute(settings(server = ""), nativeScreens = false))
    }

    @Test
    fun `the server address is normalised and migrated`() {
        assertEquals("https://hub.tdgs.org", canonicalServer(settings(server = "hub.tdgs.org")))
        assertEquals("https://hub.tdgs.org", canonicalServer(settings(server = " https://HUB.tdgs.org/ ")))
        assertEquals("https://hub.tdgs.org", canonicalServer(settings(server = "wc.tdgs.org")))
        assertEquals("http://hub.local", canonicalServer(settings(server = "http://hub.local", httpAllowed = true)))
        assertNull(canonicalServer(settings(server = "http://hub.local")))
        assertNull(canonicalServer(settings(server = "")))
    }
}
