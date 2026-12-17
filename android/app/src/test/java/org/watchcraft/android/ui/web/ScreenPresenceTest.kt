package org.watchcraft.android.ui.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenPresenceTest {

    @Test
    fun crossfadeBetweenWebRoutesKeepsThePageVisible() {
        val presence = ScreenPresence()
        presence.shown() // first web tab
        presence.shown() // second web tab enters during the cross-fade
        assertTrue(presence.hidden()) // first tab leaves afterwards
        assertTrue(presence.visible)
    }

    @Test
    fun lastScreenLeavingHidesThePage() {
        val presence = ScreenPresence()
        presence.shown()
        assertFalse(presence.hidden())
        assertFalse(presence.visible)
    }

    @Test
    fun extraHiddenCallsNeverGoNegative() {
        val presence = ScreenPresence()
        presence.hidden()
        presence.shown()
        assertTrue(presence.visible)
    }
}
