package org.watchcraft.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.watchcraft.android.net.CookieStore

/**
 * Who is watching, read from the cookies the WebView already wrote.
 *
 * The web app is what signs this device in and what picks a profile, and it keeps all of it in cookies the
 * native client sends anyway: the session (`wc_s_<public id>`, `backend/bt/auth.py`), the active account
 * (`wc_active`, `docs/ACCOUNTS.md`) and a mirror of the chosen profile
 * (`wc_profile_<account public id>=<profile id>`, `setProfileCookie` in `frontend/src/lib/api.ts:68`, plain
 * because media tags cannot send a header). Reading them through [CookieStore] — the same store
 * `WebViewCookieJar` sends to the server — is therefore the whole job of this object: nothing here writes a
 * cookie, and nothing invents a profile the web did not choose.
 *
 * ### What it answers
 *
 * [activeProfileId] is the value `X-Profile-Id` must carry (`HubHeadersInterceptor`, `backend/bt/access.py:46`),
 * resolved in the web's own order:
 *
 * 1. the profile of the **active** account: `wc_profile_<wc_active>`, or the only signed-in account when
 *    `wc_active` is missing or names an account with no session left — the same order `accounts.resolve` uses
 *    (`wc_active` first, then any valid session). In accounts mode this is the *only* source: a remembered
 *    profile id may belong to another account, and sending it would turn a working session into a
 *    `404 profile not found`;
 * 2. else, when there is no session cookie at all — open mode, or a fresh install that has not been through the
 *    web's sign-in yet — the profile this device remembered ([bind]'s `fallbackProfileId`, the DataStore value
 *    N-06 keeps), so a device migrated from the old shell keeps its profile;
 * 3. else `null`: no cookie, nothing remembered, and the server picks (open mode's default profile, and what a
 *    header-less request means to `profile_id` anyway).
 *
 * A `wc_profile_<account>` whose account has no `wc_s_<account>` is ignored: it is a leftover of a sign-out, and
 * sending it would only earn a `404 profile not found` for a profile the active account does not own.
 *
 * ### When it reads
 *
 * [bind] reads once, and [refresh] reads again when asked — never per request. `OkHttp` asks on its own threads
 * for every thumbnail and every JSON call, and a cookie read is a `CookieManager` call, so the interceptor uses
 * [current] (memory) and the shell calls [refresh] when a native route gains focus (`ui/nav`'s `AuthGate`). A
 * profile switched inside the WebView is then what the native home shows on the next navigation, with no
 * restart.
 *
 * ### The one-shot refusal
 *
 * [markUnauthorized] is the app's single place to record "an API call came back 401". [unauthorized] is a flow
 * so the shell can send the viewer to the web's sign-in and picker, and it clears itself as soon as the cookies
 * change — signing in writes a new `wc_s_` token, picking a profile writes a new `wc_profile_` — which is
 * exactly the condition for letting a native screen try again. Comparing the whole cookie header rather than
 * the profile id matters: a viewer who signs back in and picks the same profile must still be let through.
 *
 * @param store the WebView's cookie store: `WebViewCookieStore` on the device, `FakeCookieStore` in the JVM
 *   tests. It is asked for the Hub's origin only, the one origin `WebViewCookieJar` sends cookies to.
 */
class ActiveProfile(private val store: CookieStore) {

    private val _activeProfileId = MutableStateFlow<Long?>(null)

    /**
     * What `X-Profile-Id` must carry right now: the profile the WebView's cookie names for the active account,
     * the remembered profile while this device has no session, or `null` — see the class KDoc for that order. A
     * [StateFlow], so the shell and the screens follow a switch without polling.
     */
    val activeProfileId: StateFlow<Long?> = _activeProfileId.asStateFlow()

    private val _signedIn = MutableStateFlow(false)

    /**
     * Whether the WebView holds a session at all (`wc_s_<public id>`): that is how the gate tells a server in
     * accounts mode from one in open mode, where there is no account and no profile cookie.
     */
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    private val _unauthorized = MutableStateFlow(false)

    /** True from a `401` until the WebView's cookies change: the shell's reason to open the web's `/welcome`. */
    val unauthorized: StateFlow<Boolean> = _unauthorized.asStateFlow()

