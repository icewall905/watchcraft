package org.watchcraft.android.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.watchcraft.android.net.FakeCookieStore

/**
 * Who is watching, as the WebView's cookies tell it.
 *
 * Every case here is one cookie jar the page can leave behind, written the way the page writes it: the session
 * cookies from `POST /auth/login` (`backend/bt/auth.py`), `wc_active` from `/auth/switch`, and the plain
 * `wc_profile_<account>` that `setProfileCookie` (`frontend/src/lib/api.ts:68`) sets on a profile switch. The
 * store is [FakeCookieStore], so this is the same reader the device uses — `CookieManager` behind
 * `WebViewCookieStore` — without Android.
 */
class ActiveProfileTest {

    private val server = "https://hub.example".toHttpUrl()
    private val store = FakeCookieStore()
    private var profile = ActiveProfile(store)

    @Before
    fun resetJar() {
        profile = ActiveProfile(store)
    }

    /** One `Set-Cookie`, as the page leaves it: name and value, scoped to the whole Hub. */
    private fun cookie(name: String, value: String) {
        store.setCookie(server, "$name=$value; Path=/")
    }

    /** A signed-in account: its session cookie and, when it has picked one, its profile cookie. */
    private fun signIn(publicId: String, profileId: Long? = null) {
        cookie("wc_s_$publicId", "token-$publicId")
        if (profileId != null) cookie("wc_profile_$publicId", profileId.toString())
    }

    private fun bind(fallback: Long? = null): ActiveProfile = profile.bind("https://hub.example", fallback)

    // ---- open mode: no account, no profile cookie ------------------------------------------------

    @Test
    fun `open mode has no session and no profile, and does not invent one`() {
        bind()
        assertNull(profile.activeProfileId.value)
        assertFalse(profile.signedIn.value)
    }

    @Test
    fun `open mode keeps the remembered profile as the header`() {
        // A device migrated from the old shell: DataStore knows a profile, the web app never wrote a cookie.
        bind(fallback = 12L)
        assertEquals(12L, profile.activeProfileId.value)
        assertFalse(profile.signedIn.value)
    }

    // ---- accounts mode ---------------------------------------------------------------------------

    @Test
    fun `accounts mode with one account reads that account's profile cookie`() {
        signIn("acct1", profileId = 7L)
        bind()
        assertEquals(7L, profile.activeProfileId.value)
        assertTrue(profile.signedIn.value)
    }

    @Test
    fun `accounts mode with one account is enough without the active cookie`() {
        // `wc_active` is written by /auth/login, but the reader must not depend on that order.
        signIn("acct1", profileId = 4L)
        bind()
        assertEquals(4L, profile.activeProfileId.value)
    }

    @Test
    fun `two accounts resolve to the profile of the active one`() {
        signIn("ada", profileId = 3L)
        signIn("bo", profileId = 9L)
        cookie("wc_active", "bo")
        bind()
        assertEquals(9L, profile.activeProfileId.value)
    }

    @Test
    fun `switching the active account switches the profile on the next refresh`() {
        signIn("ada", profileId = 3L)
        signIn("bo", profileId = 9L)
        cookie("wc_active", "ada")
        bind()
        assertEquals(3L, profile.activeProfileId.value)

        // The page's account switcher (`POST /auth/switch`) rewrites wc_active; no restart, no re-bind.
        cookie("wc_active", "bo")
        assertEquals("current() is the in-memory answer, not a cookie read", 3L, profile.current())
        assertEquals(9L, profile.refresh())
        assertEquals(9L, profile.activeProfileId.value)
    }

    @Test
    fun `a profile switched inside the page shows up on refresh`() {
        signIn("ada", profileId = 3L)
        bind()
        assertEquals(3L, profile.activeProfileId.value)

        cookie("wc_profile_ada", "8")
        assertEquals(8L, profile.refresh())
    }

    @Test
    fun `a leftover profile cookie of a signed-out account is ignored`() {
        // Signing out on the web drops wc_s_<account>; a wc_profile_ that outlives it must not be sent, because
        // the server would answer 404 for a profile the active account does not own.
        cookie("wc_profile_gone", "5")
        bind()
        assertNull(profile.activeProfileId.value)
        assertFalse(profile.signedIn.value)
    }

    @Test
    fun `a second account's profile is not used when only one account is signed in`() {
        signIn("ada", profileId = 3L)
        cookie("wc_profile_bo", "9")
        bind()
        assertEquals(3L, profile.activeProfileId.value)
    }

    @Test
    fun `a signed-in device answers from the cookie, never from the remembered profile`() {
        // Accounts mode: the remembered id may belong to another account, and a wrong X-Profile-Id is a 404 the
        // cookie exists to avoid.
        signIn("ada")
        bind(fallback = 2L)
        assertNull(profile.activeProfileId.value)
        assertTrue(profile.signedIn.value)
    }

    @Test
    fun `the remembered profile answers again once the web has signed the device out`() {
        signIn("ada")
        bind(fallback = 2L)
        // The page signed out (`POST /auth/logout` drops wc_s_<account>): no session, so no account to scope a
        // profile to, and the remembered value is what this device falls back to.
        store.setCookie(server, "wc_s_ada=; Path=/")
        assertEquals(2L, profile.refresh())
        assertFalse(profile.signedIn.value)
    }

    @Test
    fun `a value that is not a number is not sent`() {
        signIn("ada")
        cookie("wc_profile_ada", "not-a-profile")
        bind()
        assertNull(profile.activeProfileId.value)
    }

    @Test
    fun `the cookie of another origin is not read`() {
        store.setCookie("https://other.example".toHttpUrl(), "wc_profile_ada=6; Path=/")
        store.setCookie("https://other.example".toHttpUrl(), "wc_s_ada=tok; Path=/")
        bind()
        assertNull(profile.activeProfileId.value)
        assertFalse(profile.signedIn.value)
    }

    @Test
    fun `without a server the store is not asked and the fallback answers`() {
        signIn("ada", profileId = 3L)
        profile.bind(null, fallbackProfileId = 11L)
        assertEquals(11L, profile.activeProfileId.value)
        assertFalse(profile.signedIn.value)
    }

    // ---- 401 -------------------------------------------------------------------------------------

    @Test
    fun `a 401 is remembered until the web signs in again`() {
        signIn("ada", profileId = 3L)
        bind()
        profile.markUnauthorized()
        assertTrue(profile.unauthorized.value)

        // Still the same cookie: the session has not been rebuilt, so a retry must stay refused.
        profile.refresh()
        assertTrue(profile.unauthorized.value)

        // The page signs in again and picks the same profile: a new session token, same profile id.
        cookie("wc_s_ada", "token-ada-again")
        profile.refresh()
        assertFalse(profile.unauthorized.value)
        assertEquals(3L, profile.activeProfileId.value)
    }

    @Test
    fun `a new profile cookie releases a 401 too`() {
        signIn("ada", profileId = 3L)
        bind()
        profile.markUnauthorized()
        cookie("wc_profile_ada", "4")
        profile.refresh()
        assertFalse(profile.unauthorized.value)
        assertEquals(4L, profile.activeProfileId.value)
    }

    @Test
    fun `a 401 with no cookie at all is released by the first session cookie`() {
        bind()
        profile.markUnauthorized()
        assertTrue(profile.unauthorized.value)
        signIn("ada", profileId = 3L)
        profile.refresh()
        assertFalse(profile.unauthorized.value)
    }
}
