package org.watchcraft.android.ui.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The native-route interception seam, decided without an Android WebView.
 *
 * `decideWebRequest` is the whole of `shouldOverrideUrlLoading`'s policy; `ServiceClient` only unwraps
 * `WebResourceRequest` into [WebLoadRequest] and applies the answer. N-07's mapper arrives later as a
 * [NativeRouteGate]; until then [NativeRouteGate.WebOnly] is what ships, and the kill switch has to make the
 * decision independent of the mapper entirely.
 */
class WebRequestPolicyTest {

    private val server = "https://hub.tdgs.org"

    /** A stand-in for N-07's `WebRouteMapper`, recording what it was asked. */
    private class FakeGate(private val native: Set<String>) : NativeRouteGate {
        val asked = mutableListOf<String>()
        override fun isNative(path: String): Boolean {
            asked += path
            return path in native
        }
    }

    private fun decide(
        url: String,
        gate: NativeRouteGate,
        nativeScreens: Boolean = true,
        mainFrame: Boolean = true,
        gesture: Boolean = false,
        page: String? = "$server/news",
    ): WebRequestDecision = decideWebRequest(
        request = WebLoadRequest(url = url, mainFrame = mainFrame, gesture = gesture),
        server = server,
        nativeScreens = nativeScreens,
        gate = gate,
        currentPageUrl = page,
    )

    @Test
    fun `a same-origin path with a native screen is navigated natively`() {
        val gate = FakeGate(setOf("/watch/abc"))

        val decision = decide("$server/watch/abc", gate)

        assertEquals(WebRequestDecision.NavigateNative(path = "/watch/abc", url = "$server/watch/abc"), decision)
    }

    @Test
    fun `the gate is asked about the path without the query, and the navigation keeps the query`() {
        val gate = FakeGate(setOf("/watch/abc"))

        val decision = decide("$server/watch/abc?t=42", gate)

        assertEquals(listOf("/watch/abc"), gate.asked.toList())
        assertEquals(
            WebRequestDecision.NavigateNative(path = "/watch/abc", url = "$server/watch/abc?t=42"),
            decision,
        )
    }

    @Test
    fun `a bare origin is offered to the gate as the home route`() {
        val gate = FakeGate(setOf("/"))

        val decision = decide(server, gate, page = "$server/news")

        assertEquals(listOf("/"), gate.asked.toList())
        assertTrue(decision is WebRequestDecision.NavigateNative)
    }

    @Test
    fun `a route-table mapper drives the interception`() {
        // Shaped like N-07's WebRouteMapper: a small ordered table of prefixes, exactly the shape the seam
        // will receive. The point is that the WebView asks it about paths and obeys, nothing else.
        val mapper = NativeRouteGate { path ->
            listOf("/watch/", "/shorts", "/music", "/jellyfin/", "/settings").any { prefix -> path.startsWith(prefix) }
        }

        assertTrue(decide("$server/watch/abc", mapper) is WebRequestDecision.NavigateNative)
        assertTrue(decide("$server/settings?tab=categories", mapper) is WebRequestDecision.NavigateNative)
        assertEquals(WebRequestDecision.LoadInWebView, decide("$server/news/abc", mapper))
        // and with the kill switch off the same mapper changes nothing
        assertEquals(WebRequestDecision.LoadInWebView, decide("$server/watch/abc", mapper, nativeScreens = false))
    }

    @Test
    fun `a same-origin path without a native screen stays in the WebView`() {
        val gate = FakeGate(emptySet())

        val decision = decide("$server/news/some-story", gate)

        assertEquals(WebRequestDecision.LoadInWebView, decision)
    }

    @Test
    fun `the kill switch wins over the mapper and the gate is not even consulted`() {
        val gate = FakeGate(setOf("/watch/abc"))

        val decision = decide("$server/watch/abc", gate, nativeScreens = false)

        assertEquals(WebRequestDecision.LoadInWebView, decision)
        assertTrue("the kill switch must not depend on the mapper", gate.asked.isEmpty())
    }

    @Test
    fun `the default gate keeps everything in the WebView, as v0_1_29 did`() {
        val decision = decide(server + "/watch/abc", NativeRouteGate.WebOnly)

        assertEquals(WebRequestDecision.LoadInWebView, decision)
        assertFalse(NativeRouteGate.WebOnly.isNative("/watch/abc"))
    }

    @Test
    fun `sub-frame requests are never taken out of the WebView`() {
        val gate = FakeGate(setOf("/watch/abc"))

        val decision = decide("$server/watch/abc", gate, mainFrame = false)

        assertEquals(WebRequestDecision.LoadInWebView, decision)
        assertTrue(gate.asked.isEmpty())
    }

    @Test
    fun `another origin opens outside the app`() {
        val gate = FakeGate(setOf("/watch/abc"))

        val decision = decide("https://example.com/watch/abc", gate)

        assertEquals(WebRequestDecision.OpenExternal("https://example.com/watch/abc"), decision)
        assertTrue(gate.asked.isEmpty())
    }

    @Test
    fun `another port is another origin`() {
        val decision = decide("https://hub.tdgs.org:8443/news", FakeGate(setOf("/news")))

        assertEquals(WebRequestDecision.OpenExternal("https://hub.tdgs.org:8443/news"), decision)
    }

    @Test
    fun `the watcher scheme is consumed and acted on for a real click on its settings page`() {
        val decision = decide(
            url = "watchcraft-watcher://enable?endpoint=https%3A%2F%2Fhub.tdgs.org",
            gate = NativeRouteGate.WebOnly,
            gesture = true,
            page = "$server/settings?tab=watcher-notifications",
        )

        assertEquals(
            WebRequestDecision.WatcherLink(
                action = WatcherLinkAction.ENABLE,
                url = "watchcraft-watcher://enable?endpoint=https%3A%2F%2Fhub.tdgs.org",
            ),
            decision,
        )
    }

