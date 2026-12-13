package org.watchcraft.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.watchcraft.android.net.CookieStore
import org.watchcraft.android.net.FakeCookieStore
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Who is watching, from the two places the answer actually lives.
 *
 * Accounts mode: the server resolves it from the cookies (`backend/bt/access.py:58-66`), so the app sends no
 * `X-Profile-Id` at all — the tests below pin "no header" for every cookie shape an account can leave behind,
 * including the two-sessions case that used to resolve to `null` and bounce the viewer to the page.
 *
 * Open mode: the page's `localStorage['bt.profile']` through [PageProfileHint], with `Settings.activeProfileId`
 * (passed to [ActiveProfile.bind]) as what a launch remembers from the last time the page answered. The hint is a
 * fake here, so both halves are the same code the device runs, without a WebView.
 */
class ActiveProfileTest {

    private val server = "https://hub.example".toHttpUrl()
    private val store = FakeCookieStore()
    private val hint = FakeHint()

    @Before
    fun reset() {
        hint.value = null
        hint.reads = 0
    }

    private fun profile(): ActiveProfile = ActiveProfile(store, Dispatchers.Unconfined).also { it.attach(hint) }

    /** One `Set-Cookie`, as the page leaves it: name and value, scoped to the whole Hub. */
    private fun cookie(name: String, value: String) {
        store.setCookie(server, "$name=$value; Path=/")
    }

    private fun signIn(publicId: String) {
        cookie("wc_s_$publicId", "token-$publicId")
    }

    // ---- accounts mode: the server's answer, so no header from here -----------------------------------

    @Test
    fun `an account signed in sends no profile header but does key the screens`() = runTest {
        // The split this class exists for: the header stays empty (the server resolves it), and the display key is
        // the profile the page picked, so the home view model and the feed cache are per profile.
        signIn("acct1")
        cookie("wc_profile_acct1", "7")

        val profile = profile().bind("https://hub.example", null)

        assertNull(profile.activeProfileId.value)
        assertEquals(7L, profile.profileKey.value)
        assertTrue(profile.signedIn.value)
    }

    @Test
    fun `the active account decides which profile key the screens get`() = runTest {
        signIn("ada")
        signIn("bo")
        cookie("wc_profile_ada", "3")
        cookie("wc_profile_bo", "9")
        cookie("wc_active", "bo")

        val profile = profile().bind("https://hub.example", null)

        assertNull(profile.activeProfileId.value)
        assertEquals(9L, profile.profileKey.value)
    }

    @Test
    fun `an unknown active cookie keys by the first session, as the server would`() = runTest {
        // `accounts.resolve` (`backend/bt/accounts.py:149-161`) falls through to the first live session in jar
        // order; the client cannot check validity, so it mirrors the order — for a cache key, which is all this is.
        signIn("ada")
        signIn("bo")
        cookie("wc_active", "carol")
        cookie("wc_profile_ada", "3")
        cookie("wc_profile_bo", "9")

        val profile = profile().bind("https://hub.example", null)

        assertNull(profile.activeProfileId.value)
        assertEquals(3L, profile.profileKey.value)
    }


    @Test
    fun `the page's hint is not consulted in accounts mode`() = runTest {
        signIn("acct1")
        hint.value = 5

        val profile = profile().bind("https://hub.example", null)

        assertEquals(0, hint.reads)
        assertNull(profile.activeProfileId.value)
        assertNull(profile.profileKey.value)
        assertNull(profile.pageProfile.value)
    }

    @Test
    fun `a remembered profile is not stamped onto an account`() = runTest {
        signIn("acct1")

        val profile = profile().bind("https://hub.example", rememberedProfileId = 12)

        assertNull(profile.activeProfileId.value)
    }

    // ---- open mode: the page's choice, read through the bridge ---------------------------------------

    @Test
    fun `open mode with no page yet knows no profile`() = runTest {
        // No session cookie and no hint: the server would answer for its lowest-id profile. The app must say it
        // does not know rather than send a guess (`AuthGate` keeps native screens shut in this state).
        val profile = profile().bind("https://hub.example", null)

        assertNull(profile.activeProfileId.value)
        assertFalse(profile.signedIn.value)
        assertNull(profile.pageProfile.value)
    }

    @Test
    fun `open mode sends the profile the page stores, and keys on the same value`() = runTest {
        hint.value = 5

        val profile = profile().bind("https://hub.example", null)

        assertEquals(5L, profile.activeProfileId.value)
        assertEquals(5L, profile.profileKey.value)
        assertEquals(5L, profile.pageProfile.value)
        assertFalse(profile.signedIn.value)
    }

    @Test
    fun `open mode without a page falls back to the remembered profile`() = runTest {
        // A later launch: the WebView has not been created yet, but the page's choice was remembered.
        val profile = profile().bind("https://hub.example", rememberedProfileId = 12)

        assertEquals(12L, profile.activeProfileId.value)
        assertNull(profile.pageProfile.value)
    }

    @Test
    fun `the page beats the remembered profile once it answers`() = runTest {
        val profile = profile().bind("https://hub.example", rememberedProfileId = 12)
        assertEquals(12L, profile.activeProfileId.value)

        hint.value = 5
        assertEquals(5L, profile.refresh())
        assertEquals(5L, profile.pageProfile.value)
    }

