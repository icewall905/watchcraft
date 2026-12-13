package org.watchcraft.android.ui.web

import android.content.Intent
import android.webkit.WebView
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What the screen draws and what the caller may read, as Compose state so a frame repaints when a page
 * callback lands.
 *
 * Each field is the Kotlin form of a `MainActivity.java` field: `web` becomes [webView] (null once Android
 * has killed the renderer), `currentPath` and `heading` become [currentPath] and [title], `progress` plus its
 * `INVISIBLE` flag become [progress] and [progressVisible], `loadingFailed` becomes [error],
 * `customView != null` becomes [fullscreen].
 *
 * Writing is [WebFallbackHolder]'s alone; the setters are `internal` because the port keeps the two
 * `WebViewClient`/`WebChromeClient` callbacks in their own files, as the Java did.
 */
@Stable
internal class WebFallbackState {

    /** The one WebView, or null before it is created and after `onRenderProcessGone`. */
    var webView: WebView? by mutableStateOf(null)
        internal set

    /** Path plus query of the page on screen, exactly as `updateLocation` recorded it. */
    var currentPath: String by mutableStateOf("/")
        internal set

    /** `Feature.titleFor(path)` — what v0.1.29 put in the header. */
    var title: String by mutableStateOf("The Hub")
        internal set

    var progress: Int by mutableIntStateOf(0)
        internal set

    /** The 2 dp line is drawn only while a page is loading, like the Java's `INVISIBLE` progress bar. */
    var progressVisible: Boolean by mutableStateOf(false)
        internal set

    /** The message on the "Connection interrupted" card, or null when there is none. */
    var error: String? by mutableStateOf(null)
        internal set

    /** A page's video owns the window (the fullscreen custom view is showing). */
    var fullscreen: Boolean by mutableStateOf(false)
        internal set

    /** The document picker the holder is waiting on; the composable launches it and hands the result back. */
    var documentRequest: WebDocumentRequest? by mutableStateOf(null)
        internal set

    /** Bumped when the page asks for the microphone, so the composable can launch the system prompt. */
    var microphoneRequestId: Int by mutableIntStateOf(0)
        internal set
}

/**
 * Where the WebView went, handed to the shell so its header and its rail can follow the page
 * (`updateLocation`, `MainActivity.java:393-411`).
 *
 * @param location path plus query, exactly what `updateLocation` stored in `currentPath`
 *   (`/settings?tab=categories`).
 * @param path the path alone, which is what `pagePath()` and `Navigation.matches` compare against.
 * @param title `Feature.titleFor(path)`, the string the Java put in the header.
 */
data class WebLocation(
    val location: String,
    val path: String,
    val title: String,
)

/** One `startActivityForResult` the Java issued from the WebView plumbing, retargeted at a Compose launcher. */
internal sealed interface WebDocumentRequest {
    val intent: Intent

    /** `PICK_FILE`: the page's `<input type="file">` (`MainActivity.java:522-533`). */
    class PickFile(override val intent: Intent) : WebDocumentRequest

    /** `DOWNLOAD_FILE`: where to write a download the page started (`MainActivity.java:813-817`). */
    class SaveDownload(override val intent: Intent) : WebDocumentRequest

    /** `EXPORT_FILE`: where to write a `blob:` export (`MainActivity.java:877-879`). */
    class SaveExport(override val intent: Intent) : WebDocumentRequest
}

/**
 * Everything another ticket has to supply, refreshed on every composition through `rememberUpdatedState`.
 *
 * None of these is a new behaviour: each one is a call the Java made into a file this ticket does not own —
 * the kill switch and the route mapper (N-07), the server setup screen (the release cut's N-08 half of N-09),
 * the Watcher pairing dialog and the update check (N-07/N-11).
 */
internal data class WebFallbackActions(
    /** The "Native screens" kill switch. Off means no interception, exactly like v0.1.29. */
    val nativeScreens: Boolean = true,
    /** N-07's `WebRouteMapper`; [NativeRouteGate.WebOnly] until it lands. */
    val gate: NativeRouteGate = NativeRouteGate.WebOnly,
    val onLocationChanged: (WebLocation) -> Unit = {},
    val onNativeRoute: (path: String, url: String) -> Unit = { _, _ -> },
    val onNativePlayer: (path: String, url: String) -> Unit = { _, _ -> },
    val onChangeServer: () -> Unit = {},
    val onWatcherLink: (action: WatcherLinkAction, url: String) -> Unit = { _, _ -> },
    val onLaunchUpdateCheck: () -> Unit = {},
)
