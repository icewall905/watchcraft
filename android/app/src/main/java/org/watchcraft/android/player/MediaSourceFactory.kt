package org.watchcraft.android.player

import okhttp3.HttpUrl
import org.watchcraft.android.app.DeviceClass
import org.watchcraft.android.net.HubPath

/**
 * Where one video can be played from, as data: no `MediaSource`, no `Context`, no player.
 *
 * Splitting the decision from Media3's types is what makes the choice testable on the JVM — a `DataSpec`
 * or a `MediaItem` cannot be built without `android.net.Uri`, and `Uri` is a stub in a unit test. The
 * adapter that turns a [PlaybackSource] into something ExoPlayer can play lives in `MediaSources.kt`.
 *
 * All three are the Hub's own URLs, not CDN addresses: the manifest names `/api/proxy/{token}` segment
 * URLs, and `/file` is the server handing back the copy it downloaded. That is why every one of them is
 * resolved against the saved server and carries no absolute host of its own.
 */
sealed interface PlaybackSource {
    /** The video this source plays, so a source can name its own successor without the caller's help. */
    val videoId: String

    /** The URL ExoPlayer opens. */
    val url: HttpUrl

    /** `GET /api/video/{id}/file`: the finished offline copy the server keeps on its disk. */
    data class Offline(override val videoId: String, override val url: HttpUrl) : PlaybackSource

    /** `GET /api/video/{id}/manifest.mpd?max_height=`: the adaptive DASH ladder. */
    data class Dash(
        override val videoId: String,
        override val url: HttpUrl,
        val maxHeight: Int,
    ) : PlaybackSource

    /** `GET /api/video/{id}/fallback`: one progressive stream, 302'd to a signed `/api/proxy/` URL. */
    data class Progressive(override val videoId: String, override val url: HttpUrl) : PlaybackSource
}

/**
 * Picks what to play, in the order the web player tries: the offline copy, then the DASH manifest, then the
 * single progressive stream — and says which playback failures are worth stepping down the ladder.
 *
 * Every answer is a pure function of the inputs [first] and [after] are given — offline availability,
 * [deviceClass] and the [settings] provider — so the whole ladder is unit-tested without an ExoPlayer.
 * [PlayerController] is the only caller that acts on the answer.
 *
 * @param baseUrl the saved server as `HubHttpClient.baseUrl` normalises it: no path, no query, trailing
 *   slash. Building URLs from it rather than from a string keeps ids escaped the way the rest of the app
 *   escapes them ([HubPath.segment] is `encodeURIComponent`) and reuses the profile-carrying base.
 * @param settings read on every call, not captured once: a viewer who lowers the ceiling in Settings gets
 *   the new number on the next video, and a test can change its answer between two calls.
 */
class MediaSourceFactory(
    private val baseUrl: HttpUrl,
    private val deviceClass: DeviceClass,
    private val settings: () -> PlayerSettings = { PlayerSettings() },
) {
    /** The `max_height` the next manifest is requested with. */
    fun maxHeight(): Int = settings().maxHeightFor(deviceClass)

    /**
     * The first source to try for [videoId].
     *
     * [offline] is "a finished copy exists for this video" — the caller knows it from
     * `VideoDetail.download.status == "done"` or `Video.offline == true`. A downloaded copy is never
     * re-fetched over the network when it is right there: the web player probes `/file` with a one-byte
     * range first and here the caller has already answered that question, because the detail payload the
     * resume position comes from carries it.
     */
    fun first(videoId: String, offline: Boolean): PlaybackSource =
        if (offline) PlaybackSource.Offline(videoId, url(videoId, FILE)) else dash(videoId)

    /** The DASH ladder at this device's ceiling. */
    fun dash(videoId: String): PlaybackSource {
        val height = maxHeight()
        // The server applies its own `prefs.get("max_height") or 1080` when the parameter is missing; it is
        // sent explicitly so this device's choice wins over the household's and cannot be silently ignored.
        val manifest = url(videoId, "manifest.mpd", "max_height" to height.toString())
        return PlaybackSource.Dash(videoId, manifest, height)
    }

    /** The one progressive stream, whatever the ceiling: it is the last thing to try, not a downgrade. */
    fun progressive(videoId: String): PlaybackSource =
        PlaybackSource.Progressive(videoId, url(videoId, FALLBACK))

    /**
     * The next source to try after [failed], or `null` when nothing is left.
     *
     * The ladder is exactly the web player's: an offline copy that will not play falls through to DASH
     * (a broken download must not cost the viewer the video), DASH falls through to the progressive stream
     * (a manifest the server cannot build, or streams googlevideo refuses), and progressive is the end.
     * A source never falls back to itself, so a failing server cannot be hammered in a loop.
     */
    fun after(failed: PlaybackSource): PlaybackSource? = when (failed) {
        is PlaybackSource.Offline -> dash(failed.videoId)
        is PlaybackSource.Dash -> progressive(failed.videoId)
        is PlaybackSource.Progressive -> null
    }

    /** Whether [errorCode] — a `PlaybackException.errorCode` — is a reason to step down the ladder. */
    fun shouldFallBack(errorCode: Int): Boolean = isFallbackErrorCode(errorCode)

    /**
     * The one URL shape every source shares. The id goes in through [HubPath.segment] and
     * `addEncodedPathSegment`, so it is escaped exactly once, the same way Retrofit sends it.
     */
    private fun url(videoId: String, tail: String, vararg query: Pair<String, String>): HttpUrl {
        val builder = baseUrl.newBuilder()
            .addPathSegments(API_PREFIX)
            .addEncodedPathSegment(HubPath.segment(videoId))
            .addPathSegments(tail)
        for ((name, value) in query) builder.addQueryParameter(name, value)
        return builder.build()
    }

    companion object {
        private const val API_PREFIX = "api/video"
        private const val FILE = "file"
        private const val FALLBACK = "fallback"

        /**
         * IO and parsing failures, the two families the ticket names.
         *
         * Both mean "this URL did not produce playable media": `2000..2008` is
         * `ERROR_CODE_IO_UNSPECIFIED` through `ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE` (no answer, a
         * refusal, an HTML error page where a manifest should be), and `3001..3004` is
         * `ERROR_CODE_PARSING_CONTAINER_MALFORMED` through `ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED` (the
         * MPD built from stream URLs that have already expired, which is the failure the TV actually hits).
         *
         * A decoder failure (`4001..4006`) is deliberately not here: the stream arrived and the device
         * choked on it, so dropping to a single progressive rendition is not obviously the right answer and
         * the web player handles it differently (retry pinned to one quality). Nothing in this ticket
         * pretends to fix that; N-16 owns the visible error.
         */
        private val IO_CODES = 2000..2008
        private val PARSING_CODES = 3001..3004

        /** Whether a playback failure with [errorCode] justifies another source. */
        fun isFallbackErrorCode(errorCode: Int): Boolean = errorCode in IO_CODES || errorCode in PARSING_CODES
    }
}
