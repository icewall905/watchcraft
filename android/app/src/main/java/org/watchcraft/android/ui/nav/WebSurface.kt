package org.watchcraft.android.ui.nav

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.watchcraft.android.ui.web.WatcherLinkAction

/**
 * The calls a page makes back into the shell, collected so that [WebSurface] can stay one parameter instead of
 * five.
 *
 * Each one is a place `MainActivity.java` called into its own WebView plumbing and the shell now owns:
 * `updateLocation` (the header title and the lit tab), `shouldOverrideUrlLoading`'s native-route branch, the
 * "Server & app" sheet's change-server entry, the Watcher pairing link, and the launch update check. [ui/web]
 * reports them; the shell decides what they mean.
 */
data class WebActions(
    /** `updateLocation`: path plus query of the page on screen (`/settings?tab=categories`). */
    val onLocationChanged: (location: String) -> Unit = {},
    /**
     * A same-origin link whose path has a native screen, with the kill switch on: the path, and the absolute url
     * it was followed from — a `/watch/{id}?t=` link carries the resume position the player must start at.
     */
    val onNativeRoute: (path: String, url: String) -> Unit = { _, _ -> },
    /**
     * The page moved itself to a path with a native player (The Marquee's Play, a client-side navigation no
     * `shouldOverrideUrlLoading` sees). The page has already gone back; the player is pushed over it, so Back
     * returns to the film's page.
     */
    val onNativePlayer: (path: String, url: String) -> Unit = { _, _ -> },
    /** "Change server": show the address screen. */
    val onChangeServer: () -> Unit = {},
    /**
     * The Watcher settings page's enable/disable link, with the link itself.
     *
     * [action] is what the link's host asked for and [url] is the whole `watchcraft-watcher://…` address, whose
     * `endpoint` and `since` are the pairing. Both are already gated by `ui/web`'s policy (a real click, https,
     * same origin, on the watcher-notifications settings page), so this is the only information the pairing
     * cannot re-derive — hence it travels with the callback rather than being looked up again.
     */
    val onWatcherLink: (action: WatcherLinkAction, url: String) -> Unit = { _, _ -> },
    /** The update check the shell runs once after a launch. */
    val onLaunchUpdateCheck: () -> Unit = {},
)

/**
 * The page layer as the navigation shell sees it — [ui/web]'s WebView, its setup screen and its in-place
 * navigation, behind a seam `ui/nav` can hold without importing `ui/web`.
 *
 * The seam exists because the two halves are different tickets with different lifetimes: the shell decides
 * *where* the user goes, the WebView decides *how* a page is drawn, and the shell must build and be testable
 * (its previews, its unit tests) with neither a WebView nor an Activity. `ui/nav` only ever calls the three
 * members below; `app/MainActivity` implements them once, over `WebFallbackScreen`, `SetupScreen` and
 * `WebFallbackHandle`.
 */
interface WebSurface {

    /** Draws the page at [path] (`/news`, `/find?q=cats`, `/watcher#watch-updates`), filling [modifier]. */
    @Composable
    fun Page(path: String, modifier: Modifier, actions: WebActions)

    /**
     * Sends the page already on screen to [path] without leaving it — the Java's `navigate()`
     * (`MainActivity.java:383`), an anchor click so SvelteKit keeps the session and the page shell.
     *
     * The shell uses it for a tab while a page is showing, which is what the Java did and what keeps Back
     * meaning "the page's history first". A no-op before the page exists.
     */
    fun open(path: String)

    /**
     * The server-address screen: `showSetup()`/`checkServer()` (`MainActivity.java:139-207`).
     *
     * [onConfigured] means the address was accepted and saved — the shell then shows the start page against
     * the new server. [onBackToHub] is the Java's "Back to The Hub", offered only when a server already exists.
     */
    @Composable
    fun Setup(onConfigured: () -> Unit, onBackToHub: () -> Unit)
}

/**
 * The [WebSurface] the shell uses when it has no page layer: previews, and any future test that renders
 * [HubShell] without an Activity.
 *
 * It keeps every route reachable and says what would be drawn, rather than rendering an empty box that looks
 * like a failure. Production always passes the real surface from `app/MainActivity`.
 */
internal object PlaceholderWebSurface : WebSurface {

    @Composable
    override fun Page(path: String, modifier: Modifier, actions: WebActions) {
        RouteNotice(
            title = path.ifEmpty { "/" },
            detail = "This page opens in the web fallback.",
            modifier = modifier.fillMaxSize(),
        )
    }

    override fun open(path: String) = Unit

    @Composable
    override fun Setup(onConfigured: () -> Unit, onBackToHub: () -> Unit) {
        RouteNotice(
            title = "Server address",
            detail = "The setup screen arrives with the web fallback.",
            modifier = Modifier.fillMaxSize(),
        )
    }
}
