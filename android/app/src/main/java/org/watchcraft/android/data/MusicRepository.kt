package org.watchcraft.android.data

import org.watchcraft.android.model.Favorites
import org.watchcraft.android.model.ForYou
import org.watchcraft.android.model.Lyrics
import org.watchcraft.android.model.Mix
import org.watchcraft.android.model.MusicHome
import org.watchcraft.android.model.MusicTrack
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.HubApi
import org.watchcraft.android.net.HubPath
import org.watchcraft.android.net.MusicArtistOut
import org.watchcraft.android.net.MusicFavoritesIn
import org.watchcraft.android.net.MusicMixes
import org.watchcraft.android.net.MusicPlayIn
import org.watchcraft.android.net.MusicTracks
import org.watchcraft.android.net.OkOut
import org.watchcraft.android.net.apiCall

/**
 * Background music: the `/api/music` endpoints of `frontend/src/lib/music/api.ts`.
 *
 * Music is the one part of the app that keeps playing while no screen is up, so nothing here caches: a mix
 * changes under the player (the DJ appends, an offline copy finishes), and a stale `Mix` would show a
 * soundtrack the server no longer agrees with. What the screen renders between calls is the view model's
 * business.
 *
 * The four favourites verbs are one endpoint with four bodies; the factories on [MusicFavoritesIn] spell the
 * `kind` values so a screen cannot mistype one.
 */
class MusicRepository(private val api: HubApi) {
    /** `GET /api/music/home`: favourites, mixes, recently played, curators, moods, offline summary. */
    suspend fun home(): ApiResult<MusicHome> = apiCall { api.musicHome() }

    /** `GET /api/music/search?q=`: search YouTube for music. */
    suspend fun search(query: String): ApiResult<MusicTracks> = apiCall { api.musicSearch(query) }

    /** `GET /api/music/artist?name=`: one artist's tracks, and whether they are a favourite. */
    suspend fun artist(name: String): ApiResult<MusicArtistOut> = apiCall { api.musicArtist(name) }

    /** `GET /api/music/radio/{videoId}`: a radio seeded by [videoId]. */
    suspend fun radio(videoId: String): ApiResult<MusicTracks> =
        apiCall { api.musicRadio(HubPath.segment(videoId)) }

    /**
     * `GET /api/music/for-you`: loved and fresh tracks.
     *
     * [refresh] goes out as `?refresh=true` only when it is true — the TS client appends nothing otherwise,
     * and the server reads a missing parameter as "reuse the generated list".
     */
    suspend fun forYou(refresh: Boolean = false): ApiResult<ForYou> =
        apiCall { api.musicForYou(refresh = refresh.takeIf { it }) }

    /** `GET /api/music/favorites`: favourite tracks and artists, plus what was taught away. */
    suspend fun favorites(): ApiResult<Favorites> = apiCall { api.musicFavorites() }

    /** Favourite or unfavourite [track]; the answer is the whole favourites payload. */
    suspend fun favoriteTrack(track: MusicTrack, on: Boolean): ApiResult<Favorites> =
        apiCall { api.musicFavorite(MusicFavoritesIn.track(track, on)) }

    /** Favourite or unfavourite an artist. */
    suspend fun favoriteArtist(name: String, on: Boolean, artistId: String = ""): ApiResult<Favorites> =
        apiCall { api.musicFavorite(MusicFavoritesIn.artist(name, artistId, on)) }

    /** Teach the DJ away from [track]: the mix, radio and For-you picks skip it. */
    suspend fun dislike(track: MusicTrack, on: Boolean): ApiResult<Favorites> =
        apiCall { api.musicFavorite(MusicFavoritesIn.dislike(track, on)) }

    /** Play an artist less, the softer half of [dislike]. */
    suspend fun lessArtist(name: String, on: Boolean, artistId: String = ""): ApiResult<Favorites> =
        apiCall { api.musicFavorite(MusicFavoritesIn.lessArtist(name, artistId, on)) }

    /** `POST /api/music/plays`: report that [videoId] was played, and whether it was skipped. */
    suspend fun play(videoId: String, skipped: Boolean): ApiResult<OkOut> =
        apiCall { api.musicPlay(MusicPlayIn(video_id = videoId, skipped = skipped)) }

    /** `GET /api/music/mixes`: the mixes. Each one's tracks come from [mix]. */
    suspend fun mixes(): ApiResult<MusicMixes> = apiCall { api.musicMixes() }

    /** `GET /api/music/mixes/{id}`: one mix, with its tracks. */
    suspend fun mix(id: Long): ApiResult<Mix> = apiCall { api.musicMix(id) }

    /** `GET /api/music/lyrics/{videoId}`: synced or plain lyrics, parsed from the video's subtitles. */
    suspend fun lyrics(videoId: String): ApiResult<Lyrics> =
        apiCall { api.musicLyrics(HubPath.segment(videoId)) }
}
