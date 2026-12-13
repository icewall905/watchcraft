package org.watchcraft.android.ui.nav

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FillsWindowTest {
    @Test
    fun theNativePlayerAndTheMarqueePlayerFillTheWindow() {
        assertTrue(fillsWindow(Route.Watch("abcdefghijk"), "/watch/abcdefghijk"))
        assertTrue(fillsWindow(Route.Web("/jellyfin"), "/jellyfin/play/42"))
        assertTrue(fillsWindow(Route.JellyfinPlay("42"), "/jellyfin/play/42"))
    }

    @Test
    fun otherPagesKeepTheShell() {
        assertFalse(fillsWindow(Route.Web("/jellyfin"), "/jellyfin/item/42"))
        assertFalse(fillsWindow(Route.Web("/news"), "/news"))
        assertFalse(fillsWindow(Route.Home, "/"))
    }
}
