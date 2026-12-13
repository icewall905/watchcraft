package org.watchcraft.android.ui.menu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.watchcraft.android.WatcherConnection
import org.watchcraft.android.ui.web.NativeRouteGate
import org.watchcraft.android.ui.web.WatcherLinkAction
import org.watchcraft.android.ui.web.WebLoadRequest
import org.watchcraft.android.ui.web.WebRequestDecision
import org.watchcraft.android.ui.web.decideWebRequest
import java.io.IOException
import java.net.URLEncoder

/** A Hub origin: `ServerAddress.normalize(…, false)` keeps it as it stands. */
private const val HUB = "https://hub.example"

/**
 * `pairWatcher`, `saveWatcher`, the `WATCHER_PERMISSION` answer and the `disable` action, driven without
 * Android: the flow is [WatcherPairing] over a [FakeDevice], so every branch is reachable in a JVM test.
 *
 * This is the parity lock for ticket B. Each test names the Java it pins (`MainActivity.java:425-457`,
 * `:584-590`, `:469-481`), and every string is asserted as a literal rather than through `WatcherText`, so a
 * reworded constant fails here instead of being discovered on the television. The one thing it cannot cover is
 * the real `POST_NOTIFICATIONS` round-trip and the Keystore write — there is no device here; [FakeDevice] stands
 * in for `WatcherMessaging.permitted`/`WatcherStore.save` and the Activity result launcher.
 */
class WatcherPairingTest {

    // ------------------------------------------------------------------ a valid connection, and links to it

    /** `/wc_[a-f0-9]{60}`, the path `WatcherConnection`'s constructor insists on. */
    private val topic = "wc_" + "0123456789abcdef".repeat(4).take(60)

    private val endpoint = "https://ntfy.sh/$topic"

    /** `WatcherNotificationsTab.svelte`: `new URLSearchParams({ endpoint, since })`. */
    private fun enableLink(endpoint: String? = this.endpoint, since: String? = "42"): String {
        val query = buildString {
            if (endpoint != null) append("endpoint=").append(URLEncoder.encode(endpoint, "UTF-8"))
            if (since != null) {
                if (isNotEmpty()) append('&')
                append("since=").append(since)
            }
        }
        return "watchcraft-watcher://enable?$query"
    }

    private class FakeDevice(
        var permissionNeeded: Boolean = false,
        var permitted: Boolean = true,
        var saveFails: Boolean = false,
    ) : WatcherDevice {

        val toasts = mutableListOf<String>()
        var permissionRequests = 0
        var saved: WatcherConnection? = null
        var starts = 0
        var disables = 0

        override fun needsNotificationPermission(): Boolean = permissionNeeded

        override fun requestNotificationPermission() {
            permissionRequests++
        }

        override fun permitted(): Boolean = permitted

        override fun save(connection: WatcherConnection) {
            if (saveFails) throw IOException("keystore unavailable")
            saved = connection
        }

        override fun start() {
            starts++
        }

        override fun disable() {
            disables++
        }

        override fun toast(message: String) {
            toasts += message
        }
    }

    /** One pairing plus the two things the tests move: the saved address, and the device it talks to. */
    private class Fixture(var server: String = HUB, val device: FakeDevice = FakeDevice()) {
        val pairing = WatcherPairing(server = { server }, device = device)
    }

    // ------------------------------------------------------------------ pairWatcher

    @Test
    fun `an enable link asks first, with the endpoint's host and nothing saved`() {
        val fixture = Fixture()

        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink())

