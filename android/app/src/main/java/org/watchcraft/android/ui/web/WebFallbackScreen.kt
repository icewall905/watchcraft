package org.watchcraft.android.ui.web

/*
 * N-08 — WebFallbackScreen.
 *
 * Ported from android/app/src/main/java/org/watchcraft/android/MainActivity.java (v0.1.29, 982 lines) without
 * behaviour change. Behaviour inventory, one line per behaviour, with the Java's line numbers — this is what a
 * reviewer checks against the original:
 *
 *   1. The page is a WebView painted BG (`showService`, 245-246).
 *   2. WebSettings: JavaScript, DOM storage, no file access, no content access, mixed content never allowed,
 *      media playback needs a gesture, multiple windows on, no automatic JS popups, UA gains
 *      " WatchCraftAndroid/<version> WatcherNtfy/2", no zoom controls, overview mode, wide viewport (247-254).
 *   3. Cookies accepted; third-party cookies off for this WebView (255).
 *   4. Web-contents debugging only in debug builds (256).
 *   5. ServiceClient + ServiceChrome + DownloadListener attached (257-258).
 *   6. A 2 dp amber-on-panel progress line that is hidden at 100 %, driven by onProgressChanged (241-242, 519-520).
 *   7. shouldOverrideUrlLoading: sub-frames load; `watchcraft-watcher:` is consumed and only acted on with a
 *      gesture, over https, same origin and on the watcher-notifications settings page (enable/disable); a
 *      same-origin URL loads; anything else denies the microphone, opens outside and is consumed (465-482).
 *   8. NEW: a same-origin path with a native screen, with the kill switch on, navigates natively instead
 *      (see NativeRouteGate; N-07 supplies the mapper).
 *   9. onPageStarted: deny the microphone; off-origin → stopLoading + "outside your Hub server"; otherwise
 *      reset the load state, clear the card, show progress, record the location (484-488).
 *  10. onPageFinished: same-origin only; pageReady = !loadingFailed; progress gone; CookieManager.flush();
 *      inject SHELL_CSS into one <style id="wc-android-shell">; clear the card; record the location; then the
 *      TV-mode probe and the once-per-launch update check 8 s later (489-500).
 *  11. doUpdateVisitedHistory: deny the microphone + record the location (501).
 *  12. onReceivedError on the main frame → "Can't reach your Hub server…" (502-504).
 *  13. onReceivedHttpError on the main frame → "Your server returned HTTP <code>…" (505-507).
 *  14. onReceivedSslError → handler.cancel() + the certificate message (508-510).
 *  15. onRenderProcessGone → drop and destroy the WebView, keep the card (511-516).
 *  16. onShowFileChooser: same-origin gate, one pending callback, ACTION_OPEN_DOCUMENT + AcceptTypes +
 *      multiple, no picker → null callback + "No file picker is available." (522-533).
 *  17. onShowCustomView / onHideCustomView → WebFullscreenHost: one custom view, added over the whole window,
 *      immersive system bars, KEEP_SCREEN_ON, callback.onCustomViewHidden() on exit (534-545, 911-919).
 *  18. onPermissionRequest: origin and page same origin, audio capture, https, grant or prompt (546-554).
 *  19. onPermissionRequestCanceled drops the pending request (555).
 *  20. onCreateWindow: gesture only; an offscreen WebView takes the popup's first URL into the main WebView or
 *      out to another app (556-568).
 *  21. grantMicrophone re-checks both origins before granting; denyMicrophone denies and forgets (572-579).
 *  22. RECORD_AUDIO result: grant, or deny + "Microphone access was denied. You can still type your search." (588-595).
 *  23. Error card: "server" icon, "Connection interrupted", the message, "Try again", "Change server" (597-606).
 *  24. The network coming back reloads a failed page (610-621).
 *  25. navigate(path): an anchor click when the page is ready (SvelteKit keeps its session), else loadUrl (383-391).
 *  26. updateLocation: same origin only; currentPath = path + ?query; the header title is Feature.titleFor (393-411).
 *  27. TV mode: one localStorage probe per launch, reload once when it applied (628-639).
 *  28. DownloadListener: blob → export, other origin → external, else ACTION_CREATE_DOCUMENT (808-821).
 *  29. saveDownload: same origin on every hop, ≤ 5 redirects, Cookie/UA headers, "Download saved." or delete
 *      the partial document (822-853).
 *  30. exportBlob/pollExport: same-origin blob only, 16 MB cap, a one-off window token polled 50 × 200 ms, no
 *      JavaScript bridge (854-882).
 *  31. Download result: clear the pending request, save in the background (896-902).
 *  32. Export result: write the bytes, "Export saved." / "Could not save this export…" (903-908).
 *  33. File-chooser result: clip data or a single URI, only for a same-origin page (885-895).
 *  34. Back: fullscreen first, then window.watchcraftBack(), then history, then the navigation layer (920-935).
 *  35. onPause / onResume: page paused + CookieManager.flush() + microphone denied unless prompting; resumed (945-946).
 *  36. onSaveInstanceState / restore: saveState + the server marker, restored only for the same server and a
 *      same-origin URL (941-944, 261-263).
 *  37. onDestroy: deny the microphone, cancel the file callback, stopLoading + destroy, shut the executor (947-961).
 *
 * Deliberately not here, because another ticket owns the file: the header, bottom bar and sheets (N-07/N-11),
 * the setup screen and checkServer (the release cut folds N-09 into this ticket, a later commit), the Watcher
 * pairing dialog and the update check itself (N-07/N-11). Those are the seams on this composable.
 */

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import org.watchcraft.android.LineIcon
import org.watchcraft.android.ui.theme.HubTheme
import org.watchcraft.android.ui.theme.HubShapes

