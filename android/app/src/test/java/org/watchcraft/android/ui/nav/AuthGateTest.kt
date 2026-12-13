package org.watchcraft.android.ui.nav

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.watchcraft.android.data.ActiveProfile
import org.watchcraft.android.data.PageProfileHint
import org.watchcraft.android.net.FakeCookieStore

/**
 * The gate's decision: which screens may load, and when a viewer belongs on the page instead.
 *
 * [AuthGate.verdict] is a pure function of four values, so nothing here needs a `NavHost`, a `Composable` or
 * Android. The values come from [ActiveProfile] driven through [FakeCookieStore] and a fake [PageProfileHint],
 * which is the same pair of sources the device uses: accounts mode decides on the cookies, open mode on the page's
 * stored choice.
 */
class AuthGateTest {

    private val server = "https://hub.example".toHttpUrl()
    private val store = FakeCookieStore()
    private val profile = ActiveProfile(store, Dispatchers.Unconfined)
    private val hint = Hint()

    private fun cookie(name: String, value: String) {
        store.setCookie(server, "$name=$value; Path=/")
    }

    private fun signIn(publicId: String) {
        cookie("wc_s_$publicId", "token-$publicId")
    }

    /** The verdict exactly as [HubAuthGate] asks for it, after a [ActiveProfile.refresh] a route change does. */
    private suspend fun verdict(route: Route?, remembered: Long? = null): AuthVerdict {
        profile.attach(hint)
        profile.bind("https://hub.example", remembered)
        return AuthGate.verdict(
            route = route,
            signedIn = profile.signedIn.value,
            profileId = profile.activeProfileId.value,
            unauthorized = profile.unauthorized.value,
        )
    }

    /** The same four values read without re-binding: for a cookie planted mid-test. */
    private fun now(route: Route?): AuthVerdict = AuthGate.verdict(
        route = route,
        signedIn = profile.signedIn.value,
        profileId = profile.activeProfileId.value,
        unauthorized = profile.unauthorized.value,
    )

    // ---- open mode --------------------------------------------------------------------------------

    @Test
    fun `open mode sends a device with no known profile to the page`() = runTest {
        // No session and the page has not answered: the server would answer for its lowest-id profile, which on a
        // household with a second profile is somebody else's feed. The page is the only thing that can say.
        assertEquals(AuthVerdict.Welcome, verdict(Route.Home))
    }

    @Test
    fun `open mode with the page's profile shows the native screens`() = runTest {
        hint.value = 5
        assertEquals(AuthVerdict.Allow, verdict(Route.Home))
        assertEquals(5L, profile.activeProfileId.value)
    }

    @Test
    fun `open mode with a remembered profile and no page yet shows the native screens`() = runTest {
        assertEquals(AuthVerdict.Allow, verdict(Route.Home, remembered = 12))
    }

    @Test
    fun `a choice made in the page releases the gate on the next navigation`() = runTest {
        assertEquals(AuthVerdict.Welcome, verdict(Route.Home))

        hint.value = 7
        profile.refresh()

        assertEquals(AuthVerdict.Allow, now(Route.Home))
        assertEquals(7L, profile.activeProfileId.value)
    }

    // ---- accounts mode: the server's answer, so the gate does not look at a profile at all -------------

    @Test
    fun `accounts mode shows the screens without a profile header`() = runTest {
        // The app sends no `X-Profile-Id` here: `backend/bt/access.py:58-66` resolves it from the same cookies.
        signIn("acct1")
        cookie("wc_profile_acct1", "7")

        assertEquals(AuthVerdict.Allow, verdict(Route.Home))

        // The two jobs stay split: nothing to stamp on a request (so no `404 profile not found` can come back), and
        // still a profile to key the screens on (so a switch in the page refetches the rows).
        assertNull(profile.activeProfileId.value)
        assertEquals(7L, profile.profileKey.value)
    }

    @Test
    fun `two sessions and an unknown active cookie are not sent to the page`() = runTest {
        // The reviewer's case: `accounts.resolve` falls back to the first live session
        // (`backend/bt/accounts.py:149-161`), so the server serves; a client-side `singleOrNull()` used to make
        // this resolve to nothing and bounce a perfectly good session to the page.
        signIn("ada")
        signIn("bo")
        cookie("wc_active", "carol")
        cookie("wc_profile_ada", "3")
        cookie("wc_profile_bo", "9")

        assertEquals(AuthVerdict.Allow, verdict(Route.Home))

        // Same split, checked where it used to collapse: no header value, but a display key all the same. If
        // `activeProfileId` ever carries a profile in accounts mode again, this assertion fails.
        assertNull(profile.activeProfileId.value)
        assertEquals(3L, profile.profileKey.value)
    }

    @Test
    fun `accounts mode with no profile cookie still shows the screens`() = runTest {
        // The page has not picked a profile yet: the server falls back to the account's first one
        // (`backend/bt/access.py:64-65`), so there is nothing to gate.
        signIn("acct1")
        assertEquals(AuthVerdict.Allow, verdict(Route.Home))
    }

    // ---- 401 --------------------------------------------------------------------------------------

    @Test
    fun `a 401 sends the viewer to the page`() = runTest {
        signIn("acct1")
        profile.bind("https://hub.example", null)
        profile.markUnauthorized()
        assertEquals(AuthVerdict.Welcome, now(Route.Home))
    }

    @Test
    fun `a 401 gates every native screen, not only home`() = runTest {
        signIn("acct1")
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
    fun `signing in again releases the gate`() = runTest {
        signIn("acct1")
        profile.bind("https://hub.example", null)
        profile.markUnauthorized()
        // New session token, same account: the cookie changed, so the gate tries again.
        cookie("wc_s_acct1", "token-acct1-again")

        assertEquals(AuthVerdict.Allow, verdict(Route.Home))
    }

    @Test
    fun `a 401 in open mode also sends the viewer to the page`() = runTest {
        hint.value = 5
        profile.attach(hint)
        profile.bind("https://hub.example", null)
        profile.markUnauthorized()

        assertEquals(AuthVerdict.Welcome, now(Route.Home))
    }

    // ---- what the gate never touches -------------------------------------------------------------

    @Test
    fun `the address screen, the sign-in routes and the pages are never gated`() = runTest {
        signIn("acct1")
        profile.bind("https://hub.example", null)
        profile.markUnauthorized()
        val routes = listOf<Route?>(Route.Setup, Route.SignIn, Route.Profiles, AuthGate.Welcome, null)
        for (route in routes) assertEquals("route $route", AuthVerdict.Allow, now(route))
    }

    @Test
    fun `the welcome route is the page's front door, not the setup wizard`() {
        // The web renders its login on any page when signed out and its profile picker as an overlay
        // (`frontend/src/routes/+layout.svelte:119-146`); `/welcome` is the first-run wizard.
        assertEquals(Route.Web("/"), AuthGate.Welcome)
    }

    /** What the page would answer, set by a test. */
    private class Hint(var value: Long? = null) : PageProfileHint {
        override suspend fun read(): Long? = value
    }
}