        val prompt = requireNotNull(fixture.pairing.prompt) { "the confirm dialog should be showing" }
        assertEquals("Enable Watcher notifications?", prompt.title)
        assertEquals("Listen for Watcher updates from ntfy.sh in the background.", prompt.message)
        assertNull(fixture.device.saved)
        assertEquals(0, fixture.device.starts)
        assertEquals(0, fixture.device.permissionRequests)
        assertEquals(emptyList<String>(), fixture.device.toasts)
    }

    @Test
    fun `the dialog keeps the Java's two button labels`() {
        // `setNegativeButton("Cancel", null).setPositiveButton("Enable", …)` (`MainActivity.java:431-432`).
        assertEquals("Cancel", WatcherText.CANCEL)
        assertEquals("Enable", WatcherText.ENABLE)
    }

    @Test
    fun `the endpoint is validated by WatcherConnection, not by the dialog`() {
        // The record keeps `since` as a long and normalises the server (`WatcherConnection.java`).
        val fixture = Fixture()

        fixture.pairing.confirm() // nothing is pending yet: no dialog, no effect
        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink())
        fixture.pairing.confirm()

        assertNotNull(fixture.device.saved)
        assertEquals(endpoint, fixture.device.saved?.endpoint)
        assertEquals(42L, requireNotNull(fixture.device.saved).since)
        assertEquals(HUB, fixture.device.saved?.server)
    }

    @Test
    fun `a link that is not a connection says so and shows no dialog`() {
        // `catch (IllegalArgumentException | NullPointerException ignored)` (`:438-439`).
        val fixture = Fixture()
        val invalid = listOf(
            enableLink(endpoint = null),
            enableLink(since = null),
            enableLink(since = "not-a-number"),
            enableLink(since = "0"),
            enableLink(endpoint = "http://ntfy.sh/$topic"),
            enableLink(endpoint = "https://ntfy.sh/$topic?x=1"),
            enableLink(endpoint = "https://user@ntfy.sh/$topic"),
            enableLink(endpoint = "https://ntfy.sh/wc_short"),
        )

        invalid.forEach { link ->
            fixture.pairing.onLink(WatcherLinkAction.ENABLE, link)

            assertNull(link, fixture.pairing.prompt)
            assertEquals(link, listOf("The Watcher pairing link is invalid."), fixture.device.toasts)
            assertEquals(link, 0, fixture.device.permissionRequests)
            fixture.device.toasts.clear()
        }
    }

    @Test
    fun `an address that cannot hold a connection makes the link invalid`() {
        // `WatcherConnection`'s `ServerAddress.normalize(server, false)`: no address, or a plain http one,
        // throws before the endpoint is even looked at.
        val fixture = Fixture()
        fixture.server = ""

        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink())

        assertEquals(listOf("The Watcher pairing link is invalid."), fixture.device.toasts)
        assertNull(fixture.pairing.prompt)
    }

    // ------------------------------------------------------------------ the permission request

    @Test
    fun `confirming asks for POST_NOTIFICATIONS when Android has not granted it`() {
        // `SDK_INT >= 33 && checkSelfPermission(…) != GRANTED` → `requestPermissions(…, WATCHER_PERMISSION)`.
        val fixture = Fixture(device = FakeDevice(permissionNeeded = true))
        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink())

        fixture.pairing.confirm()

        assertEquals(1, fixture.device.permissionRequests)
        assertNull(fixture.pairing.prompt)
        assertNull(fixture.device.saved)
        assertEquals(emptyList<String>(), fixture.device.toasts)
    }

    @Test
    fun `a granted permission saves the connection, starts the listener and says so`() {
        // `saveWatcher()`'s happy path (`:452-453`).
        val fixture = Fixture(device = FakeDevice(permissionNeeded = true))
        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink())
        fixture.pairing.confirm()

        fixture.pairing.onPermissionResult(granted = true)

        assertNotNull(fixture.device.saved)
        assertEquals(1, fixture.device.starts)
        assertEquals(listOf("Watcher background connection saved."), fixture.device.toasts)
    }

    @Test
    fun `a denied permission forgets the link and says so`() {
        // `onRequestPermissionsResult`'s else branch (`:586-588`).
        val fixture = Fixture(device = FakeDevice(permissionNeeded = true))
        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink())
        fixture.pairing.confirm()

        fixture.pairing.onPermissionResult(granted = false)

        assertEquals(listOf("Android notification permission is off."), fixture.device.toasts)
        assertNull(fixture.device.saved)
        assertEquals(0, fixture.device.starts)

        // `pendingWatcher` is null now, so a late "granted" finds nothing to save — `saveWatcher`'s `return`.
        fixture.pairing.onPermissionResult(granted = true)
        assertEquals(1, fixture.device.toasts.size)
        assertNull(fixture.device.saved)
    }

    @Test
    fun `an already granted permission saves straight from the dialog`() {
        val fixture = Fixture()

        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink())
        fixture.pairing.confirm()

        assertEquals(0, fixture.device.permissionRequests)
        assertNotNull(fixture.device.saved)
        assertEquals(listOf("Watcher background connection saved."), fixture.device.toasts)
    }

    // ------------------------------------------------------------------ saveWatcher's own checks

    @Test
    fun `a store that throws says the connection could not be saved and starts nothing`() {
        // `try { WatcherStore.save…; WatcherMessaging.start… } catch (Exception ignored)` (`:451-456`).
        val fixture = Fixture(device = FakeDevice(saveFails = true))
        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink())

        fixture.pairing.confirm()

        assertEquals(listOf("Could not save the Watcher background connection."), fixture.device.toasts)
        assertEquals(0, fixture.device.starts)
    }

    @Test
    fun `notifications blocked in Android settings are refused with the Java's words`() {
        // `if (!WatcherMessaging.permitted(this))` (`:447-449`).
        val fixture = Fixture(device = FakeDevice(permitted = false))
        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink())

        fixture.pairing.confirm()

        assertEquals(listOf("Enable Watcher notifications in Android settings."), fixture.device.toasts)
        assertNull(fixture.device.saved)
        assertEquals(0, fixture.device.starts)
    }

    @Test
    fun `a server change under the dialog abandons the connection in silence`() {
        // `candidate == null || !candidate.server().equals(server)` → `return`, no toast (`:446`).
        val fixture = Fixture(device = FakeDevice(permissionNeeded = true))
        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink())
        fixture.pairing.confirm()
        fixture.server = "https://other.example"

        fixture.pairing.onPermissionResult(granted = true)

        assertNull(fixture.device.saved)
        assertEquals(emptyList<String>(), fixture.device.toasts)
    }

    @Test
    fun `cancelling the dialog saves nothing and says nothing`() {
        // `setNegativeButton("Cancel", null)`: the Java's dialog did nothing at all on Cancel.
        val fixture = Fixture(device = FakeDevice(permissionNeeded = true))
        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink())

        fixture.pairing.cancel()

        assertNull(fixture.pairing.prompt)
        assertEquals(emptyList<String>(), fixture.device.toasts)
        assertNull(fixture.device.saved)

        fixture.pairing.onPermissionResult(granted = true)
        assertEquals(emptyList<String>(), fixture.device.toasts)
        assertNull(fixture.device.saved)
    }

    // ------------------------------------------------------------------ disable

    @Test
    fun `disable turns the listener off and says so`() {
        // `WatcherStore.disable(this); toast("Watcher notifications disabled on this device.")` (`:477-478`).
        val fixture = Fixture()

        fixture.pairing.onLink(WatcherLinkAction.DISABLE, "watchcraft-watcher://disable")

        assertEquals(1, fixture.device.disables)
        assertEquals(listOf("Watcher notifications disabled on this device."), fixture.device.toasts)
        assertNull(fixture.pairing.prompt)
    }

    // ------------------------------------------------------------------ the gate in front of the pairing

    @Test
    fun `only a real click on the watcher settings page reaches the pairing`() {
        // `shouldOverrideUrlLoading`'s gate (`:471-473`), as `ui/web` now answers it: the shell calls the pairing
        // only when the decision carries an action, which is exactly what `ServiceClient` does.
        val settings = "$HUB/settings?tab=watcher-notifications"
        val link = enableLink()

        val clicked = decideWebRequest(
            request = WebLoadRequest(url = link, mainFrame = true, gesture = true),
            server = HUB,
            nativeScreens = true,
            gate = NativeRouteGate.WebOnly,
            currentPageUrl = settings,
        )
        val noGesture = decideWebRequest(
            request = WebLoadRequest(url = link, mainFrame = true, gesture = false),
            server = HUB,
            nativeScreens = true,
            gate = NativeRouteGate.WebOnly,
            currentPageUrl = settings,
        )

        assertEquals(WatcherLinkAction.ENABLE, (clicked as WebRequestDecision.WatcherLink).action)
        assertNull((noGesture as WebRequestDecision.WatcherLink).action)

        val fixture = Fixture()
        fixture.pairing.onLink(requireNotNull(clicked.action), clicked.url)
        assertNotNull(fixture.pairing.prompt)

        val untouched = Fixture()
        noGesture.action?.let { action -> untouched.pairing.onLink(action, noGesture.url) }
        assertNull(untouched.pairing.prompt)
        assertEquals(emptyList<String>(), untouched.device.toasts)
    }

    @Test
    fun `the disable link goes through the same gate and reaches the disable action`() {
        // `"disable".equals(action)` (`:476`): the policy names the link's host, the pairing acts on it.
        val decision = decideWebRequest(
            request = WebLoadRequest(url = "watchcraft-watcher://disable", mainFrame = true, gesture = true),
            server = HUB,
            nativeScreens = true,
            gate = NativeRouteGate.WebOnly,
            currentPageUrl = "$HUB/settings?tab=watcher-notifications",
        )
        val link = decision as WebRequestDecision.WatcherLink
        val fixture = Fixture()

        fixture.pairing.onLink(requireNotNull(link.action), link.url)

        assertEquals(WatcherLinkAction.DISABLE, link.action)
        assertEquals(1, fixture.device.disables)
        assertEquals(listOf("Watcher notifications disabled on this device."), fixture.device.toasts)
    }

    @Test
    fun `a second link replaces the dialog the first one opened`() {
        // `pairWatcher` built a new `AlertDialog` every time; only one is ever on screen.
        val fixture = Fixture()
        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink())
        assertEquals("Listen for Watcher updates from ntfy.sh in the background.", fixture.pairing.prompt?.message)

        fixture.pairing.onLink(WatcherLinkAction.ENABLE, enableLink(endpoint = "https://other.example/$topic"))

        assertEquals(
            "Listen for Watcher updates from other.example in the background.",
            fixture.pairing.prompt?.message,
        )
    }

    // ------------------------------------------------------------------ the link's own query

    @Test
    fun `the link's parameters are read the way Uri reads them`() {
        val link = "watchcraft-watcher://enable?endpoint=https%3A%2F%2Fntfy.sh%2F$topic&since=42"

        assertEquals(endpoint, watcherQueryParameter(link, "endpoint"))
        assertEquals("42", watcherQueryParameter(link, "since"))
        assertNull(watcherQueryParameter(link, "tab"))
        assertNull(watcherQueryParameter("watchcraft-watcher://enable", "endpoint"))
        // The first value wins, and a segment without `=` is not a parameter.
        assertEquals(
            "first",
            watcherQueryParameter("watchcraft-watcher://enable?endpoint=first&endpoint=second", "endpoint"),
        )
        assertNull(watcherQueryParameter("watchcraft-watcher://enable?endpoint", "endpoint"))
    }

}
