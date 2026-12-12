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
 * Classifies a device from values a caller supplies, so the decision is testable without a device.
 *
 * A television is either what the system reports ([Configuration.UI_MODE_TYPE_TELEVISION]) or a device
 * that ships the leanback feature — Google TV devices report both, an Android TV stick may report only
 * one, and a phone never reports leanback. Everything else splits on width, because a large phone in
 * landscape is not a tablet and a small tablet is not a phone.
 */
fun deviceClass(uiModeType: Int, leanback: Boolean, smallestScreenWidthDp: Int): DeviceClass = when {
    uiModeType == Configuration.UI_MODE_TYPE_TELEVISION || leanback -> DeviceClass.TV
    smallestScreenWidthDp >= TABLET_MIN_WIDTH_DP -> DeviceClass.TABLET
    else -> DeviceClass.PHONE
}

/** Reads the device's own signals once, at startup; [deviceClass] does the deciding. */
fun detectDeviceClass(context: Context): DeviceClass = deviceClass(
    uiModeType = context.getSystemService(UiModeManager::class.java)?.currentModeType ?: Configuration.UI_MODE_TYPE_NORMAL,
    leanback = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
    smallestScreenWidthDp = context.resources.configuration.smallestScreenWidthDp,
)
