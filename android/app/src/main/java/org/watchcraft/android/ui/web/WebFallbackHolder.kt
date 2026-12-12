package org.watchcraft.android.ui.web

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModel
import org.json.JSONTokener
import org.watchcraft.android.BuildConfig
import org.watchcraft.android.Feature
import org.watchcraft.android.ServerAddress
import org.watchcraft.android.ui.theme.HubDarkColors
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The WebView half of v0.1.29's `MainActivity`, kept alive across recomposition, configuration change and
 * navigation away from the screen.
 *
 * **Why a holder in an activity-scoped `ViewModel` and not in the container.** The WebView has to be a single
 * instance that outlives the composable, so `remember` is out; `AppContainer` is process-scoped and may never
 * hold an Activity-backed view. The `ViewModel` is scoped to the *activity*, not to a nav back-stack entry
 * (`WebFallbackScreen` passes the activity as the store owner), so:
 *
 * - a route change that leaves the screen disposes the composable but not the holder, and coming back
 *   re-attaches the same WebView with its history, scroll position and page state intact;
 * - a configuration change re-creates the activity but not the `ViewModel`, so the page is not reloaded;
 * - when the activity really finishes, `onCleared` runs [dispose], which stops the page, destroys it and
 *   shuts the executor down — nothing survives process death, and no Activity is held by a static field.
 *
 * The WebView's own `Context` is a [MutableContextWrapper] re-pointed at whichever activity is current, so a
 * retained WebView never keeps a destroyed activity (and its window) alive through `getContext()`.
 *
 * Everything else is a line-by-line port; see the inventory at the top of `WebFallbackScreen.kt`.
 */
internal class WebFallbackHolder {

    val state = WebFallbackState()

    /** Refreshed by the screen on every composition; see [WebFallbackActions]. */
    var actions: WebFallbackActions = WebFallbackActions()

    /** The Hub the page belongs to. Same-origin checks, permission grants and the error card all use it. */
    var server: String = ""
        private set

    /**
     * `pageReady` / `loadingFailed` (`MainActivity.java:100`). Read by both clients and by the Back handler,
     * so they stay mutable within the package like the Java's fields.
     */
    var pageReady: Boolean = false
    var loadingFailed: Boolean = false

    private var activity: ComponentActivity? = null
    private var webContext: MutableContextWrapper? = null
    private var backHost: ComponentActivity? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var microphoneRequest: PermissionRequest? = null
    private var requestedPath: String? = null
    private var pendingDownload: String? = null
    private var downloadOrigin: String = ""
    private var downloadCookie: String? = null
    private var downloadAgent: String? = null
    private var exportBytes: ByteArray? = null
    private var exportOrigin: String = ""
    private var requestingMicrophone: Boolean = false
    private var tvModeApplied: Boolean = false
    private var updateCheckedOnLaunch: Boolean = false
    private var disposed: Boolean = false
    private var screenVisible: Boolean = false
    private var hostResumed: Boolean = false
    private var networkWatching: Boolean = false

    private val main = Handler(Looper.getMainLooper())
    private val network = NetworkWatcher()
    private val fullscreen = WebFullscreenHost { showing -> state.fullscreen = showing }
    private val io: ExecutorService = Executors.newSingleThreadExecutor()

    /**
     * `MainActivity.java:122-124`: the Back callback that goes back inside the page first. It is enabled for as
     * long as the screen is attached, and when the WebView has nothing to go back to it disables itself,
     * re-dispatches so the navigation layer (N-07) can pop the route, and re-enables — a Compose `BackHandler`
     * cannot express that fall-through after the page's asynchronous `watchcraftBack()` answer, because it
     * cannot un-consume a press it already took. A fresh instance is made per attach, which is also the only
     * way `OnBackPressedCallback.remove()` may be used.
     */
    private var backCallback: OnBackPressedCallback? = null

    // ---------------------------------------------------------------- host lifecycle