    @Test
    fun `a choice made in the page shows up on the next refresh`() = runTest {
        hint.value = 5
        val profile = profile().bind("https://hub.example", null)
        assertEquals(5L, profile.activeProfileId.value)

        hint.value = 8
        assertEquals("current() is the in-memory answer, not a read", 5L, profile.current())
        assertEquals(8L, profile.refresh())
        assertEquals(8L, profile.activeProfileId.value)
    }

    @Test
    fun `attaching nothing is the same as not knowing`() = runTest {
        val profile = ActiveProfile(store, Dispatchers.Unconfined)
        profile.attach(null)
        profile.attach(PageProfileHint.None)

        assertNull(profile.bind("https://hub.example", null).activeProfileId.value)
    }

    @Test
    fun `a hint that throws is no hint, not a crash`() = runTest {
        val broken = PageProfileHint { error("the page died") }
        val profile = ActiveProfile(store, Dispatchers.Unconfined)
        profile.attach(broken)

        assertNull(profile.bind("https://hub.example", null).activeProfileId.value)
    }

    @Test
    fun `without a server nothing is read and the remembered profile answers`() = runTest {
        signIn("ada")
        hint.value = 3

        val profile = profile().bind(null, rememberedProfileId = 11)

        assertEquals(11L, profile.activeProfileId.value)
        assertFalse(profile.signedIn.value)
    }

    // ---- attaching a page, from two compositions ----------------------------------------------------

    @Test
    fun `a stale dispose does not clear the reader a newer composition installed`() = runTest {
        // Two `DisposableEffect`s can overlap when an activity is re-created: the old one's dispose arrives after the
        // new one attached. Clearing unconditionally would leave open mode with no hint and strand the viewer on the
        // page; detaching by identity makes the old dispose a no-op.
        val profile = ActiveProfile(store, Dispatchers.Unconfined)
        val current = FakeHint(value = 5)
        val stale = FakeHint(value = 9)

        profile.attach(stale)
        val installed = profile.attach(current)
        profile.detach(stale)

        assertEquals(5L, profile.bind("https://hub.example", null).activeProfileId.value)
        assertEquals("the installed reader is still the one in use", 5L, profile.refresh())

        profile.detach(installed)
        assertNull(profile.refresh())
    }

    @Test
    fun `a page that never answers does not stall the refresh`() = runTest {
        // `evaluateJavascript` drops its callback when the view is destroyed or the renderer is gone; without a
        // budget the gate would keep stale values for the life of the process.
        val silent = PageProfileHint { awaitCancellation() }
        val profile = ActiveProfile(store, StandardTestDispatcher(testScheduler))
        profile.attach(silent)

        profile.bind("https://hub.example", rememberedProfileId = 12)

        // It returned instead of hanging, and answered with what the device remembered.
        assertEquals(12L, profile.activeProfileId.value)
        assertNull(profile.pageProfile.value)
    }

    // ---- 401 ----------------------------------------------------------------------------------------

    @Test
    fun `a 401 is remembered until the page signs in again`() = runTest {
        signIn("ada")
        val profile = profile().bind("https://hub.example", null)
        profile.markUnauthorized()
        assertTrue(profile.unauthorized.value)

        // Still the same cookie: the session has not been rebuilt, so a retry must stay refused.
        profile.refresh()
        assertTrue(profile.unauthorized.value)

        // The page signs in again: a new session token is what says the refusal is over.
        cookie("wc_s_ada", "token-ada-again")
        profile.refresh()
        assertFalse(profile.unauthorized.value)
    }

    @Test
    fun `a 401 with no cookie at all is released by the first session cookie`() = runTest {
        val profile = profile().bind("https://hub.example", null)
        profile.markUnauthorized()
        assertTrue(profile.unauthorized.value)

        signIn("ada")
        profile.refresh()

        assertFalse(profile.unauthorized.value)
    }

    // ---- the review's S2: reading happens off the caller's thread -----------------------------------

    @Test
    fun `the cookie store is read on the injected dispatcher`() = runTest {
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "active-profile-io") }
        try {
            val thread = AtomicReference<String>()
            val watched = object : CookieStore {
                override fun cookieHeader(url: HttpUrl): String? {
                    thread.set(Thread.currentThread().name)
                    return null
                }

                override fun setCookie(url: HttpUrl, setCookie: String) = Unit

                override fun flush() = Unit
            }
            val io = executor.asCoroutineDispatcher()
            val profile = ActiveProfile(watched, io)

            profile.bind("https://hub.example", null)

            assertEquals("active-profile-io", thread.get())
        } finally {
            executor.shutdown()
        }
    }

    @Test
    fun `every refresh reads again rather than caching the first answer`() = runTest {
        val profile = ActiveProfile(store, Dispatchers.Unconfined).also { it.attach(hint) }
        profile.bind("https://hub.example", null)
        hint.value = 4

        assertEquals(4L, profile.refresh())

        hint.value = 6
        assertEquals(6L, profile.refresh())
    }

    /** A [PageProfileHint] a test can set: what the WebView would answer, without a WebView. */
    private class FakeHint(var value: Long? = null) : PageProfileHint {
        var reads = 0

        override suspend fun read(): Long? {
            reads++
            return value
        }
    }
}
