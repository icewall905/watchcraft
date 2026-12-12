package org.watchcraft.android.app

import org.junit.Assert.assertEquals
import org.junit.Test
import org.watchcraft.android.InstallResultReceiver
import org.watchcraft.android.MainActivity

/**
 * The strings `app/Updater.kt` and the Java `InstallResultReceiver` have to agree on.
 *
 * The Kotlin updater used to spell all three out as private constants, because the Java ones were package-private
 * and `org.watchcraft.android.app` could not import them. They are public now and the updater names them, so this
 * test's job changed shape: it is no longer "two copies still match" but "the receiver still says what the wire
 * and the stored preference expect". A change here is a change to something an in-flight install session or an
 * already-written preference depends on, which is why it is pinned rather than left to review.
 */
class UpdaterContractTest {

    @Test
    fun `the install result action and its version extra are the receiver's own`() {
        assertEquals("org.watchcraft.android.INSTALL_RESULT", InstallResultReceiver.ACTION)
        assertEquals("version", InstallResultReceiver.EXTRA_VERSION)
    }

    @Test
    fun `the declined version is stored where the shell keeps its connection preferences`() {
        assertEquals("updateSkipped", InstallResultReceiver.SKIPPED)
        assertEquals("connection", MainActivity.PREFS)
        // The native side's name for the same file: one literal, in the Java shell, and this is the alias.
        assertEquals(MainActivity.PREFS, Legacy.FILE)
    }
}
