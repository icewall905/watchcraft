package org.watchcraft.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.watchcraft.android.net.CookieStore

/**
 * Who is watching, as far as the native half of the app is allowed to know it.
 *
 * The Hub has two modes and they answer this question in different places, so this object does two different
 * things rather than one thing that is wrong for the other mode.
 *
 * ### Accounts mode — the server's answer, so no answer from here
 *
 * A `wc_s_<public id>` cookie means an account is signed in ([signedIn]). The server already resolves which
 * profile that is, from cookies the page wrote: it picks the session (`wc_active` when it names a live session,
 * else the first live one, `backend/bt/accounts.py:149-161`), then reads that session's
 * `wc_profile_<public id>` cookie and falls back to the account's first profile
 * (`profile_id` in `backend/bt/access.py:58-66`).
 *
 * **So this class sends no `X-Profile-Id` in accounts mode** ([activeProfileId] is `null`), and passes no
 * `X-Account` either. Sending one would mean re-deriving that answer on the client, and the client cannot: it
 * cannot tell a live session from a revoked one, so a wrong id is a `404 profile not found` the user can see —
 * the dead end this class exists to avoid — while the right one can only ever repeat what the server already
 * says. The page's choice and the native requests therefore agree by construction, because they are the same
 * two cookies.
 *
 * ### Open mode — the page's `localStorage`, read through the WebView
 *
 * With no account the page writes no profile cookie at all (`setProfileCookie` returns early,
 * `frontend/src/lib/api.ts:69-71`); its choice is `localStorage['bt.profile']`. That is state inside the
 * WebView, so it is read through [PageProfileHint] — the shell attaches the retained page's reader with
 * [attach] as soon as it has one — and that value becomes `X-Profile-Id` ([activeProfileId]). The value is also
 * published as [pageProfile] so the container can remember it in `Settings.activeProfileId`; the remembered
 * value is what a launch answers when it has no page to ask yet, and [refresh] prefers the page whenever the page
 * can answer.
 *
 * Nothing is invented in either mode. With no hint and nothing remembered, [activeProfileId] is `null` — the
 * server would then answer for its lowest-id profile — and the shell's gate (`ui/nav/AuthGate`) keeps native
 * screens shut and shows the page instead, which is the only thing that can say who is watching. A device that
 * has never opened the page is exactly the case where the page's own first choice would have been that same
 * default, so nothing is lost by asking; a household that *has* chosen is never served a different profile.
 *
 * ### Reading, and when
 *
 * [refresh] suspends and does both of its reads off the calling thread ([io]): the cookie store is a
 * `CookieManager` call, which is the same reason the rest of the app only touches it from OkHttp's threads, and
 * the page read is a `WebView` round trip. The interceptor never calls it: `OkHttp` asks [current] for every
 * request, and that is an in-memory read. The shell refreshes when a native route gains focus and when the app
 * comes back to the foreground, so a choice made in the page is what the next screen and the next request use.
 *
 * ### The one-shot refusal
 *
 * [markUnauthorized] is where the app records that an API call came back `401` (`net/ApiResult.kt` calls it).
 * [unauthorized] clears itself as soon as the cookies change — signing in writes a new `wc_s_` token, picking a
 * profile writes a new `wc_profile_` — comparing the whole cookie header rather than the profile id, so a viewer
 * who signs back in and picks the same profile is still let through.
 *
 * @param store the WebView's cookie store: `WebViewCookieStore` on the device, `FakeCookieStore` in the JVM
 *   tests. It is asked for the Hub's origin only, the one origin `WebViewCookieJar` sends cookies to.
 * @param io where [refresh] does its reading. `Dispatchers.IO` in the app; a test dispatcher, or a named
 *   single-thread executor, in the JVM tests.
 */
