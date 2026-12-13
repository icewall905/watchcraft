package org.watchcraft.android.ui.nav

/**
 * One screen the native shell can show, with its arguments — independent of how it was reached.
 *
 * The app keeps two names for every screen. A [Route] is the app's own word: what the nav graph
 * holds, what the rail highlights, what a Back stack entry is. Its web path is the server's word: the
 * URL the WebView loads and the string the old shell kept in `currentPath` (`MainActivity.java:337`).
 * [WebRouteMapper] is the only place that translates between them, in both directions.
 *
 * [Setup], [SignIn] and [Profiles] are shell states rather than pages: no path stands for them, so
 * [WebRouteMapper.toPath] answers `null`. The web's sign-in and profile picker live at `/welcome`,
 * which stays a web route in 0.2.0 — N-10 brings those two screens natively, N-24 sends the user to
 * `/welcome` until then.
 */
sealed interface Route {

    /**
     * Where a device without a server starts: the address form (`MainActivity.showSetup()`,
     * `MainActivity.java:139`). The release cut folds this screen into N-08, which ports
     * `showSetup()`/`checkServer()` verbatim.
     */
    data object Setup : Route

    /** Sign-in. Native from N-10; today the shell shows `/welcome` in the WebView instead. */
    data object SignIn : Route

    /** Who is watching (`/profiles` picker). Native from N-10, web `/welcome` until then. */
    data object Profiles : Route

    /** `/` — The Screen: the home feed (N-13). */
    data object Home : Route

    /** `/category/{id}` — a category grid (N-14). */
    data class Category(val id: String) : Route

    /** `/channel/{ref}` — one channel's page (N-14). */
    data class Channel(val ref: String) : Route

    /** `/find?q=` — search (N-14). [query] is the text the user typed, not the encoded form. */
    data class Search(val query: String) : Route

    /**
     * `/watch/{id}?t=` — the player (N-16, on N-15's controller). [startSeconds] is `t`, the resume
     * position the web player links with; `null` (or a negative value) means "from the start".
     */
    data class Watch(val videoId: String, val startSeconds: Int? = null) : Route

    /** `/shorts` — The Scroll (N-17). */
    data object Shorts : Route

    /** `/music` — The Jukebox (N-18). */
    data object Music : Route

    /** `/jellyfin` — The Marquee's home (N-19). */
    data object Jellyfin : Route

    /** `/jellyfin/library/{id}` — one Jellyfin library (N-19). */
    data class JellyfinLibrary(val libraryId: String) : Route

    /** `/jellyfin/item/{id}` — one Jellyfin item's page (N-19). */
    data class JellyfinItem(val itemId: String) : Route

    /**
     * `/jellyfin/play/{id}?start=` — a Jellyfin film or episode on the native player (N-19). [startSeconds] is the
     * page's `start`; `null` resumes where Jellyfin remembers.
     */
    data class JellyfinPlay(val itemId: String, val startSeconds: Int? = null) : Route

    /**
     * Any other page, drawn by the WebView fallback (N-08). [path] is the whole location the page
     * needs: path plus query, and the fragment when the link has one — the Watcher notification opens
     * `/watcher#watch-updates` (`MainActivity.java:80`). The shell never parses it.
     */
    data class Web(val path: String) : Route
}

/**
 * The route strings the nav graph is built from, in the vocabulary navigation-compose understands:
 * fixed segments, `{placeholders}` for arguments, and `?name={name}` for optional query arguments.
 *
 * They live here, next to [Route], so that [Routes.destination] and the graph cannot drift apart: the
 * graph registers these strings and [Routes.destination] fills the same strings. None of them starts
 * with `/`, because navigation-compose parses a route as a relative URI. A route that no longer
 * matches its screen is a compile-visible edit in one file, and
 * `RoutesTest.every route has a destination string its pattern parses back` fails if the two halves
 * ever disagree.
 */
internal object Patterns {
    const val Setup = "shell/setup"
    const val SignIn = "shell/sign-in"
    const val Profiles = "shell/profiles"

    const val Home = "home"
    const val Shorts = "shorts"
    const val Music = "music"
    const val Jellyfin = "jellyfin"

    const val CategoryBase = "category"
    const val ChannelBase = "channel"
    const val SearchBase = "search"
    const val WatchBase = "watch"
    const val JellyfinLibraryBase = "jellyfin/library"
    const val JellyfinItemBase = "jellyfin/item"
    const val JellyfinPlayBase = "jellyfin/play"
    const val WebBase = "web"

    const val Category = "$CategoryBase/{id}"
    const val Channel = "$ChannelBase/{ref}"
    const val Search = "$SearchBase?q={q}"
    const val Watch = "$WatchBase/{videoId}?t={t}"
    const val JellyfinLibrary = "$JellyfinLibraryBase/{id}"
    const val JellyfinItem = "$JellyfinItemBase/{id}"
    const val JellyfinPlay = "$JellyfinPlayBase/{id}?start={start}"
    const val Web = "$WebBase?path={path}"
}

/**
 * Navigation-compose route strings, built from [Route] and parsed back.
 *
 * A destination string is *not* a web path: it is what the Back stack stores, so every argument in it
 * is percent-encoded by [encode] and decoded by the graph when it reads the argument back. The web
 * paths themselves are [WebRouteMapper]'s business.
 */
