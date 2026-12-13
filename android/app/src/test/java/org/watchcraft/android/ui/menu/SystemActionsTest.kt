package org.watchcraft.android.ui.menu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.app.DeviceMode

class SystemActionsTest {
    @Test
    fun developerOptionsFallBackToBuildInfoWithAToast() {
        val candidates = systemLaunches(SystemItem.DeveloperOptions)
        assertEquals("android.settings.APPLICATION_DEVELOPMENT_SETTINGS", candidates[0].action)
        assertEquals("android.settings.DEVICE_INFO_SETTINGS", candidates[1].action)
        assertEquals("Press Build 7 times to unlock Developer options", candidates[1].toastWhenUsed)
        assertEquals("android.settings.SETTINGS", candidates.last().action)
    }

    @Test
    fun firstResolvableWins() {
        val candidates = systemLaunches(SystemItem.DeveloperOptions)
        val used = firstLaunched(candidates) { it.action != candidates[0].action }
        assertEquals(candidates[1], used)
    }

    @Test
    fun nothingOpeningIsReported() {
        assertNull(firstLaunched(systemLaunches(SystemItem.Wifi)) { false })
    }

    @Test
    fun everyIntentItemEndsInGenericSettings() {
        for (item in listOf(SystemItem.AndroidSettings, SystemItem.DeveloperOptions, SystemItem.Wifi, SystemItem.HomeApp)) {
            assertEquals(item.name, "android.settings.SETTINGS", systemLaunches(item).last().action)
        }
        assertEquals("android.settings.WIFI_SETTINGS", systemLaunches(SystemItem.Wifi).first().action)
        assertEquals("android.settings.HOME_SETTINGS", systemLaunches(SystemItem.HomeApp).first().action)
    }

    @Test
    fun googleTvRowIsHiddenUnlessAvailable() {
        assertTrue(systemEntries(googleTv = false, mode = DeviceMode.AUTO).none { it.item == SystemItem.GoogleTvHome })
        assertTrue(systemEntries(googleTv = true, mode = DeviceMode.AUTO).any { it.item == SystemItem.GoogleTvHome })
    }

    @Test
    fun deviceModeRowShowsTheCurrentMode() {
        val row = systemEntries(false, DeviceMode.TV).single { it.item == SystemItem.DeviceMode }.row
        assertTrue(row.detail.orEmpty().startsWith("TV."))
    }

    @Test
    fun statusLine() {
        assertEquals("192.168.1.5 · adb on · The Hub 1.2.3", systemStatus("192.168.1.5", true, "1.2.3"))
        assertEquals("no network · adb unknown · The Hub 1", systemStatus(null, null, "1"))
    }
}