/**
 * What the shell can ask of the page — the three operations v0.1.29's own sheets performed on the WebView
 * directly: `Refresh` ([reload]), a menu or tab target ([open]) and `Share this page` / `Open in browser`
 * ([pageUrl]). Remember one in the shell and pass it to [WebFallbackScreen]; until the screen has bound it the
 * calls are no-ops.
 *
 * This is a seam, not new behaviour: N-07/N-11 own the sheets, `ui/web` owns the only WebView.
 */
class WebFallbackHandle {

    private var holder: WebFallbackHolder? = null

    internal fun bind(holder: WebFallbackHolder) {
        this.holder = holder
    }

    /** The retained page, when there is one: open mode's profile lives in its `localStorage`. */
    fun webView(): android.webkit.WebView? = holder?.state?.webView

    /** `Refresh` (the page options sheet, `MainActivity.java:771`) and the card's `Try again`. */
    fun reload() {
        holder?.retry()
    }

    /** `navigate(path)` (`MainActivity.java:383`): a menu entry, a tab, or the search dialog. */
    fun open(path: String) {
        holder?.navigateTo(path)
    }

    /** `pageUrl()` (`MainActivity.java:777`): the address `Share this page` and `Open in browser` use. */
    fun pageUrl(): String = holder?.pageUrl().orEmpty()
}

