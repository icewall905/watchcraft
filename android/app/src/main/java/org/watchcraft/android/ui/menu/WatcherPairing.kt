package org.watchcraft.android.ui.menu

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import org.watchcraft.android.WatcherConnection
import org.watchcraft.android.WatcherMessaging
import org.watchcraft.android.WatcherStore
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme
import org.watchcraft.android.ui.web.WatcherLinkAction
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * The Watcher pairing: `pairWatcher()`, `saveWatcher()`, the notification permission request
 * (`WATCHER_PERMISSION`) and the `disable` action, ported from `MainActivity.java` — `pairWatcher`
 * (`:425-441`), `saveWatcher` (`:443-457`), `isWatcherNotificationSettings` (`:459-463`, already ported in
 * `ui/web`'s `WebRequestPolicy`), the `watchcraft-watcher:` branch of `shouldOverrideUrlLoading`
 * (`:469-481`) and the `WATCHER_PERMISSION` arm of `onRequestPermissionsResult` (`:583-591`).
 *
 * What it does, in the Java's order:
 *
 * 1. the web's settings page links to `watchcraft-watcher://enable?endpoint=…&since=…` (or `…://disable`);
 *    `ui/web`'s policy already refused anything that was not a real click on the watcher-notifications page
 *    of this origin over https, and reports the action plus the link;
 * 2. **enable**: the link's two parameters go through [WatcherConnection], whose constructor *is* the
 *    validation (`WatcherConnection.java` — https, a host, no userinfo/query/fragment, a `/wc_[a-f0-9]{60}`
 *    path, `since >= 1`). A link that fails it says [WatcherText.INVALID_LINK] and nothing else happens;
 *    a link that passes shows the confirm dialog, titled with the endpoint's host;
 * 3. **Enable**: the connection is held as `pendingWatcher`, and — when Android 13+ has not granted
 *    `POST_NOTIFICATIONS` yet — the permission is requested ([WatcherDevice.requestNotificationPermission]),
 *    exactly like `requestPermissions(…, WATCHER_PERMISSION)`;
 * 4. the permission's answer is [onPermissionResult]: granted continues into the save, denied forgets the
 *    connection and says [WatcherText.PERMISSION_OFF] (`onRequestPermissionsResult`'s `else` branch);
 * 5. the save re-checks three things the Java re-checked, in the same order: the connection is still there,
 *    it is for *this* server (a "Change server" between the dialog and the permission answer abandons it
 *    silently), and notifications are permitted at the system level; then `WatcherStore.save` (encrypted with
 *    the Keystore key), `WatcherMessaging.start`, and [WatcherText.SAVED] — or [WatcherText.SAVE_FAILED] when
 *    the store throws;
 * 6. **disable** calls `WatcherStore.disable` (clears the preferences, stops the service, cancels its
 *    notification) and says [WatcherText.DISABLED].
 *
 * ### The seam
 *
 * The permission request is the one thing a Compose screen cannot do by itself, and this file owns it rather
 * than pushing it up: [rememberWatcherPairing] registers an `ActivityResultContracts.RequestPermission`
 * launcher, which is the same dispatcher `Activity.requestPermissions` fed, and hands it to the device as
 * [ContextWatcherDevice.requestPermission]. A composition with no Activity behind it (a preview) simply never
 * resolves the request, the way the Java's dialog never answered without a user — so the pairing still holds
 * the connection but saves nothing.
 *
 * Everything that is *not* a Composable is behind [WatcherDevice], so the state machine above is testable on
 * the JVM: `WatcherPairingTest` drives it with a fake and pins every string against the Java's own. The
 * device's production implementation is [ContextWatcherDevice], which calls `WatcherStore` and
 * `WatcherMessaging` unchanged.
 */

/** The words the Java put on screen, copied from `MainActivity.java`; the pairing is these exact strings. */
internal object WatcherText {

    /** `setTitle` (`:429`). */
    const val TITLE = "Enable Watcher notifications?"

    /** `setMessage`'s two halves around `Uri.parse(candidate.endpoint()).getHost()` (`:430`). */
    const val MESSAGE_PREFIX = "Listen for Watcher updates from "
    const val MESSAGE_SUFFIX = " in the background."

    /** `setNegativeButton` and `setPositiveButton` (`:431-432`). */
    const val CANCEL = "Cancel"
    const val ENABLE = "Enable"

    /** `catch (IllegalArgumentException | NullPointerException)` (`:438-439`). */
    const val INVALID_LINK = "The Watcher pairing link is invalid."

    /** `WatcherMessaging.permitted` said no, at save time (`:447-449`). */
    const val NOTIFICATIONS_BLOCKED = "Enable Watcher notifications in Android settings."

    /** The save worked (`:453`) and the save threw (`:455-456`). */
    const val SAVED = "Watcher background connection saved."
    const val SAVE_FAILED = "Could not save the Watcher background connection."

    /** `onRequestPermissionsResult`, the denied branch (`:586-588`). */
    const val PERMISSION_OFF = "Android notification permission is off."

    /** The `disable` branch (`:477-478`). */
    const val DISABLED = "Watcher notifications disabled on this device."
}

/**
 * The device work the pairing needs, as much of it as needs a `Context`.
 *
 * Split from [WatcherPairing] so the flow — which string, in which order, on which answer — is JVM-testable
 * against a fake, exactly as `MenuModel` is split from its sheets. Every member names the Java call it makes
 * so the mapping stays one-to-one.
 */
internal interface WatcherDevice {

    /** `Build.VERSION.SDK_INT >= 33 && checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED` (`:433`). */
    fun needsNotificationPermission(): Boolean

    /** `requestPermissions(new String[]{POST_NOTIFICATIONS}, WATCHER_PERMISSION)` (`:435`). */
    fun requestNotificationPermission()

    /** `WatcherMessaging.permitted(this)` (`:447`). */
    fun permitted(): Boolean

    /** `WatcherStore.save(this, candidate)`; throws whatever the store throws (`:452`). */
    fun save(connection: WatcherConnection)

    /** `WatcherMessaging.start(this)` (`:453`). */
    fun start()

    /** `WatcherStore.disable(this)` (`:477`). */
    fun disable()

    /** The Java's `toast()` (`:983`): `Toast.LENGTH_LONG`. */
    fun toast(message: String)
}

/**
 * The real device: `WatcherStore`, `WatcherMessaging` and a toast, called exactly as the Java called them.
 *
 * Takes the *application* context — none of these calls needs an Activity, and a pairing that outlived a
 * rotation must not hold one. [requestPermission] is filled in by [rememberWatcherPairing] with the Activity
 * result launcher; it stays a no-op where there is no launcher to call.
 */
internal class ContextWatcherDevice(private val context: Context) : WatcherDevice {

    /** The `WATCHER_PERMISSION` request, bound by [rememberWatcherPairing]. */
    var requestPermission: () -> Unit = {}

    override fun needsNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    override fun requestNotificationPermission() = requestPermission()

    override fun permitted(): Boolean = WatcherMessaging.permitted(context)

    override fun save(connection: WatcherConnection) = WatcherStore.save(context, connection)

    override fun start() = WatcherMessaging.start(context)

    override fun disable() = WatcherStore.disable(context)

    override fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()
}

/**
 * The confirm dialog, as values: `pairWatcher`'s `AlertDialog` (`:429-437`) decided once, then drawn by
 * [WatcherPairingDialog]. [message] is built when the link is parsed, like the Java built it when it showed the
 * dialog, so a server change under an open dialog cannot rewrite the question the viewer is answering.
 */
internal data class WatcherPrompt(
    val connection: WatcherConnection,
    val message: String,
) {
    val title: String get() = WatcherText.TITLE
}

/**
 * The pairing's state: the dialog that is up, and the connection waiting for the permission answer.
 *
 * One instance per shell ([rememberWatcherPairing]), which is where the Java kept `pendingWatcher` — a field
 * on the activity. Like that field it survives recomposition and not process death, and a permission result
 * that arrives after the process was recreated finds nothing to save, which is the Java's behaviour too.
 */
@Stable
internal class WatcherPairing(
    private val server: () -> String,
    private val device: WatcherDevice,
) {

    /** The dialog to draw, or `null` when none is showing. */
    var prompt: WatcherPrompt? by mutableStateOf(null)
        private set

    /** `pendingWatcher` (`:104`): the connection the dialog's **Enable** accepted. */
    private var pending: WatcherConnection? = null

    /**
     * A `watchcraft-watcher:` link the policy let through (`onWatcherLink`): `enable` asks, `disable` acts.
     *
     * The gate is `ui/web`'s (`decideWebRequest`): a link that failed it never reaches here, which is why this
     * function does not repeat the https / same-origin / gesture / settings-page checks — the Java did not
     * repeat them in `pairWatcher` either, it checked them at the call site (`:471-473`).
     */
    fun onLink(action: WatcherLinkAction, url: String) {
        when (action) {
            WatcherLinkAction.ENABLE -> pair(url)
            WatcherLinkAction.DISABLE -> disable()
        }
    }

    /** The dialog's **Enable** (`:432-436`). */
    fun confirm() {
        val accepted = prompt ?: return
        prompt = null
        pending = accepted.connection
        if (device.needsNotificationPermission()) device.requestNotificationPermission() else save()
    }

    /** The dialog's **Cancel**, Back, or a tap outside it: the Java's `setNegativeButton("Cancel", null)`. */
    fun cancel() {
        prompt = null
    }

    /** `onRequestPermissionsResult` for `WATCHER_PERMISSION` (`:584-590`). */
    fun onPermissionResult(granted: Boolean) {
        if (granted) {
            save()
        } else {
            pending = null
            device.toast(WatcherText.PERMISSION_OFF)
        }
    }

    /** `pairWatcher`'s body once the policy has said yes (`:426-437`). */
    private fun pair(url: String) {
        val connection = parseWatcherConnection(server(), url)
        if (connection == null) {
            device.toast(WatcherText.INVALID_LINK)
            return
        }
        prompt = WatcherPrompt(
            connection = connection,
            message = WatcherText.MESSAGE_PREFIX + hostOf(connection.endpoint) + WatcherText.MESSAGE_SUFFIX,
        )
    }

    /** `saveWatcher` (`:443-457`), check for check. */
    private fun save() {
        val candidate = pending
        pending = null
        if (candidate == null || candidate.server != server()) return
        if (!device.permitted()) {
            device.toast(WatcherText.NOTIFICATIONS_BLOCKED)
            return
        }
        try {
            device.save(candidate)
            device.start()
            device.toast(WatcherText.SAVED)
        } catch (ignored: Exception) {
            device.toast(WatcherText.SAVE_FAILED)
        }
    }

    /** The `disable` branch (`:476-479`). */
    private fun disable() {
        device.disable()
        device.toast(WatcherText.DISABLED)
    }
}

/**
 * The pairing for this shell, with the permission request registered.
 *
 * Remember one and hand it the current server every composition: [server] is read through
 * `rememberUpdatedState`, so [WatcherPairing.save]'s "is this still the same server" check compares against
 * the address the page is on *now*, which is the Java field's behaviour as `showSetup` rewrote it.
 *
 * @param server the canonical origin (`canonicalServer(settings).orEmpty()`), or `""` before one is saved.
 */
@Composable
internal fun rememberWatcherPairing(server: String): WatcherPairing {
    val context = LocalContext.current
    val device = remember(context) { ContextWatcherDevice(context.applicationContext) }
    val currentServer = rememberUpdatedState(server)
    val pairing = remember(device) { WatcherPairing(server = { currentServer.value }, device = device) }
    // A preview — or any composition without an Activity — has no registry to launch a permission into; the
    // pairing then behaves as if the request never answered, which is the Java's own state while its dialog
    // was up. Nothing else in the flow depends on the launcher.
    if (LocalActivityResultRegistryOwner.current != null) {
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            pairing.onPermissionResult(granted)
        }
        SideEffect {
            device.requestPermission = {
                // Reached only when `needsNotificationPermission` said yes; the guard is repeated because
                // `POST_NOTIFICATIONS` does not exist on API levels below it.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }
    return pairing
}

/**
 * `pairWatcher`'s `AlertDialog` (`:429-437`): "Enable Watcher notifications?", the endpoint's host in the
 * message, Cancel and Enable. Draws nothing while nothing is asking.
 *
 * Back and a tap outside the dialog cancel it (Compose's default `DialogProperties`, as the platform dialog's
 * `setNegativeButton` did), and **Enable** takes focus first so a D-pad reaches it without hunting.
 */
@Composable
internal fun WatcherPairingDialog(pairing: WatcherPairing) {
    val prompt = pairing.prompt ?: return
    val confirmFocus = remember { FocusRequester() }
    LaunchedEffect(prompt) {
        // Arrives after the dialog's nodes exist; if it is still early, the dialog's own focus order applies.
        try {
            confirmFocus.requestFocus()
        } catch (ignored: IllegalStateException) {
            // No focus node yet: `FocusRequester.requestFocus` throws instead of waiting.
        }
    }
    AlertDialog(
        onDismissRequest = pairing::cancel,
        title = {
            Text(
                text = prompt.title,
                style = HubTheme.typography.headlineSmall,
                color = HubTheme.colors.text,
            )
        },
        text = {
            Text(
                text = prompt.message,
                style = HubTheme.typography.bodyMedium,
                color = HubTheme.colors.textMuted,
            )
        },
        confirmButton = {
            MenuAction(
                label = WatcherText.ENABLE,
                onClick = pairing::confirm,
                primary = true,
                focusRequester = confirmFocus,
            )
        },
        dismissButton = { MenuAction(label = WatcherText.CANCEL, onClick = pairing::cancel) },
        containerColor = HubTheme.colors.panel,
        shape = HubShapes.hero,
    )
}

/**
 * `pairWatcher`'s first two statements (`:426-428`): the link's `endpoint` and `since`, through
 * [WatcherConnection] so the record stays the only validator, or `null` when the link is not a connection.
 *
 * The Java reached that `null` three ways — the record's `IllegalArgumentException`, `URI.create(null)`'s
 * `NullPointerException` for a missing parameter, and `Long.parseLong`'s `NumberFormatException` for a missing
 * or unparsable `since` — all caught by the one `catch` at `:438`. A missing parameter is refused here
 * before the record is asked, which is the same answer the exception would have produced.
 */
internal fun parseWatcherConnection(server: String, url: String): WatcherConnection? {
    val endpoint = watcherQueryParameter(url, "endpoint") ?: return null
    val since = watcherQueryParameter(url, "since") ?: return null
    return try {
        WatcherConnection(server, endpoint, since.toLong())
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: NullPointerException) {
        null
    }
}

/**
 * `Uri.getQueryParameter(name)` for the links `services/watcher` builds: the first value wins, and the key and
 * the value are percent-decoded.
 *
 * Read with `java.net.URI` rather than `android.net.Uri` so the parsing is unit-tested on the JVM, as
 * `ui/web`'s own `isWatcherNotificationSettings` does. The two agree for these links: the page builds them
 * with `new URLSearchParams({ endpoint, since })` (`WatcherNotificationsTab.svelte`), whose values are
 * percent-encoded and contain no raw `&`, `=` or `+`. (`java.net.URLDecoder` also turns `+` into a space where
 * `Uri.decode` leaves it; no endpoint or `since` value carries one.)
 */
internal fun watcherQueryParameter(url: String, name: String): String? {
    val query = rawQueryOf(url) ?: return null
    for (pair in query.split('&')) {
        val separator = pair.indexOf('=')
        if (separator <= 0) continue
        if (decode(pair.substring(0, separator)) != name) continue
        return decode(pair.substring(separator + 1))
    }
    return null
}

/** `Uri.parse(endpoint).getHost()` (`:430`): never empty here, because [WatcherConnection] refused a hostless endpoint. */
private fun hostOf(endpoint: String): String =
    try {
        URI(endpoint).host.orEmpty()
    } catch (e: URISyntaxException) {
        ""
    }

private fun rawQueryOf(url: String): String? =
    try {
        URI(url).rawQuery
    } catch (e: URISyntaxException) {
        null
    }

private fun decode(value: String): String =
    try {
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())
    } catch (e: IllegalArgumentException) {
        // A malformed escape: keep the text as sent, the way `Uri.decode` leaves it alone.
        value
    }
