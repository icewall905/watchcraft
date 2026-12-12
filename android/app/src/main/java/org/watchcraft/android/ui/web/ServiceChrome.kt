package org.watchcraft.android.ui.web

import android.content.Intent
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import org.watchcraft.android.AcceptTypes
import org.watchcraft.android.ServerAddress

/**
 * `MainActivity.ServiceChrome` (`MainActivity.java:518-569`), moved out of the activity unchanged.
 *
 * The three `startActivityForResult` calls the Java made here (file chooser, download destination, export
 * destination) become [WebDocumentRequest] values that `WebFallbackScreen` launches with
 * `rememberLauncherForActivityResult`; the two permission calls become [WebFallbackHolder.requestMicrophonePermission]
 * and a `RequestPermission` launcher. The fullscreen custom view keeps going straight to the window.
 */
internal class ServiceChrome(private val holder: WebFallbackHolder) : WebChromeClient() {

    override fun onProgressChanged(view: WebView, newProgress: Int) {
        holder.onProgressChanged(newProgress)
    }

    override fun onShowFileChooser(
        view: WebView,
        callback: ValueCallback<Array<Uri>>,
        params: FileChooserParams,
    ): Boolean {
        if (!ServerAddress.sameOrigin(holder.server, view.url)) {
            callback.onReceiveValue(null)
            return true
        }
        holder.replaceFileCallback(callback)
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        val types = AcceptTypes.mimeTypes(params.acceptTypes) { extension ->
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        }
        if (types.isNotEmpty()) pick.putExtra(Intent.EXTRA_MIME_TYPES, types)
        pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
        holder.requestDocument(WebDocumentRequest.PickFile(pick))
        return true
    }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        holder.showFullscreen(view, callback)
    }

    override fun onHideCustomView() {
        holder.exitFullscreen()
    }

    override fun onPermissionRequest(request: PermissionRequest) {
        val page = holder.state.webView?.url
        val origin = request.origin?.toString()
        if (page == null || origin == null ||
            !ServerAddress.sameOrigin(holder.server, origin) ||
            !ServerAddress.sameOrigin(holder.server, page)
        ) {
            request.deny()
            return
        }
        val audio = request.resources?.any { resource -> resource == PermissionRequest.RESOURCE_AUDIO_CAPTURE } == true
        if (!audio || !holder.server.startsWith("https://")) {
            request.deny()
            return
        }
        holder.holdMicrophone(request)
        if (holder.hasMicrophonePermission()) holder.grantMicrophone() else holder.requestMicrophonePermission()
    }

    override fun onPermissionRequestCanceled(request: PermissionRequest) {
        holder.cancelMicrophone(request)
    }

    /**
     * `onCreateWindow` (`MainActivity.java:556-568`): a popup is only honoured for a real gesture, and it never
     * becomes a second browser — the first URL it asks for is loaded in the one WebView or handed to another app.
     */
    override fun onCreateWindow(
        view: WebView,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message,
    ): Boolean {
        if (!isUserGesture) return false
        val popup = WebView(view.context)
        popup.webViewClient = object : WebViewClient() {
            private var handled = false

            override fun onPageStarted(child: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (handled || url == "about:blank") return
                handled = true
                child.stopLoading()
                if (ServerAddress.sameOrigin(holder.server, url)) {
                    holder.state.webView?.loadUrl(url)
                } else {
                    holder.openExternal(url)
                }
                child.destroy()
            }
        }
        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
        transport.webView = popup
        resultMsg.sendToTarget()
        return true
    }
}
