package org.watchcraft.android.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The Back-stack vocabulary: every [Route] has one destination string, that string's pattern parses back
 * to the same route, and an argument never appears raw in the string.
 *
 * This is the half of the mapping the unit tests can reach without a device — `NavHost` decodes what
 * [Routes.destination] encodes with `Uri.decode` (`NavUriUtils.decode`), so the tests here pin the encoding
 * and the placeholders, not navigation-compose's own behaviour.
 */
class RoutesTest {

    @Test
    fun `every route has a destination string its pattern parses back`() {
        for (case in cases) {
            assertEquals("destination of ${case.route}", case.destination, Routes.destination(case.route))
            assertEquals(
                "pattern of ${case.route} parsed back",
                case.route,
                Routes.routeOf(case.pattern, case::argument),
            )
        }
    }

    @Test
    fun `no destination string leaves a placeholder behind`() {
        // A leftover `{t}` would be navigated to literally and land on nothing.
        for (case in cases) {
            assertFalse(case.destination, case.destination.contains('{'))
        }
    }

    @Test
    fun `an argument is percent-encoded, never a plus`() {
        // `Uri.decode` in navigation-compose does not know `+` as a space, so a `+` would arrive literally.
        assertEquals("a%20b", encode("a b"))
        assertEquals("a%2Fb", encode("a/b"))
        assertEquals("a%3Fb%23c", encode("a?b#c"))
        assertEquals("%C3%A9", encode("é"))
        assertEquals("A-Za-z_0.9~", encode("A-Za-z_0.9~"))
    }

    @Test
    fun `an awkward argument is encoded into the destination string`() {
        // Ids come from the server; a space or a slash must not be read as a route separator.
        assertEquals("web?path=%2Fa%20b%2Fc", Routes.destination(Route.Web("/a b/c")))
        assertEquals("category/a%2Fb", Routes.destination(Route.Category("a/b")))
        assertEquals("channel/a%20b", Routes.destination(Route.Channel("a b")))
    }

    @Test
    fun `an unregistered destination is no route`() {
        assertNull(Routes.routeOf(null) { null })
        assertNull(Routes.routeOf("") { null })
        assertNull(Routes.routeOf("news") { null })
    }

    @Test
    fun `a missing optional argument stays missing`() {
        val noPosition: (String) -> String? = { name -> if (name == "videoId") "9fA" else null }
        assertEquals(Route.Watch("9fA", null), Routes.routeOf(Patterns.Watch, noPosition))
        // An empty `t` is what the graph hands over for an absent query argument; a negative one is nonsense.
        assertEquals(Route.Watch("9fA", null), Routes.routeOf(Patterns.Watch) { name -> if (name == "t") "" else "9fA" })
        assertEquals(Route.Watch("9fA", null), Routes.routeOf(Patterns.Watch) { name -> if (name == "t") "-3" else "9fA" })
        assertEquals(Route.Watch("9fA", 42), Routes.routeOf(Patterns.Watch) { name -> if (name == "t") "42" else "9fA" })
        assertEquals(Route.Search(""), Routes.routeOf(Patterns.Search) { null })
    }

    private class Case(
        val route: Route,
        val pattern: String,
        val destination: String,
        val arguments: Map<String, String>,
    ) {
        fun argument(name: String): String? = arguments[name]
    }

    private val cases = listOf(
        Case(Route.Setup, Patterns.Setup, Patterns.Setup, emptyMap()),
        Case(Route.SignIn, Patterns.SignIn, Patterns.SignIn, emptyMap()),
        Case(Route.Profiles, Patterns.Profiles, Patterns.Profiles, emptyMap()),
        Case(Route.Home, Patterns.Home, Patterns.Home, emptyMap()),
        Case(Route.Shorts, Patterns.Shorts, Patterns.Shorts, emptyMap()),
        Case(Route.Music, Patterns.Music, Patterns.Music, emptyMap()),
        Case(Route.Jellyfin, Patterns.Jellyfin, Patterns.Jellyfin, emptyMap()),
        Case(Route.Category("42"), Patterns.Category, "category/42", mapOf("id" to "42")),
        Case(Route.Channel("dUnc"), Patterns.Channel, "channel/dUnc", mapOf("ref" to "dUnc")),
        Case(Route.Search("cats and dogs"), Patterns.Search, "search?q=cats%20and%20dogs", mapOf("q" to "cats and dogs")),
        Case(Route.Search(""), Patterns.Search, "search", mapOf("q" to "")),
        Case(Route.Watch("9fA"), Patterns.Watch, "watch/9fA", mapOf("videoId" to "9fA")),
        Case(Route.Watch("9fA", 42), Patterns.Watch, "watch/9fA?t=42", mapOf("videoId" to "9fA", "t" to "42")),
        Case(Route.JellyfinLibrary("lib-1"), Patterns.JellyfinLibrary, "jellyfin/library/lib-1", mapOf("id" to "lib-1")),
        Case(Route.JellyfinItem("item-1"), Patterns.JellyfinItem, "jellyfin/item/item-1", mapOf("id" to "item-1")),
        Case(Route.JellyfinPlay("item-1"), Patterns.JellyfinPlay, "jellyfin/play/item-1", mapOf("id" to "item-1")),
        Case(Route.JellyfinPlay("item-1", 30), Patterns.JellyfinPlay, "jellyfin/play/item-1?start=30", mapOf("id" to "item-1", "start" to "30")),
        Case(Route.Web("/news"), Patterns.Web, "web?path=%2Fnews", mapOf("path" to "/news")),
        Case(Route.Web("/find?q=cats"), Patterns.Web, "web?path=%2Ffind%3Fq%3Dcats", mapOf("path" to "/find?q=cats")),
        Case(Route.Web("/watcher#watch-updates"), Patterns.Web, "web?path=%2Fwatcher%23watch-updates", mapOf("path" to "/watcher#watch-updates")),
    )
}
