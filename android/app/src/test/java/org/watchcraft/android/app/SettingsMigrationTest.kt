package org.watchcraft.android.app

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a device that upgrades from the WebView shell (0.1.29) keeps: the server it was pointed at, the
 * unencrypted-connection opt-in, its start page and its bottom-bar buttons.
 */
class SettingsMigrationTest {
    @Test
    fun theShellPreferencesArriveIntact() = runTest {
        val store = SettingsStore(MemoryDataStore())

        val ran = store.importLegacy(
            FakeLegacy(
                mapOf(
                    "server" to "https://hub.tdgs.org",
                    "http" to false,
                    "landing" to "/news",
                    "navigation_slot_0" to "/today",
                    "navigation_slot_1" to "/memes",
                    "navigation_slot_2" to "/music",
                ),
            ),
        )

        assertTrue(ran)
        val settings = store.current()
        assertEquals("https://hub.tdgs.org", settings.server)
        assertEquals("/news", settings.landing)
        assertFalse(settings.httpAllowed)
        assertTrue(settings.nativeScreens)
        assertNull(settings.activeProfileId)
    }

    /** Before `navigation_four_slots`, release 1 was always The Screen and only the other three were stored. */
    @Test
    fun theOldThreeSlotLayoutPinsTheScreenFirst() = runTest {
        val store = SettingsStore(MemoryDataStore())

        store.importLegacy(
            FakeLegacy(
                mapOf(
                    "navigation_slot_0" to "/today",
                    "navigation_slot_1" to "/memes",
                    "navigation_slot_2" to "/music",
                ),
            ),
        )

        assertEquals(listOf<String?>("/", "/today", "/memes", "/music"), store.current().navSlots)
    }

    @Test
    fun theFourSlotLayoutKeepsItsOrder() = runTest {
        val store = SettingsStore(MemoryDataStore())

        store.importLegacy(
            FakeLegacy(
                mapOf(
                    "navigation_four_slots" to true,
                    "navigation_slot_0" to "/shorts",
                    "navigation_slot_1" to "/music",
                    "navigation_slot_2" to "/jellyfin",
                    "navigation_slot_3" to "/today",
                ),
            ),
        )

        assertEquals(listOf<String?>("/shorts", "/music", "/jellyfin", "/today"), store.current().navSlots)
    }

    @Test
    fun theUnencryptedConnectionOptInIsKept() = runTest {
        val store = SettingsStore(MemoryDataStore())

        store.importLegacy(FakeLegacy(mapOf("server" to "http://hub.local:8080", "http" to true)))

        val settings = store.current()
        assertEquals("http://hub.local:8080", settings.server)
        assertTrue(settings.httpAllowed)
    }

    /** A value the new UI already stored wins, so a second launch cannot undo a change made here. */
    @Test
    fun valuesWrittenByTheNewUiWin() = runTest {
        val store = SettingsStore(MemoryDataStore())
        store.setServer("https://mine.example")
        store.setNavSlots(listOf("/shorts", null, null, null))

        store.importLegacy(
            FakeLegacy(
                mapOf(
                    "server" to "https://old.example",
                    "landing" to "/today",
                    "navigation_four_slots" to true,
                    "navigation_slot_0" to "/today",
                    "navigation_slot_1" to "/news",
                    "navigation_slot_2" to "/memes",
                    "navigation_slot_3" to "/music",
                ),
            ),
        )

        val settings = store.current()
        assertEquals("https://mine.example", settings.server)
        assertEquals("/today", settings.landing)
        assertEquals(listOf<String?>("/shorts", "/news", "/memes", "/music"), settings.navSlots)
    }

    /** An install that never touched a button stored no slots, so none are invented for it. */
    @Test
    fun anEmptyShellLeavesTheDefaultsAndStillCountsAsImported() = runTest {
        val store = SettingsStore(MemoryDataStore())

        assertTrue(store.importLegacy(FakeLegacy(emptyMap())))
        assertEquals(Settings(), store.current())
        assertFalse(store.importLegacy(FakeLegacy(mapOf("server" to "https://late.example"))))
        assertEquals(Settings(), store.current())
    }

    @Test
    fun theImportRunsOnce() = runTest {
        val store = SettingsStore(MemoryDataStore())

        assertTrue(store.importLegacy(FakeLegacy(mapOf("server" to "https://hub.tdgs.org"))))
        assertFalse(store.importLegacy(FakeLegacy(mapOf("server" to "https://other.example", "landing" to "/music"))))

        val settings = store.current()
        assertEquals("https://hub.tdgs.org", settings.server)
        assertEquals("/", settings.landing)
    }

    @Test
    fun blankLegacyValuesDoNotOverwriteTheDefaults() = runTest {
        val store = SettingsStore(MemoryDataStore())

        store.importLegacy(FakeLegacy(mapOf("server" to "   ", "landing" to "")))

        assertEquals(Settings(), store.current())
    }
}
