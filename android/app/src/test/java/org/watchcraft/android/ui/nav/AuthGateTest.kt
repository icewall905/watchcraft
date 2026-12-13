package org.watchcraft.android.ui.nav

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test
import org.watchcraft.android.data.ActiveProfile
import org.watchcraft.android.net.FakeCookieStore

/**
 * The gate's decision: which screens may load, and when a viewer belongs in the web's sign-in instead.
 *
 * [AuthGate.verdict] is a pure function of four values, so nothing here needs a `NavHost`, a `Composable` or
 * Android — the same values [HubAuthGate] reads from [ActiveProfile], which is what these tests drive through
 * [FakeCookieStore] for the cases the ticket names (open mode, one account, two accounts, no cookie, `401`).
 */
class AuthGateTest {

    private val server = "https://hub.example".toHttpUrl()
    private val store = FakeCookieStore()
    private val profile = ActiveProfile(store)

    private fun cookie(name: String, value: String) {
        store.setCookie(server, "$name=$value; Path=/")
    }

    private fun signIn(publicId: String, profileId: Long? = null) {
        cookie("wc_s_$publicId", "token-$publicId")
        if (profileId != null) cookie("wc_profile_$publicId", profileId.toString())
    }

    /** The verdict exactly as [HubAuthGate] asks for it, off the profiles object's current flows. */
    private fun verdict(route: Route?, fallbackProfileId: Long? = null): AuthVerdict {
        profile.bind("https://hub.example", fallbackProfileId)
        return now(route)
    }

    /** The same four values [HubAuthGate] collects, read without a re-bind: for a cookie planted mid-test. */
    private fun now(route: Route?): AuthVerdict = AuthGate.verdict(
        route = route,
        signedIn = profile.signedIn.value,
        profileId = profile.activeProfileId.value,
        unauthorized = profile.unauthorized.value,
    )

    // ---- open mode -------------------------------------------------------------------------------

    @Test
    fun `open mode shows the native home`() {
        // BT_AUTH=open: no account, so no session cookie and no profile cookie. The server picks its default
        // profile and the native screens are the whole app.
        assertEquals(AuthVerdict.Allow, verdict(Route.Home))
    }

    @Test
    fun `open mode with a migrated profile still shows the native home`() {
        assertEquals(AuthVerdict.Allow, verdict(Route.Home, fallbackProfileId = 12L))
    }

    // ---- accounts mode ---------------------------------------------------------------------------

    @Test
    fun `accounts mode with one account shows that account's home`() {
        signIn("acct1", profileId = 7L)
        assertEquals(AuthVerdict.Allow, verdict(Route.Home))
    }

    @Test
    fun `two accounts follow the active one`() {
        signIn("ada", profileId = 3L)
        signIn("bo", profileId = 9L)
        cookie("wc_active", "bo")
        assertEquals(AuthVerdict.Allow, verdict(Route.Home))
        assertEquals(9L, profile.activeProfileId.value)
    }

    @Test
    fun `a signed-in device with no profile cookie goes to the web welcome`() {
        // Accounts mode, a session, but the page has not picked a profile: nothing to shape a feed for.
        signIn("acct1")
        assertEquals(AuthVerdict.Welcome, verdict(Route.Home))
    }

    @Test
    fun `a remembered profile does not stand in for a missing one in accounts mode`() {
        // The fallback is for a device the web has not signed in yet; a profile id from another account would be
        // a 404, so the gate asks the page instead.
        signIn("acct1")
        assertEquals(AuthVerdict.Welcome, verdict(Route.Home, fallbackProfileId = 12L))
    }

    @Test
    fun `a profile picked in the web lets the native screen load on the next navigation`() {
        signIn("acct1")
        assertEquals(AuthVerdict.Welcome, verdict(Route.Home))

        // The page's profile picker ran; the shell re-reads the cookie when the next native route gains focus.
        cookie("wc_profile_acct1", "7")
        assertEquals(AuthVerdict.Allow, verdict(Route.Home))
        assertEquals(7L, profile.activeProfileId.value)
    }

    // ---- 401 -------------------------------------------------------------------------------------

    @Test
    fun `a 401 sends the viewer to the web welcome`() {
        signIn("acct1", profileId = 7L)
        profile.bind("https://hub.example", null)
        profile.markUnauthorized()
        assertEquals(AuthVerdict.Welcome, now(Route.Home))
    }

    @Test
    fun `a 401 gates every native screen, not only home`() {
        signIn("acct1", profileId = 7L)
        profile.bind("https://hub.example", null)
        profile.markUnauthorized()
        val routes = listOf(
            Route.Category("4"),
            Route.Channel("nasa"),
            Route.Search("moon"),
            Route.Watch("9fA", 42),
        )
        for (route in routes) assertEquals("401 on $route", AuthVerdict.Welcome, now(route))
    }

    @Test
    fun `signing in again releases the gate`() {
        signIn("acct1", profileId = 7L)
        profile.bind("https://hub.example", null)
        profile.markUnauthorized()
        // New session token, same account and profile: the cookie changed, so the gate tries again.
        cookie("wc_s_acct1", "token-acct1-again")
        assertEquals(AuthVerdict.Allow, verdict(Route.Home))
    }

    // ---- what the gate never touches -------------------------------------------------------------

    @Test
    fun `the address screen, the sign-in routes and the pages are never gated`() {
        signIn("acct1", profileId = 7L)
        profile.bind("https://hub.example", null)
        profile.markUnauthorized()
        val routes = listOf<Route?>(Route.Setup, Route.SignIn, Route.Profiles, Route.Web("/welcome"), null)
        for (route in routes) assertEquals("route $route", AuthVerdict.Allow, now(route))
    }

    @Test
    fun `the welcome route is the web sign-in page`() {
        assertEquals(Route.Web("/welcome"), AuthGate.Welcome)
    }
}