/**
 * The Hub's web fallback: the SvelteKit UI in the one WebView the app will ever create, with the shell
 * behaviour of v0.1.29 (see the inventory above `WebFallbackScreen`).
 *
 * ```kotlin
 * WebFallbackScreen(
 *     server = settings.server,                 // N-07 wires both from the container
 *     path = "/news",                           // the Web route's argument
 *     nativeScreens = settings.nativeScreens,   // the kill switch: interception only, the screen always works
 *     gate = mapper,                            // N-07's WebRouteMapper, once it lands
 *     onNativeRoute = { path, url -> … },       // navigate natively, then pop the Web route
 *     onChangeServer = { … },                   // the setup screen
 *     onWatcherLink = { action, url -> … },     // the Watcher pairing dialog / disable
 *     onLaunchUpdateCheck = { … },              // the launch update check
 *     onLocationChanged = { location -> … },    // the header title and rail selection
 * )
 * ```
 *
 * The screen owns the WebView, the progress line and the "Connection interrupted" card — the part of the old
 * shell that is the page's own chrome. Back, the header, the bottom bar/rail and the sheets stay with the
 * navigation layer.
 *
 * @param server the saved Hub origin (`Settings.server`). Changing it rebuilds the page, as `showService` did.
 * @param path the web path this route shows, e.g. `/news` or `/find?q=cats`.
 * @param nativeScreens the "Native screens" kill switch. It only gates interception: with native screens off
 *   this screen is what the user gets, so it must keep working.
 * @param gate the path → native-screen question; [NativeRouteGate.WebOnly] until N-07's mapper lands.
 * @param handle what the shell may ask of the page (reload, open a path, the current URL). Remember one and
 *   pass it in; the screen binds it to the retained page, so N-11's `Refresh`, `Share this page` and
 *   `Open in browser` reach the same WebView v0.1.29's sheets talked to.
 */
