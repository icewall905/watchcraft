package org.watchcraft.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
 * two cookies. What this class *does* read from them is which profile the screens belong to, and only as the
 * display key described under "Two answers" below: never as a header.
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
 * ### Two answers, two jobs — never one flow for both
 *
 * [activeProfileId] is the **header** value and nothing else. [profileKey] is the **display** value: the home
 * view model's key and the feed cache's key, so a profile switch in the page refetches the rows instead of
 * repainting the previous profile's. The two coincide in open mode; in accounts mode the header stays `null` while
 * the display key is the profile the page's cookie names ([Cookies.keyProfile]), because that is what the rows on
 * screen will be shaped by. **`profileKey` must never be stamped on a request** — it is resolved from cookies this
 * client cannot validate, and a header carrying it is the `404 profile not found` this class stopped sending.
 *
 * Two known imperfections, both display-side only:
 *
 * - The first launch of a household whose page has never run under 0.2.0 shows the page once, while it writes
 *   `bt.profile`; every launch after that knows the choice. That bounce is deliberate — the alternative is
 *   guessing a profile.
 * - Within one generation of cookies, [profileKey] can lag a switch made elsewhere until the next [refresh]. It
 *   keys a cache; it never reaches a request, so the cost of lagging is one repaint, not a wrong answer.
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

    private val _profileKey = MutableStateFlow<Long?>(null)

    /**
     * Which profile the **screens** belong to, for display and cache keying only: the home view model's key and
     * `FeedRepository`'s home-cache key (`"home|<key>|<base url>"`). It resolves the page's choice in open mode and
     * `wc_profile_<active account>` in accounts mode, i.e. the profile the rows on screen will be shaped by.
     *
     * **Never stamp this on a request.** It is derived from cookies the client cannot validate (a session can be
     * revoked elsewhere), which is exactly why the header value is [activeProfileId] and is `null` in accounts
     * mode; sending this one instead would bring back `404 profile not found`.
     *
     * It can also lag a switch made in another tab until the next [refresh] — a stale cache key costs one repaint,
     * not a wrong answer, because the requests carry no profile at all in this mode.
     */
    val profileKey: StateFlow<Long?> = _profileKey.asStateFlow()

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
     * Hands this object the retained page's `localStorage` reader, or `null` when there is none — and answers what
     * was installed, which is the token [detach] takes.
     *
     * Called once by the shell, with a reader that looks the page up per read: a page created later — the WebView
     * is built lazily, on the first web route — is picked up without another call. Until then the reader answers
     * `null`, which is [PageProfileHint.None]'s answer too: open mode simply has no hint, and the gate treats
     * that as "show the page", never as "guess a profile".
     */
    @Synchronized
    fun attach(hint: PageProfileHint?): PageProfileHint {
        val installed = hint ?: PageProfileHint.None
        this.hint = installed
        return installed
    }

    /**
     * Removes [installed], but only if it is still the reader in use.
     *
     * A composition's dispose can arrive after a newer composition has already attached its reader (a
     * `DisposableEffect` on a re-created activity, a second shell): clearing unconditionally would leave open mode
     * with no hint and, on a device that remembers nothing, strand the viewer on the page. Detaching by identity
     * makes a stale dispose a no-op.
     */
    @Synchronized
    fun detach(installed: PageProfileHint) {
        if (hint === installed) hint = PageProfileHint.None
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
        val jar = jarOf(header)
        _signedIn.value = jar.signedIn
        // Open mode: the page's own answer, else what this device remembered from the last time the page answered.
        // With no server there is no page to ask either, so nothing is read at all.
        val fromPage = if (jar.signedIn || origin == null) null else pageHint()
        val openMode = fromPage ?: remembered
        _pageProfile.value = fromPage
        // The header: the page's choice in open mode, nothing at all in accounts mode — the server resolves it from
        // these same cookies (`backend/bt/access.py:58-66`), and a client copy could only be a duplicate or a 404.
        _activeProfileId.value = if (jar.signedIn) null else openMode
        // The display key: whatever profile the rows will belong to, in both modes. Never sent (see [profileKey]).
        _profileKey.value = if (jar.signedIn) jar.keyProfile else openMode
        _activeProfileId.value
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

    /**
     * The page's answer, or `null` within [HINT_TIMEOUT_MILLIS].
     *
     * The timeout is not decoration: `evaluateJavascript`'s callback never arrives when the view is destroyed or its
     * renderer is gone (`onRenderProcessGone`), and a refresh that never returns leaves the gate with stale values
     * for as long as the app lives. A 1.5 s budget is a JavaScript `localStorage` read on the oldest TV we support.
     */
    private suspend fun pageHint(): Long? = try {
        withTimeoutOrNull(HINT_TIMEOUT_MILLIS) { hint.read() }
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
 * One request `Cookie` header, split into the two things this class needs and nothing else
 * (`"wc_s_a=tok; wc_active=a; wc_profile_a=7"`).
 *
 * @property sessions the public ids of the accounts with a non-empty `wc_s_<public id>` — cookie *presence*, the
 *   only thing the client can honestly say about a session.
 * @property active the `wc_active` value, when the cookie is there and not empty.
 * @property profiles account public id → profile id, from `wc_profile_<public id>`: **display only**, for
 *   [profileKey]. The header path never reads it.
 *
 * A malformed pair, an empty value and a profile id that is not a number are dropped rather than guessed at.
 */
private data class Cookies(
    val sessions: Set<String>,
    val active: String?,
    val profiles: Map<String, Long>,
) {
    val signedIn: Boolean get() = sessions.isNotEmpty()

    /**
     * The account whose profile the screen belongs to: `wc_active` when it names a session here, else the first
     * session in jar order. That mirrors `accounts.resolve`'s *choice* (`backend/bt/accounts.py:149-161`) as
     * closely as a client can — it cannot tell a live session from a revoked one — which is why this only ever
     * keys a cache.
     */
    val keyAccount: String? get() = active?.takeIf(sessions::contains) ?: sessions.firstOrNull()

    /** The profile the page picked for [keyAccount], when it picked one. Sent nowhere: see [profileKey]. */
    val keyProfile: Long? get() = keyAccount?.let(profiles::get)
}

private fun jarOf(header: String?): Cookies {
    val pairs = header.orEmpty().split(';').mapNotNull { pair ->
        val trimmed = pair.trim()
        val name = trimmed.substringBefore('=', missingDelimiterValue = "")
        if (name.isEmpty()) return@mapNotNull null
        name to trimmed.substringAfter('=')
    }
    val active = pairs.lastOrNull { it.first == ACTIVE_COOKIE }?.second?.ifEmpty { null }
    val sessions = pairs
        .filter { it.first.startsWith(SESSION_COOKIE) && it.second.isNotEmpty() }
        .map { it.first.removePrefix(SESSION_COOKIE) }
        .filter { it.isNotEmpty() }
        .toSet()
    val profiles = pairs
        .filter { it.first.startsWith(PROFILE_COOKIE) }
        .mapNotNull { (name, value) ->
            val account = name.removePrefix(PROFILE_COOKIE)
            val profile = value.toLongOrNull()
            if (account.isEmpty() || profile == null) null else account to profile
        }
        .toMap()
    return Cookies(sessions, active, profiles)
}

/** `SESSION_COOKIE` in `backend/bt/accounts.py:27`: one httponly session per signed-in account. */
private const val SESSION_COOKIE = "wc_s_"

/** `ACTIVE_COOKIE` in `backend/bt/accounts.py:28`: the account the page is acting as. */
private const val ACTIVE_COOKIE = "wc_active"

/** `PROFILE_COOKIE` in `backend/bt/accounts.py:29`: the profile the page picked, for header-less requests. */
private const val PROFILE_COOKIE = "wc_profile_"

/** How long the page gets to answer a `localStorage` read before the refresh treats it as "no hint". */
private const val HINT_TIMEOUT_MILLIS = 1_500L
