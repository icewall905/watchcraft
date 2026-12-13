package org.watchcraft.android.ui.menu

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.provider.Settings
import java.net.Inet4Address

/**
 * The System sheet's launch table: for each item, which Android screens to try, best first.
 *
 * This is the app's permanent way out of itself on a device whose home screen it is and whose remote has no
 * other route to Settings, so nothing here may dead-end: every item ends in a screen that exists on every
 * Android ([Settings.ACTION_SETTINGS]) or, for the Google TV home, is hidden when it is not installed. Kept as
 * data, apart from the code that starts activities, so a JVM test can pin the order and the fallback toast.
 */
internal enum class SystemItem { AndroidSettings, DeveloperOptions, Wifi, HomeApp, GoogleTvHome, DeviceMode }

/** One screen to try, and the message to show if it is the one that opened (a fallback explains itself). */
internal data class SystemLaunch(val action: String, val toastWhenUsed: String? = null)

/** The Google TV launcher's package; the item is hidden when it cannot be resolved. */
internal const val GOOGLE_TV_LAUNCHER = "com.google.android.apps.tv.launcherx"

/** Candidate screens per item, first one that opens wins. Empty for items that are not an intent. */
internal fun systemLaunches(item: SystemItem): List<SystemLaunch> = when (item) {
    SystemItem.AndroidSettings -> listOf(SystemLaunch(Settings.ACTION_SETTINGS))
    // Developer options is absent until "Build" is pressed 7 times, and some builds refuse the direct action.
    SystemItem.DeveloperOptions -> listOf(
        SystemLaunch(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        SystemLaunch(Settings.ACTION_DEVICE_INFO_SETTINGS, MenuText.SYSTEM_UNLOCK_DEVELOPER),
        SystemLaunch(Settings.ACTION_SETTINGS),
    )
    SystemItem.Wifi -> listOf(SystemLaunch(Settings.ACTION_WIFI_SETTINGS), SystemLaunch(Settings.ACTION_SETTINGS))
    SystemItem.HomeApp -> listOf(SystemLaunch(Settings.ACTION_HOME_SETTINGS), SystemLaunch(Settings.ACTION_SETTINGS))
    SystemItem.GoogleTvHome, SystemItem.DeviceMode -> emptyList()
}

/**
 * Tries [candidates] in order through [start], which reports whether the screen opened; returns the one that did
 * (so the caller can show its toast), or `null` when none did.
 */
internal fun firstLaunched(candidates: List<SystemLaunch>, start: (SystemLaunch) -> Boolean): SystemLaunch? =
    candidates.firstOrNull { candidate -> start(candidate) }

/** The Android screen for [item]; a toast when it needed a fallback explained, or when nothing opened. */
internal fun launchSystemItem(context: Context, item: SystemItem, toast: (String) -> Unit) {
    val opened = firstLaunched(systemLaunches(item)) { candidate ->
        try {
            context.startActivity(Intent(candidate.action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (notFound: ActivityNotFoundException) {
            false
        } catch (refused: SecurityException) {
            false
        }
    }
    if (opened == null) toast(MenuText.NO_SETTINGS_APP) else opened.toastWhenUsed?.let(toast)
}

/** The intent that opens the Google TV home, or `null` when that launcher is not on this device. */
internal fun googleTvHomeIntent(context: Context): Intent? {
    val pm = context.packageManager
    val explicit = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(GOOGLE_TV_LAUNCHER)
    val resolved = if (pm.resolveActivity(explicit, 0) != null) explicit else null
    val launch = resolved ?: pm.getLeanbackLaunchIntentForPackage(GOOGLE_TV_LAUNCHER)
        ?: pm.getLaunchIntentForPackage(GOOGLE_TV_LAUNCHER)
    return launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun openGoogleTvHome(context: Context, toast: (String) -> Unit) {
    val intent = googleTvHomeIntent(context)
    if (intent == null) {
        toast(MenuText.NO_SETTINGS_APP)
        return
    }
    try {
        context.startActivity(intent)
    } catch (notFound: ActivityNotFoundException) {
        toast(MenuText.NO_SETTINGS_APP)
    } catch (refused: SecurityException) {
        toast(MenuText.NO_SETTINGS_APP)
    }
}

/** The read-only line under the System sheet's rows: address, adb, version. */
internal fun systemStatus(ip: String?, adbEnabled: Boolean?, versionName: String): String {
    val network = ip ?: "no network"
    val adb = when (adbEnabled) {
        true -> "adb on"
        false -> "adb off"
        null -> "adb unknown"
    }
    return "$network · $adb · The Hub $versionName"
}

/** The active network's IPv4 address, or `null` (offline, or IPv6-only). */
internal fun deviceIpv4(context: Context): String? {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val network = manager.activeNetwork ?: return null
    return manager.getLinkProperties(network)?.linkAddresses
        ?.map { it.address }
        ?.filterIsInstance<Inet4Address>()
        ?.firstOrNull { !it.isLoopbackAddress }
        ?.hostAddress
}

/** `Settings.Global.ADB_ENABLED`, or `null` when the platform will not say. */
internal fun adbEnabled(context: Context): Boolean? = try {
    Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
} catch (refused: SecurityException) {
    null
}
