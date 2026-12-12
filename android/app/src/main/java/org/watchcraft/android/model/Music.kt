package org.watchcraft.android.model

import kotlinx.serialization.Serializable

/**
 * A music video (`music/api.ts` `Track`).
 *
 * Renamed from TS `Track` because `Jellyfin.kt` carries a track type of its own in this package.
 * `fav`, `fav_artist`, `disliked` and `less_artist` are this profile's marks, `reason` is why a mix queued it
 * and `dj_line` is a client-only line the DJ wrote for it.
 */
@Serializable
data class MusicTrack(
    val video_id: String,
    val title: String,
    val artist: String,
    val artist_id: String,
    val views: Long,
    val duration_s: Double,
    val thumbnail: String,
    val fav: Boolean? = null,
    val fav_artist: Boolean? = null,
    val reason: String? = null,
    val disliked: Boolean? = null,
    val less_artist: Boolean? = null,
    val offline: Boolean? = null,
    val dj_line: String? = null,
)

/** A favourite artist (`music/api.ts` `FavArtist`). */
@Serializable
data class FavArtist(
    val name: String,
    val artist_id: String,
    val key: String,
)

/** `GET /music/favorites` (`music/api.ts` `Favorites`). */
@Serializable
data class Favorites(
    val tracks: List<MusicTrack>,
    val artists: List<FavArtist>,
    val disliked: List<String>? = null,
    val less: List<FavArtist>? = null,
)

/** A DJ persona (`music/api.ts` `Curator`). */
@Serializable
data class Curator(
    val key: String,
    val name: String,
    val emoji: String,
    val color: String,
    val taste: String,
)

/** A mood preset (`music/api.ts` `Mood`); `key` is `mellow`, `spooky`, `romantic` or `zen`. */
@Serializable
data class Mood(
    val key: String,
    val name: String,
    val emoji: String,
    val description: String,
)

/**
 * How much of a mood mix is stored on the server (`music/api.ts` `Mix['offline']`).
 *
 * `state` is `ready`, `partial` or `preparing`.
 */
@Serializable
data class MixOffline(
    val saved: Int,
    val total: Int,
    val failed: Int,
    val blocked: Int? = null,
    val state: String,
)

/**
 * A mix (`music/api.ts` `Mix`).
 *
 * `kind` is `seed`, `curator`, `manual` or `mood`; `status` is `building`, `ready` or `error`.
 * `created_at`, `refreshed_at` and `last_played_at` are unix timestamps in seconds. `tracks` only comes with a
 * single mix, `offline` only with a mood mix.
 */
@Serializable
data class Mix(
    val id: Long,
    val name: String,
    val kind: String,
    val emoji: String,
    val description: String,
    val curator: String,
    val curator_name: String,
    val color: String,
    val blurb: String,
    val seed_video_id: String,
    val status: String,
    val offline: MixOffline? = null,
    val error: String,
    val count: Int,
    val created_at: Double,
    val refreshed_at: Double,
    val last_played_at: Double,
    val covers: List<String>,
    val tracks: List<MusicTrack>? = null,
)

/** How much of the wanted library is offline (`music/api.ts` `OfflineSummary`). */
@Serializable
data class OfflineSummary(
    val wanted: Int,
    val saved: Int,
    val pending: Int,
)

/** `GET /music/home` (`music/api.ts` `MusicHome`). `ai` says whether the DJ is configured. */
@Serializable
data class MusicHome(
    val favorites: Favorites,
    val mixes: List<Mix>,
    val recent: List<MusicTrack>,
    val recent_mixes: List<Mix>,
    val ai: Boolean,
    val curators: List<Curator>,
    val moods: List<Mood>? = null,
    val offline: OfflineSummary,
)

/** `GET /music/for-you` (`music/api.ts` `ForYou`). `generated_at` is a unix timestamp in seconds. */
@Serializable
data class ForYou(
    val loved: List<MusicTrack>,
    val fresh: List<MusicTrack>,
    val generated_at: Double,
)

/** One word of a line, timestamped for karaoke highlighting (`music/api.ts` `LyricLine['words']`). */
@Serializable
data class LyricWord(
    val t: Double,
    val text: String,
)

/** One lyric line (`music/api.ts` `LyricLine`). `end` and `words` only come with synced lyrics. */
@Serializable
data class LyricLine(
    val t: Double,
    val end: Double? = null,
    val text: String,
    val words: List<LyricWord>? = null,
)

/** The speech-to-text transcript behind unsynced lyrics (`music/api.ts` `Transcript`). */
@Serializable
data class Transcript(
    val status: String,
    val progress: Double,
    val enabled: Boolean,
    val lines: List<LyricLine>,
)

/**
 * `GET /music/lyrics/{video_id}` (`music/api.ts` `Lyrics`).
 *
 * `status` is `found`, `missing` or `error`; `source` names the provider; `synced` says whether [LyricLine.end]
 * is usable. `offset_ms` is the user's nudge, `rate` the sync speed, `duration` the video length in seconds.
 */
@Serializable
data class Lyrics(
    val video_id: String,
    val status: String,
    val source: String,
    val synced: Boolean,
    val lines: List<LyricLine>,
    val plain: String,
    val offset_ms: Double,
    val rate: Double,
    val offset_source: String,
    val duration: Double,
    val transcript: Transcript? = null,
)
