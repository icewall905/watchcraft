package org.watchcraft.android.app

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.watchcraft.android.BuildConfig
import org.watchcraft.android.InstallResultReceiver
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The self-updater, moved out of the Java shell: the GitHub releases check, the APK download, and the
 * hand-off to `PackageInstaller` that `InstallResultReceiver` reports on.
 *
 * ### This is a port, not a rewrite
 *
 * Every decision, string and timeout below is `MainActivity.java`'s (`RELEASES_API`, `checkForUpdate`,
 * `autoCheckForUpdate`, `fetchText`, `download`, `installApk`, `newerThan`, `number`). The order of the
 * user-visible steps is the same one v0.1.29 performs, because a wrong step here strands a television on an
 * old build:
 *
 * 1. Silent if a check is already running; otherwise "Still checking...".
 * 2. "Checking for a newer version..." unless the caller asked for a silent check.
 * 3. `GET` the releases feed, keep every `android-v*` tag newer than this build, take the newest, and use its
 *    first `.apk` asset.
 * 4. Nothing newer → "The Hub <version> is up to date." (only when the user asked).
 * 5. A silent check whose result is the version the user already declined (`updateSkipped`) → nothing at all.
 * 6. Download to `cacheDir/watchcraft-<version>.apk`, then hand it to `PackageInstaller` with a
 *    `PendingIntent` aimed at [InstallResultReceiver], and say "Installing The Hub <version>...".
 *
 * ### What is deliberately *not* ported
 *
 * The Java copy stays in `MainActivity.java` until the lead deletes that activity; both run in this APK and
 * both start a `PackageInstaller` session that reports to the same [InstallResultReceiver]. That duplication
 * is the plan's, temporary choice — see the note in `ui/menu` and the N-11 report. Nothing here writes the
 * `connection` preferences; `InstallResultReceiver` owns `updateSkipped` and this class only reads it, exactly
 * as the Java `checkForUpdate` did (`prefs.getString(InstallResultReceiver.SKIPPED, "")`).
 *
 * ### Why the seams exist
 *
 * `transport`, `installer` and `notices` are the three things a JVM test cannot do (sockets, the package
 * installer, a toast). They are constructor parameters with the real implementations as [create]'s defaults,
 * so `UpdaterFlowTest` can run the whole decision tree — including "a declined version stays quiet on launch
 * but is offered again from the menu" — without a device. The version comparison and the feed parsing are
 * plain functions ([newerThan], [newestRelease]) and are tested on their own.
 *
 * @param scope where the check runs. The Java used a single-thread executor that `onDestroy` shut down
 *   (`io.shutdownNow()`), so a cancelled scope aborts an in-flight check exactly as v0.1.29 did. The shell
 *   chooses: `AppContainer.appScope` keeps a downloaded APK coming after the activity is gone (the system's
 *   install prompt then appears over the launcher, which v0.1.29 would have abandoned), while a scope the
 *   activity cancels in `onDestroy` is the faithful behaviour. Either is safe — the session is the system's,
 *   not ours.
 * @param versionName `BuildConfig.VERSION_NAME`: the installed version the feed is compared against, and the
 *   version in every message.
 * @param cacheDir where the APK is written; the file is named after the version it holds.
 * @param skipped the version the user declined, for the silent check ([UpdateSkipStore]).
 */