    @Volatile
    private var origin: HttpUrl? = null

    @Volatile
    private var fallback: Long? = null

    /**
     * The cookie header as it was when [markUnauthorized] was called; `null` before any `401`. A refresh clears
     * the refusal when the header differs, i.e. when the web has signed in or picked a profile since.
     */
    @Volatile
    private var rejectedAt: String? = null

    /**
     * Points this object at the server the client was just built for and at the profile the settings remember,
     * then reads the cookie once.
     *
     * Called from the container's wiring on every settings emission, so a server change, a migrated profile or a
     * freshly imported preference all land here. Returns `this`, which is what keeps the container's call to
     * `AppNetwork.install` one expression.
     *
     * @param server the saved origin (`https://hub.example`), or `null` while this device has none.
     * @param fallbackProfileId the DataStore value (`Settings.activeProfileId`): the answer while this device has
     *   no session cookie, i.e. before the web has signed it in.
     */
    @Synchronized
    fun bind(server: String?, fallbackProfileId: Long?): ActiveProfile {
        origin = server?.toHttpUrlOrNull()
        fallback = fallbackProfileId
        refresh()
        return this
    }

    /**
     * Re-reads the WebView's cookies now and publishes what they say: [activeProfileId], [signedIn] and — when
     * the cookies changed since a `401` — [unauthorized] back to false.
     *
     * @return the resolved profile id, the same value [current] answers afterwards.
     */
    @Synchronized
    fun refresh(): Long? {
        val header = cookieHeader()
        val cookies = cookiesOf(header)
        if (_unauthorized.value && header != rejectedAt) {
            _unauthorized.value = false
            rejectedAt = null
        }
        _signedIn.value = cookies.signedIn
        // Accounts mode answers from the cookie alone (see the class KDoc): the remembered value is a fallback for
        // a device the web has not signed in yet, not a guess about which profile an account owns.
        val resolved = if (cookies.signedIn) cookies.profileId else fallback
        _activeProfileId.value = resolved
        return resolved
    }

    /** The profile to send *without* touching the cookie store: the in-memory answer, for the request headers. */
    fun current(): Long? = _activeProfileId.value

    /**
     * Records that an API call came back `401`: the session is gone and a native screen must not be shown until
     * the web has signed the device in again. Cleared by the next [refresh] that sees different cookies.
     */
    @Synchronized
    fun markUnauthorized() {
        rejectedAt = cookieHeader()
        _unauthorized.value = true
    }

    private fun cookieHeader(): String? = origin?.let { store.cookieHeader(it) }
}

/**
 * The three cookie families this app reads, split out of one request `Cookie` header.
 *
 * @property sessions the public ids of the accounts with a non-empty `wc_s_<public id>`.
 * @property active the `wc_active` value, when the cookie is there and not empty.
 * @property profiles account public id → profile id, from `wc_profile_<public id>`.
 */
private data class Cookies(
    val sessions: Set<String>,
    val active: String?,
    val profiles: Map<String, Long>,
) {
    val signedIn: Boolean get() = sessions.isNotEmpty()

    /** The account the server itself would resolve: the active one when it is signed in here, else the only one. */
    val account: String? get() = active?.takeIf(sessions::contains) ?: sessions.singleOrNull()

    /** The profile of [account], or `null` when the web has not picked one for it (yet). */
    val profileId: Long? get() = account?.let(profiles::get)
}

/**
 * Splits a request `Cookie` header (`"wc_s_a=tok; wc_active=a; wc_profile_a=7"`) into [Cookies].
 *
 * A malformed pair, an empty value and a profile id that is not a number are dropped rather than guessed at: all
 * this object has to answer is "what did the web choose", and a value it cannot read is a value it must not
 * send.
 */
private fun cookiesOf(header: String?): Cookies {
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

/** `ACTIVE_COOKIE` in `backend/bt/accounts.py:28`: the account the client is acting as. */
private const val ACTIVE_COOKIE = "wc_active"

/** `PROFILE_COOKIE` in `backend/bt/accounts.py:29`: the profile the web app picked, for header-less requests. */
private const val PROFILE_COOKIE = "wc_profile_"