class ActiveProfile(
    private val store: CookieStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    private val _activeProfileId = MutableStateFlow<Long?>(null)

    /**
     * The value `X-Profile-Id` must carry, or `null` when the app must not send one: always in accounts mode (the
     * server resolves it from the same cookies), and in open mode until the page or the remembered value says
     * which profile is showing. A [StateFlow], so the shell and the screens follow a switch without polling.
     */
    val activeProfileId: StateFlow<Long?> = _activeProfileId.asStateFlow()

    private val _signedIn = MutableStateFlow(false)

    /**
     * Whether the WebView holds a session at all (`wc_s_<public id>`), i.e. whether this server is in accounts
     * mode. Cookie *presence* is all the client can honestly know: whether the session is still valid is the
     * server's answer, which arrives as a `401` ([unauthorized]).
     */
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    private val _pageProfile = MutableStateFlow<Long?>(null)

    /**
     * The profile the page's own `localStorage` names, or `null` when it has not answered (no page yet, accounts
     * mode, or no stored choice). Published so the container can remember it for the next launch; the app itself
     * reads [activeProfileId], which falls back to that remembered value.
     */
    val pageProfile: StateFlow<Long?> = _pageProfile.asStateFlow()

    private val _unauthorized = MutableStateFlow(false)

    /** True from a `401` until the WebView's cookies change: the shell's reason to show the page again. */
    val unauthorized: StateFlow<Boolean> = _unauthorized.asStateFlow()

    @Volatile
    private var origin: HttpUrl? = null

    @Volatile
    private var remembered: Long? = null

    @Volatile
    private var hint: PageProfileHint = PageProfileHint.None

    /**
     * The cookie header as it was when [markUnauthorized] was called; `null` before any `401`. A refresh clears
     * the refusal when the header differs, i.e. when the web has signed in or picked a profile since.
     */
    @Volatile
    private var rejectedAt: String? = null

    /**
     * Hands this object the retained page's `localStorage` reader, or `null` when the shell has no page (any more).
     *
     * Called once by the shell, with a reader that looks the page up per read: a page created later — the WebView
     * is built lazily, on the first web route — is picked up without another call. Until then the reader answers
     * `null`, which is [PageProfileHint.None]'s answer too: open mode simply has no hint, and the gate treats
     * that as "show the page", never as "guess a profile".
     */
    fun attach(hint: PageProfileHint?) {
        this.hint = hint ?: PageProfileHint.None
    }

    /**
     * Points this object at the server the client was just built for and at the profile this device remembered,
     * then reads once.
     *
     * Called from the container's wiring on every settings emission, so a server change, a remembered profile or a
     * freshly imported preference all land here. Returns `this`, which is what keeps the container's call to
     * `AppNetwork.install` one expression.
     *
     * @param server the saved origin (`https://hub.example`), or `null` while this device has none.
     * @param rememberedProfileId the DataStore value (`Settings.activeProfileId`): the page's own choice, as read
     *   on an earlier launch. It is only used in open mode and only when the page cannot answer now.
     */
    suspend fun bind(server: String?, rememberedProfileId: Long?): ActiveProfile {
        origin = server?.toHttpUrlOrNull()
        remembered = rememberedProfileId
        refresh()
        return this
    }

    /**
     * Reads the cookies (and, in open mode, the page) and publishes what they say: [activeProfileId],
     * [signedIn], [pageProfile] and — when the cookies changed since a `401` — [unauthorized] back to false.
     *
     * @return the value [current] answers afterwards.
     */
    suspend fun refresh(): Long? = withContext(io) {
        val header = cookieHeader()
        if (_unauthorized.value && header != rejectedAt) {
            _unauthorized.value = false
            rejectedAt = null
        }
        val signedIn = sessionsOf(header).isNotEmpty()
        _signedIn.value = signedIn
        // Accounts mode: the server resolves the profile from these same cookies, so the client sends nothing.
        // Open mode: the page's own answer, else what this device remembered from the last time the page answered.
        // With no server there is no page to ask either, so nothing is read at all.
        val fromPage = if (signedIn || origin == null) null else pageHint()
        val resolved = if (signedIn) null else fromPage ?: remembered
        _pageProfile.value = fromPage
        _activeProfileId.value = resolved
        resolved
    }

    /** The header value to send *without* reading anything: the in-memory answer, for `OkHttp`'s threads. */
    fun current(): Long? = _activeProfileId.value

    /**
     * Records that an API call came back `401`: the session is gone and a native screen must not be shown until
     * the page has signed the device in again. Cleared by the next [refresh] that sees different cookies.
     */
    @Synchronized
    fun markUnauthorized() {
        rejectedAt = cookieHeader()
        _unauthorized.value = true
    }

    private suspend fun pageHint(): Long? = try {
        hint.read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        // A page that cannot answer is no hint, not a failed screen: `PageProfileHint` promises not to throw, and
        // an implementation that does anyway must not take the app's session state down with it.
        null
    }

    private fun cookieHeader(): String? = origin?.let { store.cookieHeader(it) }
}

/**
 * The accounts this device holds a session cookie for, from one request `Cookie` header
 * (`"wc_s_a=tok; wc_active=a"` → `{a}`).
 *
 * Only the session cookies are parsed at all, because they are the only ones this class still needs: they answer
 * "accounts mode or not", which decides whether `X-Profile-Id` is the page's business (open mode) or the
 * server's (accounts mode, `backend/bt/access.py:58-66`). `wc_active` and `wc_profile_<account>` are read by the
 * server, from the same jar, and deliberately not mirrored here.
 *
 * A malformed pair and an empty value are dropped rather than guessed at.
 */
private fun sessionsOf(header: String?): Set<String> = header.orEmpty()
    .split(';')
    .mapNotNull { pair ->
        val trimmed = pair.trim()
        val name = trimmed.substringBefore('=', missingDelimiterValue = "")
        if (!name.startsWith(SESSION_COOKIE)) return@mapNotNull null
        val account = name.removePrefix(SESSION_COOKIE)
        account.takeIf { it.isNotEmpty() && trimmed.substringAfter('=').isNotEmpty() }
    }
    .toSet()

/** `SESSION_COOKIE` in `backend/bt/accounts.py:27`: one httponly session per signed-in account. */
private const val SESSION_COOKIE = "wc_s_"