class Updater internal constructor(
    private val scope: CoroutineScope,
    private val versionName: String,
    private val cacheDir: File,
    private val skipped: UpdateSkipStore,
    private val transport: UpdateTransport,
    private val installer: UpdateInstaller,
    private val notices: UpdateNotices,
    private val releasesUrl: String = RELEASES_URL,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {

    /** `updateBusy`: one check at a time, whichever entry point asked. */
    private val busy = AtomicBoolean(false)

    /**
     * Look for a newer release, then download and install it — `checkForUpdate(silent)`
     * (`MainActivity.java:596`).
     *
     * @param silent the launch check: no "checking", no "up to date", and no offer for a version the user
     *   already declined. A failure is silent too, as the Java's was. Called by the menu with `false`.
     *
     * Call on the main thread, as the Java did from the menu and from the WebView's launch callback. The work
     * moves to [ioDispatcher] and comes back to [mainDispatcher] for the toasts and the install, so the flags
     * and every message are touched on one thread.
     */
    fun checkForUpdate(silent: Boolean) {
        if (!busy.compareAndSet(false, true)) {
            if (!silent) notices.toast(STILL_CHECKING)
            return
        }
        if (!silent) notices.toast(CHECKING)
        scope.launch {
            try {
                val outcome = withContext(ioDispatcher) { resolve(silent) }
                withContext(mainDispatcher) {
                    busy.set(false)
                    when (outcome) {
                        Outcome.UpToDate -> if (!silent) notices.toast(upToDateMessage())
                        Outcome.Skipped -> Unit
                        is Outcome.Downloaded -> installApk(outcome.apk, outcome.version)
                    }
                }
            } catch (cancelled: CancellationException) {
                // The shell went away mid-check: the Java's `io.shutdownNow()` did the same, silently.
                throw cancelled
            } catch (error: Exception) {
                withContext(mainDispatcher) {
                    busy.set(false)
                    if (!silent) notices.toast("Update check failed: ${error.message}")
                }
            }
        }
    }

    /**
     * Everything that touches the network or the disk, in the Java's order: fetch, pick, skip, download.
     *
     * Runs on [ioDispatcher]. The two "nothing to do" answers are values rather than early toasts so that all
     * messages are shown from [mainDispatcher], where the Java showed them (`runOnUiThread`).
     */
    private suspend fun resolve(silent: Boolean): Outcome {
        val release = newestRelease(transport.text(releasesUrl), versionName)
            ?: return Outcome.UpToDate
        // Declined already: stay quiet until the menu asks again or a newer version appears (`MainActivity.java:608`).
        if (silent && release.version == skipped.skippedVersion()) return Outcome.Skipped
        val apk = File(cacheDir, "watchcraft-${release.version}.apk")
        transport.download(release.apkUrl, apk)
        return Outcome.Downloaded(apk, release.version)
    }

    /**
     * `installApk` (`MainActivity.java:717`): ask for the install permission when it is missing, otherwise hand
     * the APK to a full-install session that reports to [InstallResultReceiver].
     *
     * The two toasts are the Java's, and so are the two failure paths: a missing permission opens the
     * "install unknown apps" screen and stops, and a session that cannot start says so with the exception's
     * message instead of crashing the shell.
     */
    private fun installApk(apk: File, version: String) {
        if (!installer.canInstall()) {
            notices.toast(ALLOW_INSTALL)
            installer.requestInstallPermission()
            return
        }
        try {
            installer.install(apk, version)
            notices.toast("Installing The Hub $version...")
        } catch (error: Exception) {
            notices.toast("Could not start the update: ${error.message}")
        }
    }

    private fun upToDateMessage(): String = "The Hub $versionName is up to date."

    /** The three ways [resolve] can end. */
    private sealed interface Outcome {
        data object UpToDate : Outcome
        data object Skipped : Outcome
        class Downloaded(val apk: File, val version: String) : Outcome
    }

    companion object {

        /** `RELEASES_API` (`MainActivity.java:591`): newest first, thirty per page, no token. */
        const val RELEASES_URL = "https://api.github.com/repos/icewall905/watchcraft/releases?per_page=30"

        private const val STILL_CHECKING = "Still checking..."
        private const val CHECKING = "Checking for a newer version..."
        private const val ALLOW_INSTALL = "Allow The Hub to install apps, then check for updates again."

        /**
         * The shell's one line: an updater wired to this process's cache, package installer and toast, with the
         * version from `BuildConfig`.
         *
         * ```kotlin
         * private val updater by lazy { Updater.create(this, app.container.appScope) }
         * …
         * onLaunchUpdateCheck = { updater.checkForUpdate(silent = true) }   // HubShell's WebActions
         * checkForUpdates = { updater.checkForUpdate(silent = false) }      // HubMenuActions
         * ```
         */
        fun create(context: Context, scope: CoroutineScope): Updater {
            val app = context.applicationContext
            return Updater(
                scope = scope,
                versionName = BuildConfig.VERSION_NAME,
                cacheDir = app.cacheDir,
                skipped = PreferencesUpdateSkipStore(app.getSharedPreferences(Legacy.FILE, Context.MODE_PRIVATE)),
                transport = HttpUpdateTransport(BuildConfig.VERSION_NAME),
                installer = PackageInstallerUpdateInstaller(app),
                notices = ToastUpdateNotices(app),
            )
        }
    }
}

/**
 * The newest `android-v*` release with an APK, or `null` when this build is up to date.
 *
 * `checkForUpdate`'s selection loop (`MainActivity.java:597-611`), quirks included: a tag is compared against
 * *this* build and against the best candidate so far, and only the first asset whose name ends in `.apk` is
 * considered — so a release whose APK asset has no `browser_download_url` ends the scan with no offer at all,
 * which is what the Java did. Order of the feed does not matter; the highest version wins.
 *
 * Parsing is `kotlinx.serialization` rather than `org.json`, which is an Android class and would not run in a
 * JVM unit test (the same reason `WebScriptsTest` tests constants only). A malformed body still throws, so the
 * caller reports "Update check failed: …" exactly where the Java's `JSONException` was caught.
 */
internal fun newestRelease(releasesJson: String, currentVersion: String): UpdateRelease? {
    val releases = Json.parseToJsonElement(releasesJson) as? JsonArray
        ?: throw IllegalArgumentException("The release list is not a JSON array")
    var newest: String? = null
    var url: String? = null
    for (element in releases) {
        val release = element as? JsonObject
            ?: throw IllegalArgumentException("A release entry is not a JSON object")
        val tag = release.optString("tag_name", "") ?: ""
        if (!tag.startsWith(RELEASE_TAG_PREFIX)) continue
        val version = tag.substring(RELEASE_TAG_PREFIX.length)
        if (!newerThan(version, currentVersion)) continue
        val best = newest
        if (best != null && !newerThan(version, best)) continue
        val assets = release["assets"] as? JsonArray ?: continue
        for (asset in assets) {
            val fields = asset as? JsonObject
                ?: throw IllegalArgumentException("A release asset is not a JSON object")
            if (!(fields.optString("name", "") ?: "").endsWith(".apk")) continue
            newest = version
            url = fields.optString("browser_download_url", null)
            break
        }
    }
    return if (newest == null || url == null) null else UpdateRelease(newest, url)
}

/** One offer from the feed: the version to install and where its APK lives. */
internal data class UpdateRelease(val version: String, val apkUrl: String)

/**
 * `newerThan` (`MainActivity.java:744`): compare dot-separated versions part by part, numerically.
 *
 * The rules the Java encoded: a missing part is `0` (so `0.2` equals `0.2.0`), a part keeps only its leading
 * digits (so `0.2.0-rc1` is `0.2.0`, and `1-beta` is `1`), a part with no digits at all is `0`, and equal
 * versions are *not* newer. Those three cases are the difference between offering an update and nagging about
 * the installed build forever, so they are pinned in `UpdaterVersionTest`.
 */
internal fun newerThan(candidate: String, current: String): Boolean {
    val candidateParts = candidate.split('.')
    val currentParts = current.split('.')
    for (index in 0 until maxOf(candidateParts.size, currentParts.size)) {
        val left = candidateParts.getOrNull(index)?.let(::versionNumber) ?: 0
        val right = currentParts.getOrNull(index)?.let(::versionNumber) ?: 0
        if (left != right) return left > right
    }
    return false
}

/** `number` (`MainActivity.java:747`): leading digits of one part, `0` when there are none. */
private fun versionNumber(part: String): Int =
    part.replace(Regex("[^0-9].*$"), "").toIntOrNull() ?: 0

/** `"android-v"`, the tag prefix every app release carries (`android-v0.2.0`). */
private const val RELEASE_TAG_PREFIX = "android-v"

/**
 * `JSONObject.optString(name, fallback)` for one field of a release: a missing key answers [fallback], an
 * explicit JSON `null` answers the text `"null"` (which `org.json` did, and which matches no tag or asset name),
 * a non-string value answers its JSON text.
 */
private fun JsonObject.optString(name: String, fallback: String?): String? {
    val value: JsonElement = this[name] ?: return fallback
    return if (value is JsonPrimitive) value.content else value.toString()
}

/**
 * The network half of the check: the Java's `fetchText` and `download` (`MainActivity.java:683` and `:694`).
 *
 * Plain `HttpURLConnection` on purpose. The app's OkHttp client carries cookies, `X-Profile-Id` and the
 * `WatchCraftAndroid/…` User-Agent; GitHub wants none of that, and the update must not ride a request that a
 * misconfigured server address could redirect. The Java's two User-Agents (`TheHub/<version>` for both calls),
 * timeouts (15 s connect; 15 s read for the feed, 30 s for the APK) and manual redirect loop are unchanged.
 */
internal interface UpdateTransport {

    /** The feed body as UTF-8 text; throws when the request fails. */
    fun text(url: String): String

    /** Writes [url] to [target], following up to five redirects; throws on any other status. */
    fun download(url: String, target: File)
}

/** The install half: the permission question and the `PackageInstaller` session (`MainActivity.java:717`). */
internal interface UpdateInstaller {

    /** `canRequestPackageInstalls()` — whether this device lets The Hub replace itself without a prompt. */
    fun canInstall(): Boolean

    /** The "install unknown apps" screen for this package; a device without one is not an error. */
    fun requestInstallPermission()

    /** Start the full-install session; throws whatever the platform threw, for the caller's message. */
    fun install(apk: File, version: String)
}

/** What the check says to the viewer. The Java's `toast()` (`MainActivity.java:980`). */
internal interface UpdateNotices {
    fun toast(message: String)
}

/**
 * The version the viewer declined, as `InstallResultReceiver` recorded it (`SKIPPED`, in the shell's
 * `connection` preferences). Read-only here: the receiver owns the write.
 */
internal fun interface UpdateSkipStore {
    fun skippedVersion(): String?
}

/*
 * The three strings this file shares with the manifest-declared `InstallResultReceiver` are that class's own
 * constants — `ACTION`, `EXTRA_VERSION` and `SKIPPED` — used directly at the two places below. They were widened
 * from package-private for exactly this: a literal repeated on the Kotlin side is a wire contract nobody checks,
 * and the receiver is the only thing that learns whether an install worked.
 */

/** `fetchText` and `download`, byte for byte (`MainActivity.java:683-716`). */
internal class HttpUpdateTransport(private val versionName: String) : UpdateTransport {

    private val userAgent = "TheHub/$versionName"

    override fun text(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.setRequestProperty("User-Agent", userAgent)
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        try {
            connection.inputStream.use { input ->
                val body = ByteArrayOutputStream()
                val chunk = ByteArray(16384)
                while (true) {
                    val read = input.read(chunk)
                    if (read <= 0) break
                    body.write(chunk, 0, read)
                }
                return body.toString("UTF-8")
            }
        } finally {
            connection.disconnect()
        }
    }

    override fun download(url: String, target: File) {
        var address = url
        for (hop in 0 until MAX_REDIRECTS) {
            val connection = URL(address).openConnection() as HttpURLConnection
            connection.setRequestProperty("User-Agent", userAgent)
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = DOWNLOAD_READ_TIMEOUT_MS
            val code = connection.responseCode
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val next = connection.getHeaderField("Location")
                connection.disconnect()
                if (next == null) throw IllegalStateException("Redirect without a target")
                address = next
                continue
            }
            if (code != 200) {
                connection.disconnect()
                throw IllegalStateException("Download returned HTTP $code")
            }
            try {
                connection.inputStream.use { input ->
                    FileOutputStream(target).use { output ->
                        val chunk = ByteArray(65536)
                        while (true) {
                            val read = input.read(chunk)
                            if (read <= 0) break
                            output.write(chunk, 0, read)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            return
        }
        throw IllegalStateException("Too many redirects")
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 15_000
        const val DOWNLOAD_READ_TIMEOUT_MS = 30_000

        /** The Java's `for (int hop = 0; hop < 5; hop++)`: five requests at most, then "Too many redirects". */
        const val MAX_REDIRECTS = 5
    }
}

/**
 * `installApk`'s session, with the Java's own parameters: `MODE_FULL_INSTALL`, `openWrite("watchcraft", 0,
 * length)`, a 64 KiB copy with an `fsync`, and the mutable `PendingIntent` API 31+ requires the installer to
 * fill in `EXTRA_STATUS` through.
 */
internal class PackageInstallerUpdateInstaller(private val context: Context) : UpdateInstaller {

    override fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    override fun requestInstallPermission() {
        try {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (ignored: ActivityNotFoundException) {
            // A device without that screen: the toast has already told the viewer what to change.
        }
    }

    override fun install(apk: File, version: String) {
        val installer = context.packageManager.packageInstaller
        val session = installer.openSession(
            installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)),
        )
        try {
            session.openWrite("watchcraft", 0, apk.length()).use { output ->
                apk.inputStream().use { input ->
                    val chunk = ByteArray(65536)
                    while (true) {
                        val read = input.read(chunk)
                        if (read <= 0) break
                        output.write(chunk, 0, read)
                    }
                }
                session.fsync(output)
            }
            @Suppress("UnspecifiedImmutableFlag")
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val result = PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, InstallResultReceiver::class.java)
                    .setAction(InstallResultReceiver.ACTION)
                    .putExtra(InstallResultReceiver.EXTRA_VERSION, version),
                flags,
            )
            session.commit(result.intentSender)
        } finally {
            session.close()
        }
    }
}

/**
 * The Java's `toast()` (`MainActivity.java:980`) on the application context.
 *
 * The one difference in the whole port, and it cannot be observed on a working install: a check that was
 * still running when the activity went away can now reach the screen. The Java kept an activity and suppressed
 * the message instead (`if (!destroyed)`), which is not available to a coroutine that outlives a composition —
 * and silence was never the point, it was not touching a destroyed view. The strings are identical.
 */
internal class ToastUpdateNotices(private val context: Context) : UpdateNotices {

    override fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }
}

/**
 * `InstallResultReceiver.SKIPPED`, read through the shell's `connection` preferences file
 * (`InstallResultReceiver.PREFS`, which `app/Legacy.FILE` is).
 */
internal class PreferencesUpdateSkipStore(private val preferences: SharedPreferences) : UpdateSkipStore {

    override fun skippedVersion(): String? = preferences.getString(InstallResultReceiver.SKIPPED, null)
}
