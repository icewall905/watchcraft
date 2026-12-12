package org.watchcraft.android.ui.common

import org.watchcraft.android.net.HubPath

/**
 * How large a thumbnail to ask the Hub for: `api.thumb(id, quality)` in `frontend/src/lib/api.ts`.
 *
 * The Hub resizes server-side, so the quality is a *request*, not a promise — `hq` is what every web card
 * asks for, `mq` is the cheap one for a dense list, and `maxres` is the hero's.
 */
enum class HubThumbQuality(val query: String) {
    HQ("hq"),
    MQ("mq"),
    MAXRES("maxres"),
}

/**
 * Thumbnail URLs, built exactly as `api.thumb` builds them:
 * `/api/thumb/{encodeURIComponent(id)}?q={quality}` plus `&dearrow=1` when this profile prefers DeArrow's
 * replacement stills.
 *
 * Two layers on purpose. [path] is the endpoint, which is all a card needs when the server is already part of
 * the string; [url] and [resolve] put a saved server in front of it, because Coil — unlike a browser — has no
 * base URL to resolve a relative path against. A card therefore receives a *finished* URL in its model and
 * never guesses: [VideoCardModel.thumbnailUrl] is what Coil is handed.
 *
 * Nothing here is composable or Android-specific, so the escaping is unit-tested on the JVM against
 * `HubPath.segment`.
 */
object HubThumb {

    /** `api.thumb(id, quality)`: the endpoint, relative to the Hub's origin. */
    fun path(
        videoId: String,
        quality: HubThumbQuality = HubThumbQuality.HQ,
        dearrow: Boolean = false,
    ): String = buildString(32) {
        append("/api/thumb/")
        append(HubPath.segment(videoId))
        append("?q=")
        append(quality.query)
        if (dearrow) append("&dearrow=1")
    }

    /** [path] with [baseUrl] in front, where `baseUrl` is the saved server (`https://hub.example`, no path). */
    fun url(
        baseUrl: String,
        videoId: String,
        quality: HubThumbQuality = HubThumbQuality.HQ,
        dearrow: Boolean = false,
    ): String = join(baseUrl, path(videoId, quality, dearrow))

    /**
     * Puts [baseUrl] in front of a path a DTO carried (`Video.thumbnail`,
     * `/api/thumb/dQw4w9WgXcQ?q=hq`), or passes an already absolute URL straight through — a Hub behind a
     * CDN may hand out absolute thumbnail URLs and re-prefixing those would break them.
     *
     * `null` and blank stay `null`, so a video with no thumbnail ends up as the card's gradient instead of a
     * request for the origin itself.
     */
    fun resolve(baseUrl: String, path: String?): String? {
        if (path.isNullOrBlank()) return null
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        return join(baseUrl, path)
    }

    private fun join(baseUrl: String, path: String): String {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return path
        return if (path.startsWith("/")) base + path else "$base/$path"
    }
}
