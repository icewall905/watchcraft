package org.watchcraft.android.ui.video

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Rational
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView

/**
 * The window-level parts of watching: the screen stays on, the system bars go away, and a phone puts the video
 * in a picture-in-picture window when the viewer leaves.
 *
 * All three are `DisposableEffect`s keyed on what they follow, so they are undone when the screen leaves
 * composition — the shell's header and rail come back into a normal window, a paused television may sleep, and
 * PiP stops being armed for a video nobody is watching.
 *
 * @param phone whether this device can use PiP at all: a television never enters it.
 */
@Composable
internal fun WatchWindowEffects(phone: Boolean) {
    val view = LocalView.current
    val activity = LocalContext.current.findActivity()

    // The web player holds a screen wake lock while a video plays (`navigator.wakeLock`); the Android
    // equivalent is the window flag, set on the ComposeView so it is exactly as long-lived as this screen.
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // Fullscreen: the shell is edge-to-edge already (`enableEdgeToEdge`), so hiding the bars is all that is
    // left between the video and the edges of the panel.
    DisposableEffect(activity) {
        val window = activity?.window
        val restore = window?.let(::hideSystemBars)
        onDispose { restore?.invoke() }
    }

    // PiP, armed rather than entered: `setAutoEnterEnabled` lets the system shrink the video when the viewer
    // presses Home, with no `onUserLeaveHint` in the activity and nothing to unwind if they come straight back.
    val pipActivity = activity.takeIf { phone }
    DisposableEffect(pipActivity) {
        val armed = pipActivity?.let { WatchPip.arm(it, armed = true) } == true
        onDispose { if (armed) WatchPip.arm(pipActivity, armed = false) }
    }
}

/**
 * Picture-in-picture, as far as this screen can take it.
 *
 * Two conditions have to hold before anything happens, and both are asked rather than assumed: the device has
 * to offer the feature, and the activity has to allow it. The second one is the manifest's
 * `android:supportsPictureInPicture="true"` — a flag on `app/MainActivity`, which this ticket does not own, so
 * [arm] answers `false` on today's build and the screen simply does not use PiP. When N-07's activity gains the
 * flag (with `configChanges` covering `screenSize|smallestScreenSize|screenLayout|orientation`), this works
 * with no change here.
 *
 * Exception-swallowing is deliberate: `setPictureInPictureParams` throws when the activity does not support
 * PiP, and a television that cannot enter it is not an error worth failing a video over.
 */
internal object WatchPip {

    /** The video is 16:9, so the window is. */
    val Aspect: Rational = Rational(16, 9)

    /** Arms or disarms auto-enter; `true` when the system accepted it. */
    fun arm(activity: Activity, armed: Boolean): Boolean {
        if (!supports(activity) || Build.VERSION.SDK_INT < AUTO_ENTER_API) return false
        return runCatching {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Aspect)
                .setAutoEnterEnabled(armed)
                .build()
            activity.setPictureInPictureParams(params)
            true
        }.getOrDefault(false)
    }

    /** Whether this device has the feature at all. The activity's manifest flag is checked by [arm]'s `runCatching`. */
    fun supports(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /** `PictureInPictureParams.Builder.setAutoEnterEnabled` arrived in Android 12. */
    private const val AUTO_ENTER_API = Build.VERSION_CODES.S
}

/**
 * Hides the status and navigation bars, returning the call that puts them back.
 *
 * The two branches are the platform's own: `WindowInsetsController` from Android 11, the deprecated
 * `systemUiVisibility` flags below it, which is what `minSdk 26` still has to cover. The behaviour is
 * transient-by-swipe so a viewer can always get the bars back with one gesture without leaving the video.
 */
private fun hideSystemBars(window: Window): () -> Unit {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val controller = window.insetsController
        if (controller != null) {
            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsets.Type.systemBars())
            return { controller.show(WindowInsets.Type.systemBars()) }
        }
        return {}
    }
    @Suppress("DEPRECATION")
    val decor = window.decorView
    @Suppress("DEPRECATION")
    val previous = decor.systemUiVisibility
    @Suppress("DEPRECATION")
    decor.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    return {
        @Suppress("DEPRECATION")
        decor.systemUiVisibility = previous
    }
}

/** The activity a Compose screen is drawn in, or `null` in a preview or a test. */
internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