    /**
     * Binds the holder to the activity that is drawing it. Called on every composition (cheap and idempotent):
     * it points the WebView's context at the live activity and installs the Back callback.
     */
    fun attach(activity: ComponentActivity) {
        if (disposed) return
        this.activity = activity
        webContext?.baseContext = activity
        if (backHost !== activity) {
            backCallback?.remove()
            val callback = object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    goBack()
                }
            }
            activity.onBackPressedDispatcher.addCallback(callback)
            backCallback = callback
            backHost = activity
        }
        startNetworkWatch(activity.applicationContext)
    }

    fun detach(activity: ComponentActivity) {
        if (backHost === activity) {
            backCallback?.remove()
            backCallback = null
            backHost = null
        }
        if (this.activity === activity) this.activity = null
        // A retained WebView must not keep the destroyed activity reachable while it waits for the next one.
        if (webContext?.baseContext === activity) webContext?.baseContext = activity.applicationContext
    }

    /** The composable entered the tree: the page may render again. */
    fun onScreenShown() {
        screenVisible = true
        updateWebLifecycle()
    }

    /** The composable left the tree (another route): keep the page, stop it drawing in the background. */
    fun onScreenHidden() {
        screenVisible = false
        fullscreen.exit()
        updateWebLifecycle()
    }

    fun onHostResumed() {
        hostResumed = true
        updateWebLifecycle()
    }

    /** `onPause` (`MainActivity.java:945`): pause the page, flush cookies, drop a pending microphone grant. */
    fun onHostPaused() {
        hostResumed = false
        updateWebLifecycle()
        CookieManager.getInstance().flush()
        if (!requestingMicrophone) denyMicrophone()
    }

    /** `onDestroy` (`MainActivity.java:947-961`). */
    fun dispose() {
        if (disposed) return
        disposed = true
        denyMicrophone()
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        fullscreen.exit()
        network.stop()
        backCallback?.remove()
        backCallback = null
        backHost = null
        destroyWebView()
        // Nothing may keep the last window — or a lambda that closes over it — reachable once the screen is over.
        webContext?.let { wrapper -> wrapper.baseContext = wrapper.baseContext.applicationContext }
        actions = WebFallbackActions()
        activity = null
        io.shutdownNow()
    }

    private fun updateWebLifecycle() {
        val web = state.webView ?: return
        if (screenVisible && hostResumed) web.onResume() else web.onPause()
    }

    // ---------------------------------------------------------------- the page

    /**
     * Opens the page for [path] on [server]: `showService` (`MainActivity.java:226-264`) minus the header,
     * the progress bar and the bottom bar, which are the shell's (N-07).
     *
     * The WebView is created exactly once. Calling this again with the same server and path — returning from
     * another route, a recomposition, a rotation — only makes sure the location matches, so the page keeps its
     * state instead of reloading.
     */
    fun open(activity: ComponentActivity, server: String, path: String, restored: Bundle?) {
        if (disposed) return
        attach(activity)
        applyServer(server)
        if (this.server.isEmpty()) return

        val existing = state.webView
        if (existing != null) {
            // A new route target is navigated to; coming back to the same one keeps whatever the user was
            // reading, which is what a retained page is for (v0.1.29 kept the article open too).
            if (requestedPath != path) navigateTo(path)
            return
        }

        requestedPath = path
        state.currentPath = path
        val web = createWebView(activity)
        // `showService`: restore only when the saved state belongs to this very server ...
        val restoredHere = restored != null &&
            restored.getString(STATE_SERVER) == this.server &&
            web.restoreState(restored) != null &&
            // ... and only when what came back is still a page of this Hub.
            ServerAddress.sameOrigin(this.server, web.url)
        if (restoredHere) updateLocation(web.url) else navigate(state.currentPath)
    }

    /**
     * `showSetup` → `showService` threw the old WebView away the moment the address changed; nothing from the
     * previous server may stay reachable (`MainActivity.java:184-187`).
     */
    private fun applyServer(value: String) {
        if (value == server) return
        server = value
        if (state.webView != null) destroyWebView()
    }

    /** Returns the single WebView, creating it on first use. There is never a second one. */
    fun obtainWebView(activity: ComponentActivity): WebView {
        val existing = state.webView
        if (existing != null) {
            // The disposed `AndroidView` node may still be holding it for this frame; a View can only have one
            // parent, and the retained instance is what keeps the page alive.
            (existing.parent as? ViewGroup)?.removeView(existing)
            return existing
        }
        return createWebView(activity)
    }

    /** `showService`'s web setup (`MainActivity.java:244-260`), settings for settings. */
    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(activity: ComponentActivity): WebView {
        tearDownPage()
        val wrapper = webContext ?: MutableContextWrapper(activity).also { webContext = it }
        wrapper.baseContext = activity
        val web = WebView(wrapper)
        web.setBackgroundColor(HubDarkColors.background.toArgb())
        val settings = web.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.mediaPlaybackRequiresUserGesture = true
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.userAgentString =
            settings.userAgentString + " WatchCraftAndroid/" + BuildConfig.VERSION_NAME + " WatcherNtfy/2"
        settings.builtInZoomControls = false
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        web.webViewClient = ServiceClient(this)
        web.webChromeClient = ServiceChrome(this)
        web.setDownloadListener { url, userAgent, disposition, mime, _ ->
            download(url, userAgent, disposition, mime)
        }
        pageReady = false
        loadingFailed = false
        state.webView = web
        updateWebLifecycle()
        return web
    }

    private fun destroyWebView() {
        val web = state.webView ?: return
        state.webView = null
        pageReady = false
        loadingFailed = false
        (web.parent as? ViewGroup)?.removeView(web)
        web.stopLoading()
        web.destroy()
    }

    /** `showService`'s prologue: nothing from the previous page may answer a request for this one. */
    private fun tearDownPage() {
        denyMicrophone()
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        exportBytes = null
        pendingDownload = null
        downloadCookie = null
        state.documentRequest = null
    }

    /** A shell- or route-driven navigation to [path] (`navigate`, `MainActivity.java:383-391`). */
    fun navigateTo(path: String) {
        requestedPath = path
        navigate(path)
    }

    /**
     * `navigate` (`MainActivity.java:383-391`): a real anchor click when the page is ready, so SvelteKit keeps
     * the session and the page shell, and a plain load otherwise.
     */
    fun navigate(path: String) {
        val web = state.webView ?: return
        denyMicrophone()
        clearError()
        if (pageReady && !loadingFailed && ServerAddress.sameOrigin(server, web.url)) {
            web.evaluateJavascript(WebScripts.anchorNavigation(server, path), null)
        } else {
            web.loadUrl(server + path)
        }
    }

    /** `updateLocation`'s state half (`MainActivity.java:393-411`); the header and bottom bar are the shell's. */
    fun updateLocation(url: String?) {
        if (url == null || !ServerAddress.sameOrigin(server, url)) return
        val path = webPathOf(url)
        state.currentPath = currentLocationOf(url)
        state.title = Feature.titleFor(path)
        actions.onLocationChanged(
            WebLocation(location = state.currentPath, path = path.ifEmpty { "/" }, title = state.title),
        )
    }

    /**
     * `pageUrl` (`MainActivity.java:777`): the URL `Share this page` and `Open in browser` use, falling back to
     * the server root when the page is not on this Hub.
     */
    fun pageUrl(): String {
        val url = state.webView?.url
        return if (url != null && ServerAddress.sameOrigin(server, url)) url else "$server/"
    }

    /** The "Connection interrupted" card (`MainActivity.java:597-606`). */
    fun showError(message: String) {
        clearError()
        state.progressVisible = false
        state.error = message
    }

    fun clearError() {
        state.error = null
    }

    /**
     * `onRenderProcessGone` (`MainActivity.java:511-516`): Android took the renderer away, so the view is
     * dropped and destroyed and only the card is left — "Try again" is what builds a new page.
     */
    fun onRendererGone(view: WebView) {
        if (view !== state.webView) return
        destroyWebView()
        showError("The page was closed by Android. Reconnect to continue.")
    }

    /** The card's "Try again" (`MainActivity.java:603`): reload, or rebuild the page when Android took it. */
    fun retry() {
        val web = state.webView
        if (web != null) {
            clearError()
            web.reload()
            return
        }
        val host = activity ?: return
        createWebView(host)
        navigate(state.currentPath)
    }

    fun onProgressChanged(value: Int) {
        state.progress = value
        state.progressVisible = value != 100
    }

    /** `applyTvMode` (`MainActivity.java:628-639`): once per process, then one reload when it took effect. */
    fun applyTvMode(view: WebView) {
        if (tvModeApplied) return
        tvModeApplied = true
        view.evaluateJavascript(WebScripts.TV_MODE_PROBE) { value ->
            if (value != null && value.contains("applied")) view.reload()
        }
    }

    /** `autoCheckForUpdate` (`MainActivity.java:622-627`): once per launch, and only after a page settled. */
    fun checkForUpdateOnLaunch() {
        if (updateCheckedOnLaunch || disposed) return
        updateCheckedOnLaunch = true
        actions.onLaunchUpdateCheck()
    }

    // ---------------------------------------------------------------- microphone

    fun hasMicrophonePermission(): Boolean {
        val context = context() ?: return false
        return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    /** Keeps the page's request until the system prompt answers (`MainActivity.java:552`). */
    fun holdMicrophone(request: PermissionRequest) {
        denyMicrophone()
        microphoneRequest = request
    }

    /** Asks the composable to launch the system prompt: `requestingMicrophone = true; requestPermissions(...)`. */
    fun requestMicrophonePermission() {
        requestingMicrophone = true
        state.microphoneRequestId += 1
    }

    /** `grantMicrophone` (`MainActivity.java:572-578`): the origins are re-checked before the grant. */
    fun grantMicrophone() {
        val request = microphoneRequest
        microphoneRequest = null
        if (request == null) return
        val origin = request.origin?.toString()
        val page = state.webView?.url
        if (origin != null && page != null &&
            ServerAddress.sameOrigin(server, origin) &&
            ServerAddress.sameOrigin(server, page)
        ) {
            request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
        } else {
            request.deny()
        }
    }

    /** `denyMicrophone` (`MainActivity.java:579`). */
    fun denyMicrophone() {
        microphoneRequest?.deny()
        microphoneRequest = null
    }

    /** `onPermissionRequestCanceled` (`MainActivity.java:555`). */
    fun cancelMicrophone(request: PermissionRequest) {
        if (microphoneRequest === request) microphoneRequest = null
    }

    /** `onRequestPermissionsResult` for `RECORD_AUDIO` (`MainActivity.java:588-595`). */
    fun onMicrophonePermissionResult(granted: Boolean) {
        requestingMicrophone = false
        if (granted) {
            grantMicrophone()
        } else {
            denyMicrophone()
            toast("Microphone access was denied. You can still type your search.")
        }
    }

    // ---------------------------------------------------------------- fullscreen

    fun showFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        val host = activity
        if (host == null) {
            callback.onCustomViewHidden()
            return
        }
        fullscreen.show(host, view, callback)
    }

    fun exitFullscreen() {
        fullscreen.exit()
    }

    // ---------------------------------------------------------------- file chooser and document pickers

    /** `if (fileCallback != null) fileCallback.onReceiveValue(null); fileCallback = callback;` (`:523-525`). */
    fun replaceFileCallback(callback: ValueCallback<Array<Uri>>) {
        fileCallback?.onReceiveValue(null)
        fileCallback = callback
    }

    fun requestDocument(request: WebDocumentRequest) {
        state.documentRequest = request
    }

    /** The document picker could not be opened: the Java's three `ActivityNotFoundException` paths. */
    fun onDocumentRequestFailed(request: WebDocumentRequest) {
        when (request) {
            is WebDocumentRequest.PickFile -> {
                fileCallback?.onReceiveValue(null)
                fileCallback = null
                toast("No file picker is available.")
            }
            is WebDocumentRequest.SaveDownload -> {
                pendingDownload = null
                toast("No file picker is available. Try opening this page in your browser.")
            }
            is WebDocumentRequest.SaveExport -> toast("No file picker is available.")
        }
    }

    /** `onActivityResult` for `PICK_FILE` (`MainActivity.java:885-895`). */
    fun onFileChooserResult(resultCode: Int, data: Intent?) {
        val callback = fileCallback
        fileCallback = null
        if (callback == null) return
        var uris: Array<Uri>? = null
        val web = state.webView
        if (resultCode == Activity.RESULT_OK && data != null && web != null && ServerAddress.sameOrigin(server, web.url)) {
            val clip = data.clipData
            if (clip != null) {
                uris = Array(clip.itemCount) { index -> clip.getItemAt(index).uri }
            } else {
                data.data?.let { uri -> uris = arrayOf(uri) }
            }
        }
        callback.onReceiveValue(uris)
    }

    /** `onActivityResult` for `DOWNLOAD_FILE` (`MainActivity.java:896-902`). */
    fun onDownloadResult(resultCode: Int, data: Intent?) {
        val url = pendingDownload
        val origin = downloadOrigin
        val cookie = downloadCookie
        val agent = downloadAgent
        pendingDownload = null
        downloadCookie = null
        val destination = data?.data
        if (resultCode == Activity.RESULT_OK && destination != null && url != null && server == origin) {
            toast("Downloading… Keep The Hub open until the file is saved.")
            io.execute { saveDownload(url, origin, cookie, agent, destination) }
        }
    }

    /** `onActivityResult` for `EXPORT_FILE` (`MainActivity.java:903-908`). */
    fun onExportResult(resultCode: Int, data: Intent?) {
        val bytes = exportBytes
        exportBytes = null
        val destination = data?.data
        val resolver = contentResolver()
        if (resultCode != Activity.RESULT_OK || destination == null || bytes == null || server != exportOrigin) return
        if (resolver == null) return
        io.execute {
            try {
                val out: OutputStream = resolver.openOutputStream(destination) ?: throw IOException()
                out.use { stream ->
                    stream.write(bytes)
                    main.post { toast("Export saved.") }
                }
            } catch (e: Exception) {
                main.post { toast("Could not save this export. Check available storage and try again.") }
            }
        }
    }

    // ---------------------------------------------------------------- downloads and exports

    /**
     * The `DownloadListener` (`MainActivity.java:808-821`): a `blob:` URL is the page's own export, an outside
     * link leaves the app, and everything else is written to a document the user picks.
     */
    fun download(url: String, userAgent: String?, contentDisposition: String?, mime: String?) {
        if (url.startsWith("blob:")) {
            exportBlob(url, mime)
            return
        }
        if (!ServerAddress.sameOrigin(server, url)) {
            openExternal(url)
            return
        }
        val name = URLUtil.guessFileName(url, contentDisposition, mime).replace(Regex("[^a-zA-Z0-9._ -]"), "_")
        pendingDownload = url
        downloadOrigin = server
        downloadCookie = CookieManager.getInstance().getCookie(url)
        downloadAgent = userAgent
        val save = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (mime.isNullOrEmpty()) "application/octet-stream" else mime)
            .putExtra(Intent.EXTRA_TITLE, name.trim().ifEmpty { "the-hub-download" })
        state.documentRequest = WebDocumentRequest.SaveDownload(save)
    }

    /**
     * `saveDownload` (`MainActivity.java:822-853`): redirects stay on the server's origin so the cookie can
     * never reach a third-party host, and a failed transfer deletes the half-written document.
     */
    private fun saveDownload(url: String, origin: String, cookie: String?, agent: String?, destination: Uri) {
        val resolver = contentResolver()
        var connection: HttpURLConnection? = null
        try {
            var next = url
            for (redirects in 0..5) {
                if (!ServerAddress.sameOrigin(origin, next)) throw IOException("External download redirect blocked")
                connection = URL(next).openConnection() as HttpURLConnection
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                if (cookie != null) connection.setRequestProperty("Cookie", cookie)
                if (agent != null) connection.setRequestProperty("User-Agent", agent)
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("Missing redirect address")
                    next = URL(URL(next), location).toString()
                    connection.disconnect()
                    connection = null
                    continue
                }
                if (code != 200) throw IOException("HTTP $code")
                val input: InputStream = connection.inputStream
                input.use { source ->
                    val out = resolver?.openOutputStream(destination, "wt") ?: throw IOException("No destination")
                    out.use { sink -> pump(source, sink) }
                }
                main.post { toast("Download saved.") }
                return
            }
            throw IOException("Too many redirects")
        } catch (e: Exception) {
            if (resolver != null) {
                try {
                    DocumentsContract.deleteDocument(resolver, destination)
                } catch (ignored: Exception) {
                    // Some providers do not allow deleting the partial document.
                }
            }
            main.post { toast("Download failed. Check your connection or open this page in your browser.") }
        } finally {
            connection?.disconnect()
        }
    }

    private fun pump(source: InputStream, sink: OutputStream) {
        val block = ByteArray(65536)
        while (!Thread.currentThread().isInterrupted) {
            val read = source.read(block)
            if (read == -1) break
            sink.write(block, 0, read)
        }
        if (Thread.currentThread().isInterrupted) throw IOException("Download interrupted")
    }

    /**
     * `exportBlob` (`MainActivity.java:854-863`): only a `blob:` URL of the page the user is on, read with a
     * one-off window property because `evaluateJavascript` cannot await a promise and no JS bridge exists.
     */
    private fun exportBlob(url: String, mime: String?) {
        val web = state.webView
        if (web == null || !ServerAddress.sameOrigin(server, web.url) || !url.startsWith("blob:$server/")) {
            toast("This download is unavailable.")
            return
        }
        val token = "__wcExport" + System.nanoTime()
        web.evaluateJavascript(WebScripts.startExport(token, url), null)
        pollExport(token, server, mime, 0)
    }

    private fun pollExport(token: String, origin: String, mime: String?, count: Int) {
        val web = state.webView
        if (disposed || web == null || origin != server || !ServerAddress.sameOrigin(origin, web.url)) return
        web.postDelayed({
            val current = state.webView
            if (disposed || current == null || origin != server || !ServerAddress.sameOrigin(origin, current.url)) {
                return@postDelayed
            }
            current.evaluateJavascript(WebScripts.readExport(token)) { result ->
                val live = state.webView
                if (disposed || live == null || origin != server || !ServerAddress.sameOrigin(origin, live.url)) {
                    return@evaluateJavascript
                }
                if (result == null || result == "null") {
                    if (count < WebScripts.EXPORT_POLL_ATTEMPTS) {
                        pollExport(token, origin, mime, count + 1)
                    } else {
                        toast("Export timed out. Try your browser.")
                    }
                    return@evaluateJavascript
                }
                live.evaluateJavascript(WebScripts.dropExport(token), null)
                try {
                    val value = JSONTokener(result).nextValue()
                    if (value !is String) throw IllegalArgumentException()
                    val data = value
                    val comma = data.indexOf(',')
                    if (comma < 0 || data.length > WebScripts.MAX_EXPORT_BYTES * 1.4) throw IllegalArgumentException()
                    exportBytes = Base64.decode(data.substring(comma + 1), Base64.DEFAULT)
                    exportOrigin = origin
                    val save = Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(if (mime.isNullOrEmpty()) "application/octet-stream" else mime)
                        .putExtra(
                            Intent.EXTRA_TITLE,
                            if (mime != null && mime.contains("json")) "the-hub-export.json" else "the-hub-export",
                        )
                    state.documentRequest = WebDocumentRequest.SaveExport(save)
                } catch (e: Exception) {
                    exportBytes = null
                    toast(
                        "This export could not be saved. Exports up to 16 MB are supported; " +
                            "try your browser for larger files.",
                    )
                }
            }
        }, WebScripts.EXPORT_POLL_MS)
    }

    /** `openExternal` (`MainActivity.java:801-807`). */
    fun openExternal(url: String) {
        val uri = Uri.parse(url)
        val scheme = uri.scheme
        if (!(ServerAddress.isWebLink(url) || scheme == "mailto" || scheme == "tel")) {
            toast("This link type is not supported.")
            return
        }
        val host = activity
        if (host == null) return
        try {
            host.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (e: ActivityNotFoundException) {
            toast("No app is available to open this link.")
        }
    }

    // ---------------------------------------------------------------- back

    /**
     * `goBack` / `historyBack` (`MainActivity.java:920-935`), without the parts that belong to other files: the
     * menu sheet (N-11) and the setup screen. When the page has nothing left to go back to, the press falls
     * through to the navigation layer, which owns "pop the route / go to the start page / finish".
     */
    private fun goBack() {
        if (fullscreen.showing) {
            exitFullscreen()
            return
        }
        val web = state.webView
        if (web != null && pageReady && !loadingFailed && ServerAddress.sameOrigin(server, web.url)) {
            // An open article or dialog closes first, leaving the list underneath where it was.
            web.evaluateJavascript(WebScripts.BACK_PROBE) { handled ->
                if (handled != "true") historyBack()
            }
            return
        }
        historyBack()
    }

    private fun historyBack() {
        val web = state.webView
        if (web != null) {
            if (web.canGoBack()) {
                clearError()
                web.goBack()
                return
            }
            fallThroughBack()
            return
        }
        // v0.1.29 with no WebView consumed the press without doing anything; only the card's buttons helped.
    }

    private fun fallThroughBack() {
        val host = backHost ?: return
        val callback = backCallback ?: return
        val dispatcher = host.onBackPressedDispatcher
        // Disabled only around the dispatch, so the next press is ours again.
        callback.isEnabled = false
        dispatcher.onBackPressed()
        callback.isEnabled = true
    }

    // ---------------------------------------------------------------- saved state

    /** `onSaveInstanceState` (`MainActivity.java:941-944`): the page's own state plus the server it belongs to. */
    fun captureState(): Bundle {
        val bundle = Bundle()
        val web = state.webView ?: return bundle
        if (!ServerAddress.sameOrigin(server, web.url)) return bundle
        web.saveState(bundle)
        bundle.putString(STATE_SERVER, server)
        return bundle
    }

    // ---------------------------------------------------------------- odds and ends

    private fun startNetworkWatch(context: Context?) {
        if (networkWatching || context == null) return
        networkWatching = true
        network.watch(context) { retryWhenOnline() }
    }

    /** `retryWhenOnline` (`MainActivity.java:618-620`): a boot that beat Wi-Fi must not leave the card up. */
    private fun retryWhenOnline() {
        main.post {
            val web = state.webView
            if (!disposed && web != null && loadingFailed) {
                clearError()
                web.reload()
            }
        }
    }

    private fun toast(message: String) {
        if (disposed) return
        val context = context() ?: return
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    private fun context(): Context? = activity ?: state.webView?.context ?: webContext

    private fun contentResolver(): ContentResolver? = activity?.contentResolver ?: webContext?.contentResolver

    /** `ConnectivityManager.registerDefaultNetworkCallback` with the Java's swallow-on-failure (`:610-616`). */
    private class NetworkWatcher {
        private var manager: ConnectivityManager? = null
        private var callback: ConnectivityManager.NetworkCallback? = null

        fun watch(context: Context, onAvailable: () -> Unit) {
            val service = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val networkCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    onAvailable()
                }
            }
            manager = service
            callback = networkCallback
            try {
                service.registerDefaultNetworkCallback(networkCallback)
            } catch (e: Exception) {
                manager = null
                callback = null
            }
        }

        fun stop() {
            val service = manager ?: return
            val networkCallback = callback ?: return
            manager = null
            callback = null
            try {
                service.unregisterNetworkCallback(networkCallback)
            } catch (e: Exception) {
                // Already gone, or the process is on its way out.
            }
        }
    }

    private companion object {
        const val STATE_SERVER = "webServer"
    }
}

/**
 * Holds [WebFallbackHolder] for as long as the activity lives (see the class comment on the holder for why
 * this and not the container). The store owner passed by the screen is the activity, so a nav back-stack
 * pop to another route does not clear it — only leaving the app does.
 */
internal class WebFallbackViewModel : ViewModel() {

    val holder = WebFallbackHolder()

    override fun onCleared() {
        holder.dispose()
    }
}
