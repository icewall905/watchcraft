package org.watchcraft.android.app

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/** Which of the app's layouts a device gets: an adaptive screen picks one of these, not a separate APK. */
enum class DeviceClass { TV, TABLET, PHONE }

/** The smallest width (dp) from which Android itself calls a screen a tablet. */
const val TABLET_MIN_WIDTH_DP = 600

/**
 * What the viewer asked for in the System sheet, over what the device reports.
 *
 * [AUTO] trusts detection. [TV] forces the television layout and [TOUCH] forces a width-based phone or tablet:
 * a set-top box that reports neither leanback nor a television mode (or one that fakes a touchscreen) would
 * otherwise draw a touch layout nobody can drive with a remote, and the only way out is a sheet the layout
 * itself hides — so the override has to win over every signal.
 */
enum class DeviceMode {
    AUTO, TV, TOUCH;

    /** The next mode in the System sheet's row: Auto, then TV, then Touch, then round again. */
    fun next(): DeviceMode = entries[(ordinal + 1) % entries.size]

    companion object {
        /** A stored name back to a mode; anything unknown (a newer build's value) is [AUTO]. */
        fun parse(stored: String?): DeviceMode = entries.firstOrNull { it.name == stored } ?: AUTO
    }
}

/**
 * Classifies a device from values a caller supplies, so the decision is testable without a device.
 *
 * A television is what the system reports ([Configuration.UI_MODE_TYPE_TELEVISION]), a device that ships the
 * leanback feature, or a device with no touchscreen at all — Google TV devices report all three, an Android TV
 * stick may report only one, and a phone never reports leanback and always has a touchscreen. Everything else
 * splits on width, because a large phone in landscape is not a tablet and a small tablet is not a phone.
 * [mode] other than [DeviceMode.AUTO] overrides the signals above.
 */
fun deviceClass(
    uiModeType: Int,
    leanback: Boolean,
    touchscreen: Boolean,
    smallestScreenWidthDp: Int,
    mode: DeviceMode = DeviceMode.AUTO,
): DeviceClass = when {
    mode == DeviceMode.TV -> DeviceClass.TV
    mode == DeviceMode.AUTO &&
        (uiModeType == Configuration.UI_MODE_TYPE_TELEVISION || leanback || !touchscreen) -> DeviceClass.TV
    smallestScreenWidthDp >= TABLET_MIN_WIDTH_DP -> DeviceClass.TABLET
    else -> DeviceClass.PHONE
}

/** Reads the device's own signals; [deviceClass] does the deciding. */
fun detectDeviceClass(context: Context, mode: DeviceMode = DeviceMode.AUTO): DeviceClass = deviceClass(
    uiModeType = context.getSystemService(UiModeManager::class.java)?.currentModeType ?: Configuration.UI_MODE_TYPE_NORMAL,
    leanback = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
    touchscreen = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN),
    smallestScreenWidthDp = context.resources.configuration.smallestScreenWidthDp,
    mode = mode,
)