    @Test
    fun `the watcher scheme can disable`() {
        val decision = decide(
            url = "watchcraft-watcher://disable",
            gate = NativeRouteGate.WebOnly,
            gesture = true,
            page = "$server/settings?tab=watcher-notifications",
        )

        assertEquals(
            WebRequestDecision.WatcherLink(action = WatcherLinkAction.DISABLE, url = "watchcraft-watcher://disable"),
            decision,
        )
    }

    @Test
    fun `the watcher scheme is consumed but inert without a gesture`() {
        val decision = decide(
            url = "watchcraft-watcher://enable",
            gate = NativeRouteGate.WebOnly,
            gesture = false,
            page = "$server/settings?tab=watcher-notifications",
        )

        assertEquals(WebRequestDecision.WatcherLink(action = null, url = "watchcraft-watcher://enable"), decision)
    }

    @Test
    fun `the watcher scheme is inert away from its settings page`() {
        for (page in listOf("$server/settings", "$server/settings?tab=account", "$server/news", null)) {
            val decision = decide(
                url = "watchcraft-watcher://enable",
                gate = NativeRouteGate.WebOnly,
                gesture = true,
                page = page,
            )
            assertEquals(
                "page $page must not pair a Watcher",
                WebRequestDecision.WatcherLink(action = null, url = "watchcraft-watcher://enable"),
                decision,
            )
        }
    }

    @Test
    fun `the watcher scheme is inert on a plain http server`() {
        val decision = decideWebRequest(
            request = WebLoadRequest("watchcraft-watcher://enable", mainFrame = true, gesture = true),
            server = "http://hub.tdgs.org",
            nativeScreens = true,
            gate = NativeRouteGate.WebOnly,
            currentPageUrl = "http://hub.tdgs.org/settings?tab=watcher-notifications",
        )

        assertEquals(WebRequestDecision.WatcherLink(action = null, url = "watchcraft-watcher://enable"), decision)
    }

    @Test
    fun `the watcher scheme is not acted on from another origin's settings page`() {
        val decision = decide(
            url = "watchcraft-watcher://enable",
            gate = NativeRouteGate.WebOnly,
            gesture = true,
            page = "https://example.com/settings?tab=watcher-notifications",
        )

        assertEquals(WebRequestDecision.WatcherLink(action = null, url = "watchcraft-watcher://enable"), decision)
    }

    @Test
    fun `a watcher link with an unknown action is consumed and ignored`() {
        val decision = decide(
            url = "watchcraft-watcher://something-else",
            gate = NativeRouteGate.WebOnly,
            gesture = true,
            page = "$server/settings?tab=watcher-notifications",
        )

        assertEquals(WebRequestDecision.WatcherLink(action = null, url = "watchcraft-watcher://something-else"), decision)
    }

    @Test
    fun `currentLocationOf keeps the path and the encoded query`() {
        assertEquals("/find?q=cats", currentLocationOf("$server/find?q=cats"))
        assertEquals("/news", currentLocationOf("$server/news"))
        // `Uri.getPath()` is empty, not null, for a bare origin: the Java only replaced a *null* path, and
        // `updateLocation` therefore recorded "". The interception decision is what maps "" to the home route.
        assertEquals("", webPathOf(server))
        assertEquals("", currentLocationOf(server))
        assertEquals("/", webPathOf(server).ifEmpty { "/" })
        assertNull(rawQueryOf("$server/news"))
    }

    @Test
    fun `queryParameterOf is Uri getQueryParameter, first value and decoded`() {
        // `Uri.getQueryParameter` (`MainActivity.java:427`, `:463`): the first value wins, `%XX` is an octet,
        // and `+` is a space (`convertPlus = true`, i.e. `Uri.decode(value, true)` — what `URLDecoder` does).
        assertEquals(
            "https://ntfy.sh/wc_x",
            queryParameterOf("$server/settings?endpoint=https%3A%2F%2Fntfy.sh%2Fwc_x&since=42", "endpoint"),
        )
        assertEquals("42", queryParameterOf("$server/settings?endpoint=e&since=42", "since"))
        assertEquals("a b", queryParameterOf("$server/settings?q=a+b", "q"))
        assertEquals("first", queryParameterOf("$server/settings?tab=first&tab=second", "tab"))
        assertNull(queryParameterOf("$server/settings", "tab"))
        // The reader answers, the policy decides: `?tab=account` is a value, and only
        // `isWatcherNotificationSettings` turns it into "not the Watcher page".
        assertEquals("account", queryParameterOf("$server/settings?tab=account", "tab"))
        // A segment without `=` is not a parameter (the one departure from `Uri`, which answers "" there).
        assertNull(queryParameterOf("$server/settings?tab", "tab"))
    }

    @Test
    fun `isWatcherNotificationSettings needs both the page and the tab`() {
        assertTrue(isWatcherNotificationSettings("$server/settings?tab=watcher-notifications"))
        assertTrue(isWatcherNotificationSettings("$server/settings?tab=watcher-notifications&x=1"))
        assertFalse(isWatcherNotificationSettings("$server/settings"))
        assertFalse(isWatcherNotificationSettings("$server/settings?tab=account"))
        assertFalse(isWatcherNotificationSettings("$server/settings/other?tab=watcher-notifications"))
        assertFalse(isWatcherNotificationSettings("not a url"))
    }
}
