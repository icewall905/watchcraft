package org.watchcraft.android.ui.web

import org.watchcraft.android.ServerAddress
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** One `WebViewClient.shouldOverrideUrlLoading` call, as plain values so it can be decided in a JVM test. */
internal data class WebLoadRequest(
    val url: String,
    val mainFrame: Boolean = true,
    val gesture: Boolean = false,
)

/** What the WebView shell does with that request. */
internal sealed interface WebRequestDecision {

    /** Return false: the WebView loads it. */
    data object LoadInWebView : WebRequestDecision

    /** The path has a native screen: hand it to the navigation layer and consume the load. */
    data class NavigateNative(val path: String, val url: String) : WebRequestDecision

    /** Another origin: deny the microphone, hand the link to another app, consume the load. */
    data class OpenExternal(val url: String) : WebRequestDecision

    /**
     * The `watchcraft-watcher:` scheme, always consumed. [action] is null when the link is not allowed to do
     * anything (no gesture, plain http, another page, or a page that is not the notifications settings tab).
     */
    data class WatcherLink(val action: WatcherLinkAction?, val url: String) : WebRequestDecision
}

/** The two actions `services/watcher`'s settings page can ask the device to perform. */
enum class WatcherLinkAction { ENABLE, DISABLE }

/** The custom scheme the web's Watcher settings page navigates to (`MainActivity.java:472`). */
internal const val WATCHER_SCHEME = "watchcraft-watcher"

/**
 * The `shouldOverrideUrlLoading` decision, in the same order as `MainActivity.java:465-483`:
 *
 * 1. a sub-frame request is never the shell's business;
 * 2. the `watchcraft-watcher:` scheme is consumed and only acted on when it is a real, same-origin click on
 *    the watcher-notifications settings page over https;
 * 3. another origin opens outside the app;
 * 4. **new in the port**: a same-origin path with a native screen (and the kill switch on) is navigated
 *    natively instead of loaded;
 * 5. everything else loads in the WebView.
 *
 * The gate is only asked in case 4, so with the kill switch off this function cannot depend on the mapper at
 * all — the WebView shell has to work exactly as it does today even if the mapper is wrong or absent.
 */
internal fun decideWebRequest(
    request: WebLoadRequest,
    server: String,
    nativeScreens: Boolean,
    gate: NativeRouteGate,
    currentPageUrl: String?,
): WebRequestDecision {
    if (!request.mainFrame) return WebRequestDecision.LoadInWebView

    if (schemeOf(request.url) == WATCHER_SCHEME) {
        val allowed = request.gesture &&
            server.startsWith("https://") &&
            currentPageUrl != null &&
            ServerAddress.sameOrigin(server, currentPageUrl) &&
            isWatcherNotificationSettings(currentPageUrl)
        val action = when {
            !allowed -> null
            hostOf(request.url) == "enable" -> WatcherLinkAction.ENABLE
            hostOf(request.url) == "disable" -> WatcherLinkAction.DISABLE
            else -> null
        }
        return WebRequestDecision.WatcherLink(action = action, url = request.url)
    }

    if (!ServerAddress.sameOrigin(server, request.url)) return WebRequestDecision.OpenExternal(request.url)

    // The home route is "/", so a bare origin counts as the start page rather than an empty path.
    val path = webPathOf(request.url).ifEmpty { "/" }
    if (nativeScreens && gate.isNative(path)) return WebRequestDecision.NavigateNative(path = path, url = request.url)
    return WebRequestDecision.LoadInWebView
}

/**
 * `Uri.getPath()`, with the Java's null → `"/"` fallback (`MainActivity.java:394`). An empty path stays
 * empty: the Java only replaced a *null* one.
 */
internal fun webPathOf(url: String): String = uriOf(url)?.path ?: "/"

/** `Uri.getEncodedQuery()`. */
internal fun rawQueryOf(url: String): String? = uriOf(url)?.rawQuery

/**
 * `Uri.getQueryParameter(name)`: the first value for [name] in [url]'s query.
 *
 * The value is decoded with [URLDecoder], which is the decoding `Uri.getQueryParameter` itself applies:
 * `Uri.decode(value, convertPlus = true)`, i.e. `%XX` octets *and* `+` as a space. This is that call — not an
 * approximation of `Uri.decode` alone, which leaves a `+` standing — so a caller must not "fix" the `+`
 * handling away.
 *
 * Read with [URI] rather than `android.net.Uri` so the policy below is unit-tested on the JVM, the same choice
 * [isWatcherNotificationSettings] makes. Three departures, invisible to every caller here, which either compares
 * the answer against a literal or parses it, and refuses both variants the same way: the key is decoded before
 * matching (`tab`, `endpoint` and `since` are all outside `Uri.encode`'s escape set, so the two agree), a
 * segment without `=` is not a parameter (`?tab` answers `null` here, `""` there), and a malformed escape is
 * returned as sent where `Uri` substitutes U+FFFD.
 */
internal fun queryParameterOf(url: String, name: String): String? {
    val query = rawQueryOf(url) ?: return null
    for (pair in query.split('&')) {
        val separator = pair.indexOf('=')
        if (separator <= 0) continue
        if (decode(pair.substring(0, separator)) != name) continue
        return decode(pair.substring(separator + 1))
    }
    return null
}

/** `updateLocation`'s `currentPath`: the path plus `?query` when there is one (`MainActivity.java:395-396`). */
internal fun currentLocationOf(url: String): String {
    val query = rawQueryOf(url)
    return webPathOf(url) + if (query == null) "" else "?$query"
}

/**
 * `isWatcherNotificationSettings` (`MainActivity.java:458-462`): the `/settings` page with `tab=watcher-notifications`.
 * Read with [URI] rather than `android.net.Uri` so the decision above can be unit-tested on the JVM.
 */
internal fun isWatcherNotificationSettings(url: String): Boolean {
    val uri = uriOf(url) ?: return false
    if (uri.path != "/settings") return false
    return queryParameterOf(url, "tab") == "watcher-notifications"
}

private fun schemeOf(url: String): String? = uriOf(url)?.scheme

private fun hostOf(url: String): String? = uriOf(url)?.host

private fun decode(value: String): String =
    try {
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())
    } catch (e: IllegalArgumentException) {
        value
    }

private fun uriOf(url: String): URI? =
    try {
        URI(url)
    } catch (e: URISyntaxException) {
        null
    }
