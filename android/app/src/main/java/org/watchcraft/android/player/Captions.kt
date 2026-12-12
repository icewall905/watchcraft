package org.watchcraft.android.player

import okhttp3.HttpUrl
import org.watchcraft.android.model.CaptionTrack

/**
 * Which side-loaded caption track to turn on, and where its VTT is.
 *
 * `GET /api/video/{id}/captions` answers with root-relative URLs (`/api/video/{id}/captions/{key}.vtt`,
 * `bt/api/video.py:228`) and the web player picks a default track the way [preferred] does. Both parts are
 * here, not in the Media3 adapter, because neither needs Android: an `HttpUrl` is a plain value, so a test
 * resolves a caption URL and asserts the track choice without a player.
 */
object Captions {
    /**
     * The track to turn on for [language] — a BCP-47 prefix, `player.captions_lang` in the settings.
     *
     * A manual track wins over a machine-transcribed one for the same language: the auto track of a video
     * is often a punctuation-free guess, and the web player searches `!t.auto` first for that reason. A
     * prefix match follows ("en" finds "en-GB"). `null` — captions off, the default — selects nothing.
     */
    fun preferred(tracks: List<CaptionTrack>, language: String?): CaptionTrack? {
        val prefix = language?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return tracks.firstOrNull { it.lang.equals(prefix, ignoreCase = true) && !it.auto }
            ?: tracks.firstOrNull { it.lang.startsWith(prefix, ignoreCase = true) }
    }

    /** [track]'s URL against the saved server; `null` when the track carries nothing usable. */
    fun url(baseUrl: HttpUrl, track: CaptionTrack): HttpUrl? {
        val raw = track.url.trim()
        if (raw.isEmpty()) return null
        // `resolve` takes the server-absolute paths the endpoint sends and an absolute URL unchanged, so a
        // future CDN-backed track needs no code change here.
        return baseUrl.resolve(raw)
    }

    /** Every track of [tracks] that resolves to a URL, in the order the server sent them. */
    fun playable(baseUrl: HttpUrl, tracks: List<CaptionTrack>): List<Pair<CaptionTrack, HttpUrl>> =
        tracks.mapNotNull { track -> url(baseUrl, track)?.let { track to it } }
}
