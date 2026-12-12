package org.watchcraft.android.ui.web

import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.watchcraft.android.ServerAddress

/**
 * `MainActivity.ServiceClient` (`MainActivity.java:464-517`), moved out of the activity unchanged.
 *
 * The only new branch is the native-route interception in [shouldOverrideUrlLoading]; everything else —
 * including the strings the error card shows — is the same call, in the same order, with the same state
 * changes as v0.1.29.
 */
internal class ServiceClient(private val holder: WebFallbackHolder) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val decision = decideWebRequest(
            request = WebLoadRequest(
                url = request.url.toString(),
                mainFrame = request.isForMainFrame,
                gesture = request.hasGesture(),
            ),
            server = holder.server,
            nativeScreens = holder.actions.nativeScreens,
            gate = holder.actions.gate,
            currentPageUrl = view.url,
        )
        return when (decision) {
            WebRequestDecision.LoadInWebView -> false
            is WebRequestDecision.NavigateNative -> {
                holder.actions.onNativeRoute(decision.path, decision.url)
                true
            }
            is WebRequestDecision.OpenExternal -> {
                holder.denyMicrophone()
                holder.openExternal(decision.url)
                true
            }
            is WebRequestDecision.WatcherLink -> {
                decision.action?.let { action -> holder.actions.onWatcherLink(action, decision.url) }
                true
            }
        }
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        holder.denyMicrophone()
        if (!ServerAddress.sameOrigin(holder.server, url)) {
            view.stopLoading()
            holder.showError("This page is outside your Hub server.")
            return
        }
        holder.pageReady = false
        holder.loadingFailed = false
        holder.clearError()
        holder.state.progressVisible = true
        holder.updateLocation(url)
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (!ServerAddress.sameOrigin(holder.server, url)) return
        holder.pageReady = !holder.loadingFailed
        holder.state.progressVisible = false
        CookieManager.getInstance().flush()
        // Older servers work too: remove only the duplicate web navigation, leaving profile/AI controls intact.
        view.evaluateJavascript(WebScripts.injectShellCss(), null)
        if (!holder.loadingFailed) holder.clearError()
        holder.updateLocation(url)
        if (!holder.loadingFailed) {
            holder.applyTvMode(view)
            // Once per start, and only after the screen has settled: a launch never waits on GitHub.
            view.postDelayed({ holder.checkForUpdateOnLaunch() }, UPDATE_CHECK_DELAY_MS)
        }
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        holder.denyMicrophone()
        holder.updateLocation(url)
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (!request.isForMainFrame) return
        holder.loadingFailed = true
        holder.showError("Can't reach your Hub server. Check your network or VPN, then try again.")
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
        if (!request.isForMainFrame) return
        holder.loadingFailed = true
        holder.showError(
            "Your server returned HTTP " + response.statusCode + ". Try again or check the server address.",
        )
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel()
        holder.loadingFailed = true
        holder.showError("The HTTPS certificate could not be verified. Check your server's certificate before reconnecting.")
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        if (view !== holder.state.webView) return true
        holder.onRendererGone(view)
        return true
    }
}

/** `view.postDelayed(MainActivity.this::autoCheckForUpdate, 8000)` (`MainActivity.java:499-500`). */
internal const val UPDATE_CHECK_DELAY_MS = 8000L
