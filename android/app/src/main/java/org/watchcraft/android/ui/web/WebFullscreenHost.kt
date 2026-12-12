package org.watchcraft.android.ui.web

import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity

/**
 * The fullscreen custom view a page's `<video>` asks for (`MainActivity.java:534-545`, `911-919`).
 *
 * v0.1.29 added the view to the activity's root and hid the shell under it; here the view goes into the
 * activity's content view — the same place, above the Compose tree — so a Compose screen does not have to
 * remember, redraw or re-measure a SurfaceView while it is fullscreen. The system bars and the keep-screen-on
 * flag are window state, which is why this class needs the activity and not just the composable.
 */
internal class WebFullscreenHost(private val onChanged: (Boolean) -> Unit) {

    private var customView: View? = null
    private var callback: WebChromeClient.CustomViewCallback? = null
    private var host: ComponentActivity? = null

    /** True while a page's video owns the screen; Back exits this first (`MainActivity.java:921`). */
    val showing: Boolean get() = customView != null

    /**
     * `onShowCustomView`. A second request while one is showing is answered with `onCustomViewHidden()`, as
     * the Java did, so the page can never end up with two videos believing they are fullscreen.
     */
    fun show(activity: ComponentActivity, view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        customView = view
        this.callback = callback
        host = activity
        activity.addContentView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars(activity)
        onChanged(true)
    }

    /**
     * `exitFullscreen`: remove the view, show the shell again, tell the page the custom view is hidden, drop
     * the keep-screen-on flag and bring the system bars back.
     */
    fun exit() {
        val view = customView ?: return
        val activity = host
        (view.parent as? ViewGroup)?.removeView(view)
        customView = null
        host = null
        callback?.onCustomViewHidden()
        callback = null
        onChanged(false)
        if (activity != null) {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            showSystemBars(activity)
            activity.window.decorView.requestApplyInsets()
        }
    }

    private fun hideSystemBars(activity: ComponentActivity) {
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = activity.window.insetsController
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            activity.window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    private fun showSystemBars(activity: ComponentActivity) {
        if (Build.VERSION.SDK_INT >= 30) {
            activity.window.insetsController?.show(WindowInsets.Type.systemBars())
        } else {
            @Suppress("DEPRECATION")
            activity.window.decorView.systemUiVisibility = 0
        }
    }
}
