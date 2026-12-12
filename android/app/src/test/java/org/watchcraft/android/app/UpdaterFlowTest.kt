package org.watchcraft.android.app

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The whole update check, end to end, with the network, the package installer and the toast replaced.
 *
 * These are the decisions a viewer feels: whether a declined version stays quiet on the next launch but is
 * offered again from the menu, whether "up to date" is said out loud, whether an APK is written before the
 * installer is asked to replace the app, and what each failure says. The Java's lines are named on each test;
 * `MainActivity.checkForUpdate`/`installApk` are the reference.
 */
class UpdaterFlowTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val newerFeed = feed("android-v0.2.0", version = "0.2.0")

    private fun feed(tag: String, version: String): String =
        """[{"tag_name":"$tag","assets":[{"name":"the-hub-$version.apk",""" +
            """"browser_download_url":"https://example.test/the-hub-$version.apk"}]}]"""

    // ------------------------------------------------------------------ fakes

    private class FakeTransport(
        var body: String,
        var fetchError: Exception? = null,
        var downloadError: Exception? = null,
    ) : UpdateTransport {
        val downloads = mutableListOf<Pair<String, File>>()

        override fun text(url: String): String {
            fetchError?.let { throw it }
            return body
        }

        override fun download(url: String, target: File) {
            downloadError?.let { throw it }
            // The real transport writes the APK; the flow only has to hand over an existing file.
            target.writeText("apk")
            downloads += url to target
        }
    }

    private class FakeInstaller(
        var allowed: Boolean = true,
        var failure: Exception? = null,
    ) : UpdateInstaller {
        var permissionRequests = 0
        val installed = mutableListOf<Pair<File, String>>()

        override fun canInstall(): Boolean = allowed

        override fun requestInstallPermission() {
            permissionRequests++
        }

        override fun install(apk: File, version: String) {
            failure?.let { throw it }
            installed += apk to version
        }
    }

    private class RecordingNotices : UpdateNotices {
        val messages = mutableListOf<String>()

        override fun toast(message: String) {
            messages += message
        }
    }

    private class Harness(
        val transport: FakeTransport,
        val installer: FakeInstaller = FakeInstaller(),
        val notices: RecordingNotices = RecordingNotices(),
        val skipped: String? = null,
        val cacheDir: File,
    ) {
        lateinit var updater: Updater
    }

    private fun TestScope.harness(
        body: String = newerFeed,
        fetchError: Exception? = null,
        downloadError: Exception? = null,
        allowed: Boolean = true,
        failure: Exception? = null,
        skipped: String? = null,
    ): Harness {
        val harness = Harness(
            transport = FakeTransport(body, fetchError, downloadError),
            installer = FakeInstaller(allowed, failure),
            skipped = skipped,
            cacheDir = folder.newFolder(),
        )
        val dispatcher = StandardTestDispatcher(testScheduler)
        harness.updater = Updater(
            scope = this,
            versionName = "0.1.29",
            cacheDir = harness.cacheDir,
            skipped = { harness.skipped },
            transport = harness.transport,
            installer = harness.installer,
            notices = harness.notices,
            releasesUrl = "https://example.test/releases",
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )
        return harness
    }

    // ------------------------------------------------------------------ the happy path

    @Test
    fun `a newer release is downloaded under its version and installed`() = runTest {
        val harness = harness()

        harness.updater.checkForUpdate(silent = false)
        advanceUntilIdle()

        assertEquals(listOf("https://example.test/the-hub-0.2.0.apk" to File(harness.cacheDir, "watchcraft-0.2.0.apk")), harness.transport.downloads)
        assertEquals(listOf("watchcraft-0.2.0.apk"), harness.transport.downloads.map { (_, file) -> file.name })
        assertEquals(listOf("0.2.0"), harness.installer.installed.map { (_, version) -> version })
        assertEquals(
            listOf("Checking for a newer version...", "Installing The Hub 0.2.0..."),
            harness.notices.messages,
        )
    }

    @Test
    fun `the download lands in the cache directory`() = runTest {
        val harness = harness()

        harness.updater.checkForUpdate(silent = false)
        advanceUntilIdle()

        val (_, target) = harness.transport.downloads.single()
        assertEquals(harness.cacheDir, target.parentFile)
        assertTrue(target.exists())
    }

    // ------------------------------------------------------------------ nothing to do

    @Test
    fun `a silent check says nothing when the build is current`() = runTest {
        val harness = harness(body = feed("android-v0.1.29", version = "0.1.29"))

        harness.updater.checkForUpdate(silent = true)
        advanceUntilIdle()

        assertEquals(emptyList<String>(), harness.notices.messages)
        assertTrue(harness.transport.downloads.isEmpty())
        assertTrue(harness.installer.installed.isEmpty())
    }

    @Test
    fun `a menu check reports the version when the build is current`() = runTest {
        val harness = harness(body = feed("android-v0.1.29", version = "0.1.29"))

        harness.updater.checkForUpdate(silent = false)
        advanceUntilIdle()

        assertEquals(
            listOf("Checking for a newer version...", "The Hub 0.1.29 is up to date."),
            harness.notices.messages,
        )
        assertTrue(harness.transport.downloads.isEmpty())
    }

    // ------------------------------------------------------------------ the declined version

    @Test
    fun `a declined version stays quiet on the next launch`() = runTest {
        val harness = harness(skipped = "0.2.0")

        harness.updater.checkForUpdate(silent = true)
        advanceUntilIdle()

        assertEquals(emptyList<String>(), harness.notices.messages)
        assertTrue(harness.transport.downloads.isEmpty())
        assertTrue(harness.installer.installed.isEmpty())
    }

    @Test
    fun `the menu offers a declined version again`() = runTest {
        // `if (silent && newest.equals(prefs.getString(SKIPPED, "")))` — the skip is a launch-check rule only.
        val harness = harness(skipped = "0.2.0")

        harness.updater.checkForUpdate(silent = false)
        advanceUntilIdle()

        assertEquals(listOf("0.2.0"), harness.installer.installed.map { (_, version) -> version })
        assertEquals(
            listOf("Checking for a newer version...", "Installing The Hub 0.2.0..."),
            harness.notices.messages,
        )
    }

    @Test
    fun `a version newer than the declined one is offered on launch`() = runTest {
        val harness = harness(body = feed("android-v0.2.1", version = "0.2.1"), skipped = "0.2.0")

        harness.updater.checkForUpdate(silent = true)
        advanceUntilIdle()

        assertEquals(listOf("0.2.1"), harness.installer.installed.map { (_, version) -> version })
        assertEquals(listOf("Installing The Hub 0.2.1..."), harness.notices.messages)
    }

    // ------------------------------------------------------------------ failures

    @Test
    fun `a failed fetch is reported only when the viewer asked`() = runTest {
        val harness = harness(fetchError = IllegalStateException("offline"))

        harness.updater.checkForUpdate(silent = false)
        advanceUntilIdle()

        assertEquals(
            listOf("Checking for a newer version...", "Update check failed: offline"),
            harness.notices.messages,
        )
    }

    @Test
    fun `a silent check fails silently`() = runTest {
        val harness = harness(fetchError = IllegalStateException("offline"))

        harness.updater.checkForUpdate(silent = true)
        advanceUntilIdle()

        assertEquals(emptyList<String>(), harness.notices.messages)
    }

    @Test
    fun `a failed download is reported with its message`() = runTest {
        val harness = harness(downloadError = IllegalStateException("Download returned HTTP 404"))

        harness.updater.checkForUpdate(silent = false)
        advanceUntilIdle()

        assertEquals(
            listOf("Checking for a newer version...", "Update check failed: Download returned HTTP 404"),
            harness.notices.messages,
        )
        assertTrue(harness.installer.installed.isEmpty())
    }

    @Test
    fun `a malformed feed fails the check instead of claiming it is current`() = runTest {
        val harness = harness(body = "<html>rate limited</html>")

        harness.updater.checkForUpdate(silent = false)
        advanceUntilIdle()

        assertTrue(harness.notices.messages.first() == "Checking for a newer version...")
        assertTrue(harness.notices.messages.last().startsWith("Update check failed:"))
        assertTrue(harness.installer.installed.isEmpty())
    }

    @Test
    fun `without the install permission the settings screen opens and nothing is installed`() = runTest {
        val harness = harness(allowed = false)

        harness.updater.checkForUpdate(silent = false)
        advanceUntilIdle()

        assertEquals(
            listOf(
                "Checking for a newer version...",
                "Allow The Hub to install apps, then check for updates again.",
            ),
            harness.notices.messages,
        )
        assertEquals(1, harness.installer.permissionRequests)
        assertTrue(harness.installer.installed.isEmpty())
    }

    @Test
    fun `an installer that throws is reported and does not crash the shell`() = runTest {
        val harness = harness(failure = IllegalStateException("session busy"))

        harness.updater.checkForUpdate(silent = false)
        advanceUntilIdle()

        assertEquals(
            listOf("Checking for a newer version...", "Could not start the update: session busy"),
            harness.notices.messages,
        )
    }

    // ------------------------------------------------------------------ one check at a time

    @Test
    fun `a second check while one runs says so`() = runTest {
        val harness = harness()

        harness.updater.checkForUpdate(silent = false)
        harness.updater.checkForUpdate(silent = false)
        advanceUntilIdle()

        assertEquals("Still checking...", harness.notices.messages[1])
        assertEquals(1, harness.transport.downloads.size)
    }

    @Test
    fun `a silent check while one runs is ignored`() = runTest {
        val harness = harness()

        harness.updater.checkForUpdate(silent = false)
        harness.updater.checkForUpdate(silent = true)
        advanceUntilIdle()

        assertEquals(
            listOf("Checking for a newer version...", "Installing The Hub 0.2.0..."),
            harness.notices.messages,
        )
    }

    @Test
    fun `the busy flag clears so the menu can check again`() = runTest {
        // `updateBusy` was reset on the UI thread before the toast or the install, so the next press works.
        val harness = harness(body = feed("android-v0.1.29", version = "0.1.29"))

        harness.updater.checkForUpdate(silent = false)
        advanceUntilIdle()
        harness.updater.checkForUpdate(silent = false)
        advanceUntilIdle()

        assertEquals(2, harness.notices.messages.count { it == "The Hub 0.1.29 is up to date." })
        assertFalse(harness.notices.messages.contains("Still checking..."))
    }
}
