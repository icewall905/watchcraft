package org.watchcraft.android.model

import kotlinx.serialization.Serializable

/**
 * An audio or subtitle stream of a Jellyfin item (`jellyfin/api.ts` `Track`).
 *
 * Prefixed from TS `Track` because `Music.kt` carries a track type of its own in this package.
 * `lang` is `null` when Jellyfin does not tag the stream; `forced`, `external`, `text`, `url` and `burned` only
 * come with subtitles.
 */
@Serializable
data class JfTrack(
    val index: Int,
    val label: String,
    val lang: String? = null,
    val default: Boolean,
    val forced: Boolean? = null,
    val external: Boolean? = null,
    val text: Boolean? = null,
    val url: String? = null,
    val burned: Boolean? = null,
)

/** One cast or crew credit of a [JfItem] (`jellyfin/api.ts` `Item['people']` entry). */
@Serializable
data class JfPerson(
    val name: String,
    val role: String,
    val type: String,
    val image: String? = null,
)

/** The primary video stream of a [JfItem] (`jellyfin/api.ts` `Item['video']`). */
@Serializable
data class JfVideoTrack(
    val width: Int? = null,
    val height: Int? = null,
    val codec: String? = null,
    val range: String? = null,
)

/**
 * A film's trailer (`jellyfin/api.ts` `Item['trailer']`).
 *
 * The backend sends either `{ item_id }` (play it through the normal play call) or `{ url, video_id }` (a copy
 * the server downloaded from YouTube). The union is flattened: whichever side is set says which it is.
 */
@Serializable
data class JfTrailer(
    val item_id: String? = null,
    val url: String? = null,
    val video_id: String? = null,
)

/**
 * A Jellyfin library, genre, season, episode or title (`jellyfin/api.ts` `Item`).
 *
 * `type` is Jellyfin's own name (`Movie`, `Series`, `Season`, `Episode`, `CollectionFolder`, …) and stays a
 * String. `position_s` and `progress` are this profile's resume point. `seasons`, `episodes` and `next_up` only
 * come with a single item, `audio`/`subtitles` with anything playable.
 */
@Serializable
data class JfItem(
    val id: String,
    val name: String,
    val type: String,
    val collection_type: String? = null,
    val year: Int? = null,
    val overview: String,
    val runtime_s: Double,
    val official_rating: String? = null,
    val community_rating: Double? = null,
    val genres: List<String>,
    val series_id: String? = null,
    val series_name: String? = null,
    val season_id: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val premiere: String? = null,
    val is_folder: Boolean,
    val child_count: Int? = null,
    val unplayed: Int? = null,
    val played: Boolean,
    val favorite: Boolean,
    val position_s: Double,
    val progress: Double,
    val image: String? = null,
    val thumb: String? = null,
    val backdrop: String? = null,
    val playable: Boolean,
    val people: List<JfPerson>? = null,
    val audio: List<JfTrack>? = null,
    val subtitles: List<JfTrack>? = null,
    val rating_from_series: Boolean? = null,
    val studios: List<String>? = null,
    val countries: List<String>? = null,
    val tagline: String? = null,
    val original_title: String? = null,
    val critic_rating: Double? = null,
    val video: JfVideoTrack? = null,
    val trailer: JfTrailer? = null,
    val seasons: List<JfItem>? = null,
    val episodes: List<JfItem>? = null,
    val next_up: JfItem? = null,
)

/**
 * `GET /jellyfin/items`, `/search` and `/shows/{id}/episodes` (`jellyfin/api.ts`).
 *
 * Only `/items` sends `total`; the other two send the bare `items` list, so `total` defaults to `null`.
 */
@Serializable
data class JfItemList(
    val items: List<JfItem>,
    val total: Long? = null,
)

/** One "latest in this library" shelf of [JfHome] (`jellyfin/api.ts` `Home['latest']` entry). */
@Serializable
data class JfLatest(
    val view: JfItem,
    val items: List<JfItem>,
)

/** `GET /jellyfin/home` (`jellyfin/api.ts` `Home`). */
@Serializable
data class JfHome(
    val resume: List<JfItem>,
    val next_up: List<JfItem>,
    val views: List<JfItem>,
    val latest: List<JfLatest>,
)

/** `GET /jellyfin/status` (`jellyfin/api.ts` `Status`): whether this profile can use Jellyfin. */
@Serializable
data class JfStatus(
    val configured: Boolean,
    val allowed: Boolean,
    val linked: Boolean,
    val user_name: String,
    val is_admin: Boolean,
    val server_name: String,
    val version: String,
)

/** What this device can decode, so Jellyfin direct-plays what it can (`jellyfin/api.ts` `Caps`). */
@Serializable
data class JfCaps(
    val hevc: Boolean,
    val av1: Boolean,
    val vp9: Boolean,
    val ac3: Boolean,
    val surround: Boolean,
    val hdr: Boolean,
    val max_height: Int,
    /** The app's own Media3 player: the server then direct-plays Matroska and in-file subtitles too. */
    val native: Boolean = false,
    /** Transcode to MPEG-TS segments rather than fMP4: the last-resort stream, see `JfCaps.compatible`. */
    val mpegts: Boolean = false,
)

/**
 * The `POST /jellyfin/items/{id}/play` body (`jellyfin/api.ts` `PlayIn`).
 *
 * Every field but [caps] is optional: leaving it out lets the server pick the default stream and position.
 */
@Serializable
data class JfPlayIn(
    val caps: JfCaps,
    val max_bitrate: Int? = null,
    val start_s: Double? = null,
    val audio_index: Int? = null,
    val subtitle_index: Int? = null,
    val force_transcode: Boolean? = null,
)

/**
 * The `POST /jellyfin/items/{id}/play` answer (`jellyfin/api.ts` `Play`).
 *
 * `method` is `DirectPlay`, `DirectStream` or `Transcode`; `kind` is `file` or `hls` and decides which Media3
 * source to build. `session` is what progress reports are keyed by.
 */
@Serializable
data class JfPlay(
    val session: String,
    val method: String,
    val kind: String,
    val url: String,
    val start_s: Double,
    val duration_s: Double,
    val audio: List<JfTrack>,
    val subtitles: List<JfTrack>,
    val audio_index: Int? = null,
    val subtitle_index: Int? = null,
    val transcode_reasons: List<String>,
    /** The source's picture; `framerate` is what the TV's refresh rate is matched to. Older servers omit it. */
    val video: JfVideoFormat? = null,
    val item: JfItem,
    val next: JfItem? = null,
)

/** `JfPlay.video`: the source video stream as Jellyfin describes it. */
@Serializable
data class JfVideoFormat(
    val width: Int? = null,
    val height: Int? = null,
    val codec: String? = null,
    val framerate: Double? = null,
)
