package org.watchcraft.android.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.Feature

/**
 * The route table, pinned. This is the test the 0.2.0 review runs first: every path the app can be
 * handed maps to the route the plan names, every route maps back to its path, and anything else is a
 * web page rather than a broken screen.
 *
 * `Feature.ALL` (`frontend/src/lib/navigation.ts` in Java form) is the list of top-level destinations
 * the shipped shell already offers, so it is the honest definition of "all paths in" — a destination
 * added there and forgotten here fails [every feature path maps to its route and back], not a device.
 */
class WebRouteMapperTest {

    /**
     * The whole shipped destination list, with the route each one is in this build.
     *
     * The four watch surfaces have native routes of their own; The Screen is [Route.Home]; every other
     * page is the WebView's (`Route.Web`), because the release cut leaves news, memes, boards, the
     * agent and settings to the web.
     */
    private val featureRoutes: Map<String, Route> = mapOf(
        "/" to Route.Home,
        "/shorts" to Route.Shorts,
        "/music" to Route.Music,
        "/jellyfin" to Route.Jellyfin,
        "/subscriptions" to Route.Web("/subscriptions"),
        "/today" to Route.Web("/today"),
        "/discover" to Route.Web("/discover"),
        "/news" to Route.Web("/news"),
        "/boards" to Route.Web("/boards"),
        "/common-room" to Route.Web("/common-room"),
        "/memes" to Route.Web("/memes"),
        "/library" to Route.Web("/library"),
        "/knowledge" to Route.Web("/knowledge"),
        "/briefings" to Route.Web("/briefings"),
        "/watcher" to Route.Web("/watcher"),
        "/alerts" to Route.Web("/alerts"),
        "/research" to Route.Web("/research"),
        "/scout-report" to Route.Web("/scout-report"),
        "/team" to Route.Web("/team"),
        "/curators" to Route.Web("/curators"),
        "/sources" to Route.Web("/sources"),
        "/agent" to Route.Web("/agent"),
        "/stats" to Route.Web("/stats"),
        "/settings" to Route.Web("/settings"),
    )

    @Test
    fun `every feature path maps to its route and back`() {
        for (feature in Feature.ALL) {
            val expected = featureRoutes.getValue(feature.path)
            val route = WebRouteMapper.toRoute(feature.path)
            assertEquals("toRoute(${feature.path})", expected, route)
            assertEquals("toPath(toRoute(${feature.path}))", feature.path, WebRouteMapper.toPath(route))
        }
        assertEquals(
            "the shipped destination list changed: add the new path above and decide where it lands",
            Feature.ALL.map { it.path }.toSet(),
            featureRoutes.keys,
        )
    }

    @Test
    fun `detail paths carry their arguments`() {
        assertEquals(Route.Category("42"), WebRouteMapper.toRoute("/category/42"))
        assertEquals(Route.Channel("dUnc"), WebRouteMapper.toRoute("/channel/dUnc"))
        assertEquals(Route.JellyfinLibrary("lib-1"), WebRouteMapper.toRoute("/jellyfin/library/lib-1"))
        assertEquals(Route.JellyfinItem("item-1"), WebRouteMapper.toRoute("/jellyfin/item/item-1"))
        assertEquals(Route.JellyfinPlay("item-1"), WebRouteMapper.toRoute("/jellyfin/play/item-1"))
        assertEquals(Route.Watch("9fA_b-c"), WebRouteMapper.toRoute("/watch/9fA_b-c"))
    }

    @Test
    fun `detail paths map back to themselves`() {
        for (path in listOf(
            "/category/42",
            "/channel/dUnc",
            "/jellyfin/library/lib-1",
            "/jellyfin/item/item-1",
            "/jellyfin/play/item-1",
            "/watch/9fA_b-c",
        )) {
            assertEquals(path, WebRouteMapper.toPath(WebRouteMapper.toRoute(path)))
        }
    }

    @Test
    fun `watch reads the resume position`() {
        assertEquals(Route.Watch("9fA", 42), WebRouteMapper.toRoute("/watch/9fA", "t=42"))
        assertEquals("/watch/9fA?t=42", WebRouteMapper.toPath(Route.Watch("9fA", 42)))
    }

    @Test
    fun `the marquee player reads its start and is native`() {
        assertEquals(Route.JellyfinPlay("item-1", 0), WebRouteMapper.toRoute("/jellyfin/play/item-1", "start=0"))
        assertEquals(Route.JellyfinPlay("item-1", 90), WebRouteMapper.toRoute("/jellyfin/play/item-1", "start=90.5"))
        assertEquals("/jellyfin/play/item-1?start=90", WebRouteMapper.toPath(Route.JellyfinPlay("item-1", 90)))
        assertEquals(Route.JellyfinPlay("item-1", 0), WebRouteMapper.destination("/jellyfin/play/item-1", "start=0"))
        assertTrue(WebRouteMapper.isNative("/jellyfin/play/item-1"))
    }

    @Test
    fun `a resume position that is not a number is ignored`() {
        // A hand-edited or truncated link still plays from the start instead of failing the route.
        assertEquals(Route.Watch("9fA", null), WebRouteMapper.toRoute("/watch/9fA", "t=soon"))
        assertEquals(Route.Watch("9fA", null), WebRouteMapper.toRoute("/watch/9fA", "t=-3"))
        assertEquals("/watch/9fA", WebRouteMapper.toPath(Route.Watch("9fA", null)))
    }

