package org.watchcraft.android.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import org.watchcraft.android.data.ActiveProfile

/**
 * The gate in front of the native screens: does the app know who is watching, and is the session behind it still
 * good?
 *
 * 0.2.0 signs in and picks a profile in the page, so "who is watching" is decided there — in a cookie in accounts
 * mode, in the page's `localStorage` in open mode (`data/ActiveProfile.kt` says which and why). The native half
 * therefore has two ways to be unable to draw a screen honestly, and both end at [Welcome]:
 *
 * - **A `401`** ([ActiveProfile.unauthorized]): the session is gone, whatever the screens still have cached.
 * - **Open mode with no profile known** ([ActiveProfile.activeProfileId] is `null` while
 *   [ActiveProfile.signedIn] is false): the server would answer for its lowest-id profile, and on a household with
 *   a second (child) profile that is the wrong feed. Nothing on the device can say which profile is showing until
 *   the page has answered, so the page is what the viewer gets.
 *
 * Accounts mode is deliberately *not* gated on a profile: the client sends no `X-Profile-Id` there and the server
 * resolves the same cookies the page wrote (`backend/bt/access.py:58-66`), so there is no client-side answer to
 * disagree with and nothing to check.
 *
 * ### A decision, and a seam around it
 *
 * [verdict] is the whole rule, a pure function of four values, so it is unit-tested without a `NavHost`, an
 * `Activity` or Android at all (`AuthGateTest`). [HubAuthGate] is the thin composable the shell uses: it reads
 * those four values, re-reads them whenever a native route gains focus or the app comes back to the foreground,
 * calls `onWelcome` while the answer is [AuthVerdict.Welcome], and draws its content otherwise.
 *
 * The gate never navigates itself — it has no controller and does not know the shell's stack (`resetTo` is
 * `ui/nav`'s private business). The shell passes the route it is on and one lambda:
 *
 * ```kotlin
 * HubAuthGate(
 *     activeProfile = container.activeProfile,
 *     route = current,
 *     onWelcome = { navController.resetTo(AuthGate.Welcome) },
 * ) { HubNavHost(...) }
 * ```
 *
 * ### What it deliberately does not gate
 *
 * The address screen ([Route.Setup]): a device with no server cannot have a session, and that form is the way
 * in. The sign-in and profile routes ([Route.SignIn], [Route.Profiles]): gating the screen whose job is signing
 * in is a loop. Any page ([Route.Web], which is where [Welcome] sends the viewer): the web app handles its own
 * `401` and renders its own login and profile picker, so gating it would send the page to the page. A `null` route
 * — the graph root, a preview, a route this app did not register — is allowed for the same reason: there is no
 * screen to protect.
 */
object AuthGate {

    /**
     * The page's front door, where a viewer with no usable session or no known profile is sent.
     *
     * It is `/`, not `/welcome`: the web app renders its **login** on whatever page it is on when
     * `session.needsLogin` (`frontend/src/routes/+layout.svelte:119-121`), and its **profile picker** as a
     * fullscreen overlay when a profile is owed (`:144-146`). `/welcome` is the first-run setup wizard
     * (`frontend/src/routes/welcome/+page.svelte`), which would re-run setup for a household that already has one.
     * `/` is also the page that writes `bt.profile` in open mode, which is what lets the gate open native screens
     * on the next navigation.
     */
    val Welcome: Route = Route.Web("/")

    /**
     * What the shell may do with the screen it is about to show.
     *
     * @param route the route on top of the back stack, or `null` when it is not one of ours.
     * @param signedIn whether the WebView holds a session ([ActiveProfile.signedIn]) — i.e. accounts mode.
     * @param profileId the value `X-Profile-Id` would carry ([ActiveProfile.activeProfileId]); always `null` in
     *   accounts mode, where the server resolves the profile itself. Deliberately *not*
     *   [ActiveProfile.profileKey]: that one names the profile the screens belong to and is set in accounts mode too,
     *   and gating on it would refuse a session over a cookie the client cannot validate.
     * @param unauthorized whether a call has come back `401` since the cookies last changed
     *   ([ActiveProfile.unauthorized]).
     */
    fun verdict(route: Route?, signedIn: Boolean, profileId: Long?, unauthorized: Boolean): AuthVerdict =
        when (route) {
            null, Route.Setup, Route.SignIn, Route.Profiles -> AuthVerdict.Allow
            is Route.Web -> AuthVerdict.Allow
            else -> when {
                unauthorized -> AuthVerdict.Welcome
                !signedIn && profileId == null -> AuthVerdict.Welcome
                else -> AuthVerdict.Allow
            }
        }
}

/** The gate's answer: draw the native screen, or hand the viewer to the page. */
enum class AuthVerdict {
    /** The session has not been refused and the app knows who is watching (or the server does): draw the screen. */
    Allow,

    /** Nothing honest to draw: open [AuthGate.Welcome]. */
    Welcome,
}

/**
 * [AuthGate] over the container's [ActiveProfile]: reads who is watching, keeps that reading fresh, and holds a
 * native screen back while there is no honest answer.
 *
 * The reading is refreshed on both occasions that mean "a native screen is (about to be) in front of the viewer":
 * the route changed — a Back out of a page, a rail button, a `/watch` link — and the app came back to the
 * foreground. That is what makes a profile switched inside the page show up in the native home on the next
 * navigation without a restart. Both run in coroutines because [ActiveProfile.refresh] reads the cookie store and
 * the page off the composition thread; the request headers themselves read the in-memory answer
 * ([ActiveProfile.current]), never the store.
 *
 * While the verdict is [AuthVerdict.Welcome] this draws an empty box rather than the screen: a 401'd home screen
 * must not keep refetching under the page that is replacing it.
 *
 * @param activeProfile the container's one instance — the same object the HTTP client's `X-Profile-Id` reads.
 * @param route the route on top of the shell's back stack, as `HubNavHost` reads it per destination.
 * @param onWelcome where [AuthGate.Welcome] goes: the shell resets its stack to that page.
 * @param content the native screens.
 */
@Composable
fun HubAuthGate(
    activeProfile: ActiveProfile,
    route: Route?,
    onWelcome: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val profileId by activeProfile.activeProfileId.collectAsState()
    val signedIn by activeProfile.signedIn.collectAsState()
    val unauthorized by activeProfile.unauthorized.collectAsState()

    // A native route gaining focus: the page may have changed the profile since the last one was drawn.
    LaunchedEffect(route) { activeProfile.refresh() }

    // Back from another app — a browser the viewer signed in with, the system settings: same reason.
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) scope.launch { activeProfile.refresh() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val verdict = AuthGate.verdict(route, signedIn, profileId, unauthorized)
    LaunchedEffect(verdict) {
        if (verdict == AuthVerdict.Welcome) onWelcome()
    }
    if (verdict == AuthVerdict.Allow) content() else Box(modifier.fillMaxSize())
}
