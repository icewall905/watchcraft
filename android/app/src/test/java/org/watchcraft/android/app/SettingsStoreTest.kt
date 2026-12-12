package org.watchcraft.android.app

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mapping between [Settings] and the stored preferences, without a device or a file. */
class SettingsStoreTest {
    @Test
    fun defaultsAreTheShellsDefaults() = runTest {
        val store = SettingsStore(MemoryDataStore())

        assertEquals(
            Settings(
                server = "",
                httpAllowed = false,
                activeProfileId = null,
                nativeScreens = true,
                landing = "/",
                navSlots = listOf(null, null, null, null),
            ),
            store.current(),
        )
    }

    @Test
    fun everySettingSurvivesARoundTrip() = runTest {
        val store = SettingsStore(MemoryDataStore())

        store.setServer("https://hub.tdgs.org")
        store.setHttpAllowed(true)
        store.setActiveProfile(7)
        store.setNativeScreens(false)
        store.setLanding("/music")
        store.setNavSlots(listOf("/shorts", null, "/jellyfin", "/today"))

        assertEquals(
            Settings(
                server = "https://hub.tdgs.org",
                httpAllowed = true,
                activeProfileId = 7,
                nativeScreens = false,
                landing = "/music",
                navSlots = listOf("/shorts", null, "/jellyfin", "/today"),
            ),
            store.current(),
        )
    }

    @Test
    fun clearingTheProfileReturnsToNoChoice() = runTest {
        val store = SettingsStore(MemoryDataStore())

        store.setActiveProfile(3)
        assertEquals(3L, store.current().activeProfileId)
        store.setActiveProfile(null)

        assertNull(store.current().activeProfileId)
    }

    @Test
    fun aShortSlotListLeavesTheRestUnset() = runTest {
        val store = SettingsStore(MemoryDataStore())

        store.setNavSlots(listOf("/shorts"))

        val slots = store.current().navSlots
        assertEquals(NAV_SLOT_COUNT, slots.size)
        assertEquals(listOf<String?>("/shorts", null, null, null), slots)
    }

    @Test
    fun theKillSwitchIsOnForAFreshInstall() = runTest {
        val store = SettingsStore(MemoryDataStore())

        assertTrue(store.current().nativeScreens)
        store.setNativeScreens(false)
        assertFalse(store.current().nativeScreens)
    }
}
