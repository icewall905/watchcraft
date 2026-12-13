package org.watchcraft.android.ui.nav

import java.net.URLDecoder

/**
 * The one table between a web path and a [Route], in both directions.
 *
 * Every native screen stands for exactly one web path and every web path stands for exactly one route:
 * a path with a native screen maps to it (`/watch/9fA?t=42` → [Route.Watch]), anything else maps to
 * [Route.Web] carrying the path it was given, and [toPath] walks the same table backwards. The old shell
 * kept the same knowledge implicitly — `currentPath` plus the `startsWith` chain in
 * `MainActivity.updateLocation` (`MainActivity.java:396`) — which is why this file exists as its own
 * tested unit before any screen does: N-08 asks [isNative] to let a link leave the WebView, and the rail
 * and the Back handling ask [destination] where a path should land.
 *
 * Two questions are deliberately separate:
 *
 * - [toRoute] — *declared*: what this path is in the plan's route list. The graph has a screen for it,
 *   and the mapper's unit tests pin the whole `Feature.ALL` table.
 * - [isNative] / [destination] — *shipped*: whether **this build** draws that screen or hands the path to
 *   the WebView. The release cut (android-v0.2.0) is native home + player only, so a path like `/music`
 *   is a declared route that still opens the web page: the shell must not send a viewer to a placeholder
 *   screen. Each screen ticket (N-14, N-17, N-18, N-19) flips its own line in [shipped]; nothing else
 *   moves.
 */
object WebRouteMapper {

    /**
     * The route this path declares, or [Route.Web] for a path no native screen owns.
     *
     * [path] is the path alone — what `Uri.getPath()` gave the old shell — plus, optionally, the encoded
     * [query] (`q=cats+and+dogs`). A fragment is a web-only detail: it is kept on a [Route.Web] and
     * dropped for a native route, whose screen scrolls itself.
     */
    fun toRoute(path: String?, query: String? = null): Route {
        val raw = path?.trim().orEmpty()
        val hash = raw.indexOf('#')
        val fragment = if (hash >= 0) raw.substring(hash) else ""
        val beforeFragment = if (hash >= 0) raw.substring(0, hash) else raw
        // A caller may hand over a whole location (`/watch/9fA?t=42`) — `currentPath` was exactly that in the
        // Java shell — so the query is read out of the path when it is not passed separately.
        val parameters = query ?: beforeFragment.substringAfter('?', "").takeIf { it.isNotEmpty() }
        val location = canonicalLocation(beforeFragment.substringBefore('?'))
        return declared(location, parameters)
            ?: Route.Web(location + (parameters?.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()) + fragment)
    }

    /**
     * The web path a route stands for — `/watch/9fA?t=42` — or `null` for a shell state ([Route.Setup],
     * [Route.SignIn], [Route.Profiles]), which no page stands for.
     *
     * This is the reverse of [toRoute]: `toPath(toRoute(p)) == p` for every path in `Feature.ALL` and for
     * every detail path the app links to (`WebRouteMapperTest`).
     */
    fun toPath(route: Route): String? = when (route) {
        Route.Setup, Route.SignIn, Route.Profiles -> null
        Route.Home -> "/"
        Route.Shorts -> "/shorts"
        Route.Music -> "/music"
        Route.Jellyfin -> "/jellyfin"
        is Route.Category -> "/category/${encode(route.id)}"
        is Route.Channel -> "/channel/${encode(route.ref)}"
        is Route.Search -> if (route.query.isEmpty()) "/find" else "/find?q=${encode(route.query)}"
        is Route.Watch -> "/watch/${encode(route.videoId)}" +
            (route.startSeconds?.takeIf { it >= 0 }?.let { "?t=$it" } ?: "")
        is Route.JellyfinLibrary -> "/jellyfin/library/${encode(route.libraryId)}"
        is Route.JellyfinItem -> "/jellyfin/item/${encode(route.itemId)}"
        is Route.JellyfinPlay -> "/jellyfin/play/${encode(route.itemId)}" +
            (route.startSeconds?.takeIf { it >= 0 }?.let { "?start=$it" } ?: "")
        is Route.Web -> route.path
    }

    /**
     * Whether this build draws [path] natively, which is the question N-08's interception asks before it
     * lets a same-origin link leave the WebView (`NativeRouteGate`).
     *
     * False for every page the release cut leaves to the web, false for an unknown path, and false for a
     * [Route.Web] however familiar the path looks.
     */
    fun isNative(path: String?): Boolean = shipped(toRoute(path))

