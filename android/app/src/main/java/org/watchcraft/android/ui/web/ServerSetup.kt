package org.watchcraft.android.ui.web

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.watchcraft.android.ServerAddress
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import javax.net.ssl.SSLException

/**
 * The server setup decision: `MainActivity.showSetup()`'s connect handler and `checkServer()`
 * (`MainActivity.java:139-224`), as functions that can be reasoned about and tested without a screen.
 *
 * The screen in `SetupScreen.kt` only draws and calls; everything that decides anything — what counts as a
 * valid address, what the health probe says, what gets persisted — is here.
 *
 * The messages are the Java's, character for character, because they are what the user is told when their
 * server is unreachable and the lead's acceptance for this half of T-206 is "same error messages".
 */

/** The address the field shows when nothing is saved (`MainActivity.java:159`). */
internal const val SAMPLE_ADDRESS = "https://hub.tdgs.org"

/** `Math.min(...)`: the Java read at most 8192 bytes of the health body (`MainActivity.java:211-215`). */
private const val MAX_HEALTH_BYTES = 8192

/** `setConnectTimeout(12000)` / `setReadTimeout(12000)` (`MainActivity.java:204`). */
private const val TIMEOUT_MS = 12000

/** `MainActivity.java:207`. */
private const val REDIRECT_MESSAGE = "This address redirects. Enter the final Hub HTTPS address instead."

/** `MainActivity.java:216`. */
private const val HEALTH_MESSAGE = "This address did not return a Hub health response. Check the server address."

/** `MainActivity.java:219`. */
private const val CERTIFICATE_MESSAGE =
    "The server's HTTPS certificate could not be verified. Check its certificate and address."

/** `MainActivity.java:220`. */
private const val HOST_MESSAGE = "Server name not found. Check the address, network or VPN connection."

/** `MainActivity.java:221`. */
private const val TIMEOUT_MESSAGE = "The server took too long to respond. Check your connection and try again."

/** `MainActivity.java:222`. */
private const val UNREACHABLE_MESSAGE = "Could not connect to The Hub. Check the address and that your server is running."

/** `ServerAddress.normalize`'s own last resort, used only if a thrown address error carries no message. */
private const val INVALID_MESSAGE = "That server address is not valid."

/** What pressing "Connect to The Hub" decided (`MainActivity.java:177-189`). */
internal sealed interface SetupDecision {

    /** The address answers, and is normalized and migrated: persist it and leave the screen. */
    data class Configured(val server: String, val httpAllowed: Boolean) : SetupDecision

    /** The Java's red feedback line: the address is unusable or the server did not answer. */
    data class Rejected(val message: String) : SetupDecision
}

/** The health probe, injectable so a test can decide without a socket. */
internal typealias HealthCheck = (target: String) -> String?

/**
 * `ServerAddress.migrate(ServerAddress.normalize(input, httpAllowed))`.
 *
 * `normalize` is what `showSetup` ran on the typed address (`MainActivity.java:172`). `migrate` is what
 * `onCreate` ran on the saved one (`MainActivity.java:129`), and it is applied here as well so the address
 * that gets stored is the one the next launch would settle on — otherwise typing the retired household
 * address would save a value the app immediately rewrites.
 *
 * Throws [IllegalArgumentException] with `ServerAddress`'s own message, exactly as the Java's catch expects.
 */
internal fun normalizeAndMigrate(input: String, httpAllowed: Boolean): String =
    ServerAddress.migrate(ServerAddress.normalize(input, httpAllowed))

/**
 * The field's initial text: the saved server, migrated like `onCreate` did, or [SAMPLE_ADDRESS] when nothing
 * is saved or the saved value no longer parses (in which case the shell showed this screen with the sample).
 */
internal fun prefillAddress(saved: String, httpAllowed: Boolean): String {
    if (saved.isBlank()) return SAMPLE_ADDRESS
    return try {
        ServerAddress.migrate(ServerAddress.normalize(saved, httpAllowed))
    } catch (e: IllegalArgumentException) {
        SAMPLE_ADDRESS
    }
}

/**
 * The whole decision: normalize (and migrate) the typed address, then ask the server's `/api/health`.
 *
 * The order is the Java's: `normalize` throws before a request is made, so an HTTP address without the opt-in,
 * or a URL with a path, never reaches the network.
 */
internal fun configureServer(
    input: String,
    httpAllowed: Boolean,
    check: HealthCheck = ::checkServer,
): SetupDecision {
    val target = try {
        normalizeAndMigrate(input, httpAllowed)
    } catch (e: IllegalArgumentException) {
        return SetupDecision.Rejected(e.message ?: INVALID_MESSAGE)
    }
    val issue = check(target) ?: return SetupDecision.Configured(server = target, httpAllowed = httpAllowed)
    return SetupDecision.Rejected(issue)
}

/**
 * `checkServer` (`MainActivity.java:200-224`): one GET of `<server>/api/health`, no redirects followed, and
 * null when the body is a Hub health answer with `ok`.
 *
 * The Java parsed the body with `org.json` (`new JSONObject(body).optBoolean("ok")`); this parses the same
 * field with the kotlinx JSON the rest of the app already uses, so the probe can be unit-tested on the JVM.
 * `optBoolean`'s semantics are kept: a missing key or a non-boolean value is false, the strings "true"/"false"
 * count, and a body that is not a JSON object fails the same way `new JSONObject(...)` failed — into the
 * catch-all, i.e. "Could not connect to The Hub…".
 */
internal fun checkServer(target: String): String? {
    var connection: HttpURLConnection? = null
    try {
        connection = URL("$target/api/health").openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", "application/json")
        val code = connection.responseCode
        if (code in 300..399) return REDIRECT_MESSAGE
        if (code != 200) return "The server returned HTTP $code. Check the address and try again."
        val body = connection.inputStream.use { stream -> readHealthBody(stream) }
        if (body.size > MAX_HEALTH_BYTES || !healthOk(body)) return HEALTH_MESSAGE
        return null
    } catch (e: SSLException) {
        return CERTIFICATE_MESSAGE
    } catch (e: UnknownHostException) {
        return HOST_MESSAGE
    } catch (e: SocketTimeoutException) {
        return TIMEOUT_MESSAGE
    } catch (e: Exception) {
        return UNREACHABLE_MESSAGE
    } finally {
        connection?.disconnect()
    }
}

/** The Java's bounded read: one byte past the cap is enough to know the answer is too big (`:210-215`). */
private fun readHealthBody(input: InputStream): ByteArray {
    val buffer = ByteArrayOutputStream()
    val chunk = ByteArray(1024)
    while (buffer.size() <= MAX_HEALTH_BYTES) {
        val read = input.read(chunk, 0, minOf(chunk.size, MAX_HEALTH_BYTES + 1 - buffer.size()))
        if (read == -1) break
        buffer.write(chunk, 0, read)
    }
    return buffer.toByteArray()
}

/** `new JSONObject(body).optBoolean("ok")`, as described on [checkServer]. */
private fun healthOk(body: ByteArray): Boolean {
    val value = Json.parseToJsonElement(String(body, StandardCharsets.UTF_8))
    val fields = value as? JsonObject ?: throw IllegalArgumentException("Not a Hub health object")
    val ok = fields["ok"] as? JsonPrimitive ?: return false
    return ok.booleanOrNull ?: (ok.isString && ok.content.equals("true", ignoreCase = true))
}
