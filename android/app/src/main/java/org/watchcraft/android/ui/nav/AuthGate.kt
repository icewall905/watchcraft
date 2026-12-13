package org.watchcraft.android.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.watchcraft.android.data.ActiveProfile

/**
 * The gate in front of the native screens: is there a profile for this device, and is the session behind it
 * still good?
 *
 * 0.2.0 signs in and picks a profile in the page (`/welcome`), and the result is a cookie — so the native half
 * of the app has to be able to say "there is nobody to show a feed to" and hand the viewer to that page. Two
 * things mean exactly that: the WebView is in accounts mode and no profile has been picked
 * ([ActiveProfile.activeProfileId] is `null` while [ActiveProfile.signedIn] is true), or a call came back `401`
 * ([ActiveProfile.unauthorized]). Both end at [Welcome].
 *
 * ### A decision, and a seam around it
 *
 * [verdict] is the whole rule, a pure function of four values, so it is unit-tested without a `NavHost`, an
 * `Activity` or Android at all (`AuthGateTest`). [HubAuthGate] is the thin composable the shell uses: it reads
 * those four values, re-reads the cookies whenever a native route gains focus or the app comes back to the
 * foreground, calls `onWelcome` while the answer is [AuthVerdict.Welcome], and draws its content otherwise.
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
 * in is a loop. Any page ([Route.Web]): the web app handles its own `401` (`onUnauthorized` in
 * `frontend/src/lib/api.ts`) and is where the gate sends the viewer, so gating a page would send `/welcome` to
 * `/welcome`. A `null` route — the graph root, a preview — is allowed for the same reason: there is no screen
 * to protect.
 */
object AuthGate {

    /** The web's sign-in and profile picker, where this build sends a viewer with no usable profile. */
    val Welcome: Route = Route.Web("/welcome")

    /**
     * What the shell may do with the screen it is about to show.
     *
     * @param route the route on top of the back stack, or `null` when it is not one of ours.
     * @param signedIn whether the WebView holds a session ([ActiveProfile.signedIn]).
     * @param profileId the profile `X-Profile-Id` would carry ([ActiveProfile.activeProfileId]).
     * @param unauthorized whether a call has come back `401` since the cookies last changed
     *   ([ActiveProfile.unauthorized]).
     */
    fun verdict(route: Route?, signedIn: Boolean, profileId: Long?, unauthorized: Boolean): AuthVerdict =
        when (route) {
            null, Route.Setup, Route.SignIn, Route.Profiles -> AuthVerdict.Allow
            is Route.Web -> AuthVerdict.Allow
            else -> when {
                unauthorized -> AuthVerdict.Welcome
                signedIn && profileId == null -> AuthVerdict.Welcome
                else -> AuthVerdict.Allow
            }
        }
}

/** The gate's answer: draw the native screen, or hand the viewer to the web's sign-in. */
enum class AuthVerdict {
    /** A profile is known and the session has not been refused: the screen may load. */
    Allow,

    /** Nobody is watching, or the session is gone: open [AuthGate.Welcome]. */
    Welcome,
}

/**
 * [AuthGate] over the container's [ActiveProfile]: reads who is watching, keeps the cookie read fresh, and holds
 * the native screen back while there is nobody to show it to.
 *
 * The cookie is re-read on two occasions, and both are "a native screen is (about to be) in front of the
 * viewer": the route changed — a Back out of a web page, a rail button, a `/watch` link — and the app came back
 * to the foreground. That is what makes a profile switched inside the WebView show up in the native home on the
 * next navigation without a restart; the request headers themselves read the in-memory value
 * ([ActiveProfile.current]), never the store.
 *
 * While the verdict is [AuthVerdict.Welcome] this draws an empty box rather than the screen: a 401'd home
 * screen must not keep refetching under the page that is replacing it.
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
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) activeProfile.refresh()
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