    @Test
    fun `search carries the words the user typed`() {
        assertEquals(Route.Search("cats and dogs"), WebRouteMapper.toRoute("/find", "q=cats+and+dogs"))
        assertEquals(Route.Search("cats and dogs"), WebRouteMapper.toRoute("/find", "q=cats%20and%20dogs"))
        assertEquals("/find?q=cats%20and%20dogs", WebRouteMapper.toPath(Route.Search("cats and dogs")))
    }

    @Test
    fun `search with no words is the bare screen`() {
        assertEquals(Route.Search(""), WebRouteMapper.toRoute("/find"))
        assertEquals("/find", WebRouteMapper.toPath(Route.Search("")))
    }

    @Test
    fun `an unknown path is a web page and keeps everything it was given`() {
        assertEquals(Route.Web("/item/xyz"), WebRouteMapper.toRoute("/item/xyz", null))
        assertEquals(Route.Web("/news?page=2"), WebRouteMapper.toRoute("/news", "page=2"))
        assertEquals("/item/xyz?ref=home", WebRouteMapper.toPath(Route.Web("/item/xyz?ref=home")))
    }

    @Test
    fun `the watcher notification link keeps its fragment`() {
        // `MainActivity.java:80`: the notification opens `/watcher#watch-updates`, and the anchor is what
        // scrolls the web page to the updates tab.
        assertEquals(Route.Web("/watcher#watch-updates"), WebRouteMapper.toRoute("/watcher#watch-updates"))
    }

    @Test
    fun `a path this build does not draw natively still opens its web page`() {
        // Declared routes that the 0.2.0 cut leaves to the web: mapped, but not shipped.
        assertFalse(WebRouteMapper.isNative("/shorts"))
        assertFalse(WebRouteMapper.isNative("/music"))
        assertFalse(WebRouteMapper.isNative("/jellyfin/item/1"))
        assertFalse(WebRouteMapper.isNative("/category/42"))
        assertEquals(Route.Web("/shorts"), WebRouteMapper.destination("/shorts"))
        assertEquals(Route.Web("/music"), WebRouteMapper.destination("/music"))
        assertEquals(Route.Web("/jellyfin/library/7"), WebRouteMapper.destination("/jellyfin/library/7"))
    }

    @Test
    fun `the home screen and the player are native in this build`() {
        assertTrue(WebRouteMapper.isNative("/"))
        assertTrue(WebRouteMapper.isNative("/watch/9fA"))
        assertEquals(Route.Home, WebRouteMapper.destination("/"))
        assertEquals(Route.Watch("9fA", 42), WebRouteMapper.destination("/watch/9fA", "t=42"))
    }

    @Test
    fun `the web page is never native`() {
        assertFalse(WebRouteMapper.isNative("/news"))
        assertFalse(WebRouteMapper.isNative("/welcome"))
        assertEquals(Route.Web("/news"), WebRouteMapper.destination("/news"))
        assertEquals(Route.Web("/welcome"), WebRouteMapper.destination("/welcome"))
    }

    @Test
    fun `a partly matching path is a web page`() {
        // The native routes own one segment, exactly: a deeper path is a page of its own on the web.
        for (path in listOf("/category", "/category/", "/category/a/b", "/watch", "/watch/", "/watch/a/b", "/shorts/x", "/music/x")) {
            assertFalse(path, WebRouteMapper.isNative(path))
            assertEquals(path, WebRouteMapper.toPath(WebRouteMapper.toRoute(path)))
        }
    }

    @Test
    fun `the kill switch turns every path into its page`() {
        // `webRoute` is what the shell uses with "Native screens" off: the page, whatever owns the path.
        assertEquals(Route.Web("/"), WebRouteMapper.webRoute("/"))
        assertEquals(Route.Web("/watch/9fA?t=42"), WebRouteMapper.webRoute("/watch/9fA", "t=42"))
        assertEquals(Route.Web("/find?q=cats"), WebRouteMapper.webRoute("/find?q=cats"))
        assertEquals(Route.Web("/news"), WebRouteMapper.webRoute("/news"))
        // A page keeps the fragment a notification link needs; a native route has none to keep.
        assertEquals(Route.Web("/watcher#watch-updates"), WebRouteMapper.webRoute("/watcher#watch-updates"))
        assertEquals(Route.Web("/jellyfin/library/7"), WebRouteMapper.webRoute("/jellyfin/library/7"))
    }

    @Test
    fun `shell states have no web page`() {
        assertNull(WebRouteMapper.toPath(Route.Setup))
        assertNull(WebRouteMapper.toPath(Route.SignIn))
        assertNull(WebRouteMapper.toPath(Route.Profiles))
    }

    @Test
    fun `an empty path is the home screen`() {
        // `MainActivity.updateLocation` treated a missing path as `/`; a restored entry can arrive empty.
        assertEquals(Route.Home, WebRouteMapper.toRoute(null))
        assertEquals(Route.Home, WebRouteMapper.toRoute(""))
        assertEquals(Route.Home, WebRouteMapper.toRoute("   "))
    }

    @Test
    fun `a path without a leading slash is read as one`() {
        assertEquals(Route.Home, WebRouteMapper.toRoute("/"))
        assertEquals(Route.Web("/news"), WebRouteMapper.toRoute("news"))
    }

    @Test
    fun `every native route in this build has a destination the graph recognises`() {
        // The shell navigates by `destination`, and the graph parses the string it produced — the pair
        // has to agree for the screens this build actually ships (N-08's link interception relies on it).
        val cases = listOf("/" to null, "/watch/9fA" to "t=42")
        for ((path, query) in cases) {
            val route = WebRouteMapper.destination(path, query)
            assertTrue("$path should be native in this build", WebRouteMapper.isNative(path))
            assertEquals("$path round trip", route, WebRouteMapper.toRoute(WebRouteMapper.toPath(route)))
        }
    }
}