    /**
     * Where a web path should land in this build: the native [Route] when the screen exists, else a
     * [Route.Web] carrying the path (and [query]) untouched, so the WebView loads exactly the URL the
     * user followed.
     *
     * This is what the shell navigates by — a rail button, the start page, a Watcher notification — so a
     * declared-but-unshipped route can never strand a viewer on a placeholder.
     */
    fun destination(path: String?, query: String? = null): Route {
        val route = toRoute(path, query)
        return if (shipped(route)) route else Route.Web(toPath(route) ?: canonicalLocation(path))
    }

    /**
     * The page a path stands for, whether or not a native screen owns it — the route the shell uses when the
     * "Native screens" switch is off, i.e. everything is the WebView, as in v0.1.29.
     *
     * A path that already is a [Route.Web] comes back unchanged (query and fragment included); a native route
     * comes back as its web path, so `webRoute("/watch/9fA", "t=42")` is `Web("/watch/9fA?t=42")`.
     */
    fun webRoute(path: String?, query: String? = null): Route.Web {
        val route = toRoute(path, query)
        return route as? Route.Web ?: Route.Web(toPath(route) ?: "/")
    }

    /**
     * The declared route for a path, before the shipped question — the plan's route list, path by path.
     * `null` means the path belongs to no native screen.
     */
    private fun declared(location: String, query: String?): Route? {
        val category = singleSegment(location, "/category")
        val channel = singleSegment(location, "/channel")
        val library = singleSegment(location, "/jellyfin/library")
        val item = singleSegment(location, "/jellyfin/item")
        val play = singleSegment(location, "/jellyfin/play")
        val watch = singleSegment(location, "/watch")
        return when {
            location == "/" -> Route.Home
            location == "/shorts" -> Route.Shorts
            location == "/music" -> Route.Music
            location == "/jellyfin" -> Route.Jellyfin
            category != null -> Route.Category(category)
            channel != null -> Route.Channel(channel)
            library != null -> Route.JellyfinLibrary(library)
            item != null -> Route.JellyfinItem(item)
            play != null -> Route.JellyfinPlay(play, parameter(query, "start")?.toDoubleOrNull()?.toInt()?.takeIf { it >= 0 })
            location == "/find" -> Route.Search(decode(parameter(query, "q")).orEmpty())
            watch != null -> Route.Watch(watch, parameter(query, "t")?.toIntOrNull()?.takeIf { it >= 0 })
            else -> null
        }
    }

    /**
     * The screens this build draws natively. Home (N-13) and the player (N-16) are the 0.2.0 cut; the
     * routes below them are declared, mapped, tested and reachable in the graph, and their paths open the
     * web page until their ticket lands and adds a line here.
     */
    private fun shipped(route: Route): Boolean = when (route) {
        Route.Home, is Route.Watch, is Route.JellyfinPlay -> true
        else -> false
    }

    /** `""` is The Screen, `news` is `/news`; the rest of the string is left exactly as given. */
    private fun canonicalLocation(path: String?): String {
        val value = path?.trim().orEmpty()
        return when {
            value.isEmpty() || value == "/" -> "/"
            value.startsWith("/") -> value
            else -> "/$value"
        }
    }

    /** The value of one `&`-separated pair in an encoded query, still encoded, or `null` if absent. */
    private fun parameter(query: String?, name: String): String? {
        if (query.isNullOrEmpty()) return null
        return query.split('&')
            .firstOrNull { pair -> pair.substringBefore('=') == name }
            ?.substringAfter('=', "")
            ?.takeIf { it.isNotEmpty() }
    }

    /**
     * One path segment under [prefix], or `null` when [location] is something else — a deeper path, no
     * path, or the bare prefix. `/category/a/b` is not the category screen, so it stays a web page.
     */
    private fun singleSegment(location: String, prefix: String): String? {
        if (!location.startsWith("$prefix/")) return null
        return location.substring(prefix.length + 1).takeIf { it.isNotEmpty() && !it.contains('/') }
    }

    /**
     * Decodes one query value the way the web wrote it — `+` and `%20` both mean a space. A malformed
     * escape is left as it arrived rather than thrown away.
     */
    private fun decode(value: String?): String? {
        if (value == null) return null
        return runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault(value)
    }
}