object Routes {

    /**
     * The nav-graph route for [route], with its arguments filled in: `watch/9fA?t=42`.
     *
     * An absent argument drops its whole `?name={name}` clause rather than leaving a placeholder or an
     * empty value behind, so `Watch("9fA")` is `watch/9fA` and the graph's `defaultValue` supplies `t`.
     */
    fun destination(route: Route): String = when (route) {
        Route.Setup -> Patterns.Setup
        Route.SignIn -> Patterns.SignIn
        Route.Profiles -> Patterns.Profiles
        Route.Home -> Patterns.Home
        Route.Shorts -> Patterns.Shorts
        Route.Music -> Patterns.Music
        Route.Jellyfin -> Patterns.Jellyfin
        is Route.Category -> withArgument(Patterns.Category, "id", route.id)
        is Route.Channel -> withArgument(Patterns.Channel, "ref", route.ref)
        is Route.Search -> withQuery(Patterns.Search, "q", route.query)
        is Route.Watch -> {
            val path = withArgument(Patterns.Watch, "videoId", route.videoId)
            val seconds = route.startSeconds?.takeIf { it >= 0 }
            if (seconds == null) path.dropQuery() else path.replace("{t}", seconds.toString())
        }
        is Route.JellyfinLibrary -> withArgument(Patterns.JellyfinLibrary, "id", route.libraryId)
        is Route.JellyfinItem -> withArgument(Patterns.JellyfinItem, "id", route.itemId)
        is Route.JellyfinPlay -> {
            val path = withArgument(Patterns.JellyfinPlay, "id", route.itemId)
            val seconds = route.startSeconds?.takeIf { it >= 0 }
            if (seconds == null) path.dropQuery() else path.replace("{start}", seconds.toString())
        }
        is Route.Web -> withArgument(Patterns.Web, "path", route.path)
    }

    /**
     * The route a Back stack entry stands for, or `null` for a destination this app did not register
     * (the graph root, and anything navigation-compose synthesises).
     *
     * [argument] reads one argument of the entry — `{ name -> entry.arguments?.getString(name) }` in
     * the shell. It is a lambda rather than a `Bundle` so that this function stays a pure mapping the
     * unit tests can drive with a map.
     */
    fun routeOf(pattern: String?, argument: (String) -> String?): Route? = when (pattern) {
        Patterns.Setup -> Route.Setup
        Patterns.SignIn -> Route.SignIn
        Patterns.Profiles -> Route.Profiles
        Patterns.Home -> Route.Home
        Patterns.Shorts -> Route.Shorts
        Patterns.Music -> Route.Music
        Patterns.Jellyfin -> Route.Jellyfin
        Patterns.Category -> Route.Category(argument("id").orEmpty())
        Patterns.Channel -> Route.Channel(argument("ref").orEmpty())
        Patterns.Search -> Route.Search(argument("q").orEmpty())
        Patterns.Watch -> Route.Watch(
            videoId = argument("videoId").orEmpty(),
            startSeconds = argument("t")?.toIntOrNull()?.takeIf { it >= 0 },
        )
        Patterns.JellyfinLibrary -> Route.JellyfinLibrary(argument("id").orEmpty())
        Patterns.JellyfinItem -> Route.JellyfinItem(argument("id").orEmpty())
        Patterns.JellyfinPlay -> Route.JellyfinPlay(
            itemId = argument("id").orEmpty(),
            startSeconds = argument("start")?.toIntOrNull()?.takeIf { it >= 0 },
        )
        Patterns.Web -> Route.Web(argument("path").orEmpty())
        else -> null
    }
}

/**
 * Percent-encodes one value for a route string — and, unchanged, for a web path.
 *
 * It keeps the unreserved characters of RFC 3986 and encodes every other byte of the UTF-8 form as
 * `%XX`; never `+` for a space. Both decoders in play read it back correctly: navigation-compose
 * decodes with `Uri.decode` (`NavUriUtils.decode`), which does not know `+` as a space, and a browser
 * reads `%20` in a path and in a query alike.
 */
internal fun encode(value: String): String {
    val unreserved = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    val bytes = value.toByteArray(Charsets.UTF_8)
    val out = StringBuilder(bytes.size)
    for (byte in bytes) {
        val char = (byte.toInt() and 0xff).toChar()
        if (char in unreserved) out.append(char) else {
            out.append('%')
            out.append(HEX[(byte.toInt() and 0xf0) shr 4])
            out.append(HEX[byte.toInt() and 0x0f])
        }
    }
    return out.toString()
}

private const val HEX = "0123456789ABCDEF"

private fun withArgument(pattern: String, name: String, value: String): String =
    pattern.replace("{$name}", encode(value))

/** Adds `?name=value`, or drops the optional clause entirely when there is no value to put in it. */
private fun withQuery(pattern: String, name: String, value: String): String {
    val base = pattern.substringBefore('?')
    return if (value.isEmpty()) base else "$base?$name=${encode(value)}"
}

/** Drops this route string's query section, for a destination that has no query arguments left. */
private fun String.dropQuery(): String = substringBefore('?')