@Composable
fun WebFallbackScreen(
    server: String,
    path: String,
    modifier: Modifier = Modifier,
    nativeScreens: Boolean = true,
    gate: NativeRouteGate = NativeRouteGate.WebOnly,
    onLocationChanged: (WebLocation) -> Unit = {},
    onNativeRoute: (path: String, url: String) -> Unit = { _, _ -> },
    onNativePlayer: (path: String, url: String) -> Unit = { _, _ -> },
    onChangeServer: () -> Unit = {},
    onWatcherLink: (action: WatcherLinkAction, url: String) -> Unit = { _, _ -> },
    onLaunchUpdateCheck: () -> Unit = {},
    handle: WebFallbackHandle = remember { WebFallbackHandle() },
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findComponentActivity() }
    // A WebView needs a real window. Without an activity we are in a preview or a unit test, not on a device.
    if (activity == null) return

    val viewModel: WebFallbackViewModel = viewModel(viewModelStoreOwner = activity)
    val holder = viewModel.holder

    val actions by rememberUpdatedState(
        WebFallbackActions(
            nativeScreens = nativeScreens,
            gate = gate,
            onLocationChanged = onLocationChanged,
            onNativeRoute = onNativeRoute,
            onNativePlayer = onNativePlayer,
            onChangeServer = onChangeServer,
            onWatcherLink = onWatcherLink,
            onLaunchUpdateCheck = onLaunchUpdateCheck,
        ),
    )
    SideEffect {
        holder.actions = actions
        handle.bind(holder)
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        holder.onFileChooserResult(result.resultCode, result.data)
    }
    val saveDownload = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        holder.onDownloadResult(result.resultCode, result.data)
    }
    val saveExport = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        holder.onExportResult(result.resultCode, result.data)
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        holder.onMicrophonePermissionResult(granted)
    }

    // The Java's onSaveInstanceState: the page's own history plus the server it belongs to.
    val restored = rememberSaveable(
        saver = Saver<Bundle, Bundle>(save = { holder.captureState() }, restore = { it }),
    ) { Bundle() }

    DisposableEffect(activity) {
        holder.attach(activity)
        holder.onScreenShown()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> holder.onHostResumed()
                Lifecycle.Event.ON_PAUSE -> holder.onHostPaused()
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose {
            activity.lifecycle.removeObserver(observer)
            holder.onScreenHidden()
            holder.detach(activity)
        }
    }

    LaunchedEffect(activity, server, path) {
        holder.open(activity, server, path, restored.takeIf { bundle -> !bundle.isEmpty })
    }

    // The three document pickers the Java started with startActivityForResult.
    LaunchedEffect(holder.state.documentRequest) {
        val request = holder.state.documentRequest ?: return@LaunchedEffect
        holder.state.documentRequest = null
        val launcher = when (request) {
            is WebDocumentRequest.PickFile -> pickFile
            is WebDocumentRequest.SaveDownload -> saveDownload
            is WebDocumentRequest.SaveExport -> saveExport
        }
        try {
            launcher.launch(request.intent)
        } catch (e: ActivityNotFoundException) {
            holder.onDocumentRequestFailed(request)
        }
    }

    // RECORD_AUDIO, requested by a page and answered by the system prompt.
    LaunchedEffect(holder.state.microphoneRequestId) {
        if (holder.state.microphoneRequestId > 0) microphone.launch(Manifest.permission.RECORD_AUDIO)
    }

    Column(modifier.fillMaxSize().background(HubTheme.colors.background)) {
        // The Java's progress bar is INVISIBLE at 100 %, which keeps its 2 dp: same here, a spacer when idle.
        if (holder.state.progressVisible) {
            WebProgress(holder.state.progress)
        } else {
            Spacer(Modifier.fillMaxWidth().height(2.dp))
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            val web = holder.state.webView
            if (web != null) {
                // keyed on the instance: a new WebView (after a renderer crash) is a new AndroidView node, and
                // the same instance re-attaches untouched when the screen comes back.
                key(web) {
                    AndroidView(
                        factory = { holder.obtainWebView(activity) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            holder.state.error?.let { message ->
                WebErrorCard(message = message, onRetry = holder::retry, onChangeServer = actions.onChangeServer)
            }
        }
    }
}

/** The shell's progress line: amber on the panel colour, 2 dp tall (`MainActivity.java:239-241`). */
@Composable
private fun WebProgress(progress: Int) {
    Box(Modifier.fillMaxWidth().height(2.dp).background(HubTheme.colors.panel)) {
        Box(
            Modifier
                .fillMaxWidth((progress.coerceIn(0, 100)) / 100f)
                .fillMaxHeight()
                .background(HubTheme.colors.accent),
        )
    }
}

/** "Connection interrupted" (`MainActivity.java:597-606`), on the page's own surface. */
@Composable
private fun WebErrorCard(message: String, onRetry: () -> Unit, onChangeServer: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HubTheme.colors.background)
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LineIconImage(name = "server", color = HubTheme.colors.accent, size = 48.dp)
        Spacer(Modifier.height(24.dp))
        Text(
            text = "Connection interrupted",
            style = MaterialTheme.typography.headlineSmall,
            color = HubTheme.colors.text,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = HubTheme.colors.textMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        )
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = onRetry,
            shape = HubShapes.card,
            colors = ButtonDefaults.buttonColors(
                containerColor = HubTheme.colors.accent,
                contentColor = HubTheme.colors.accentInk,
            ),
        ) {
            Text(text = "Try again", style = MaterialTheme.typography.labelLarge)
        }
        TextButton(onClick = onChangeServer) {
            Text(
                text = "Change server",
                style = MaterialTheme.typography.labelLarge,
                color = HubTheme.colors.accent,
            )
        }
    }
}

/** A `LineIcon` drawable drawn as an image, so the card needs no new icon asset. */
@Composable
private fun LineIconImage(name: String, color: Color, size: Dp) {
    val density = LocalDensity.current
    val image = remember(name, color, size, density) {
        val pixels = with(density) { size.roundToPx() }
        val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
        val icon = LineIcon(name, color.toArgb())
        icon.setBounds(0, 0, pixels, pixels)
        icon.draw(Canvas(bitmap))
        bitmap.asImageBitmap()
    }
    Image(bitmap = image, contentDescription = null, modifier = Modifier.size(size))
}

/**
 * The nearest [ComponentActivity] in the context chain — the window the WebView is added to, the dispatcher
 * its Back callback goes on and the store owner [WebFallbackViewModel] is scoped to.
 */
private fun Context.findComponentActivity(): ComponentActivity? {
    var current: Context? = this
    while (true) {
        val context = current ?: return null
        if (context is ComponentActivity) return context
        current = (context as? ContextWrapper)?.baseContext
    }
}
