package org.watchcraft.android.data

import org.watchcraft.android.model.JfHome
import org.watchcraft.android.model.JfItem
import org.watchcraft.android.model.JfItemList
import org.watchcraft.android.model.JfPlay
import org.watchcraft.android.model.JfPlayIn
import org.watchcraft.android.model.JfStatus
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.EmptyBody
import org.watchcraft.android.net.HubApi
import org.watchcraft.android.net.HubPath
import org.watchcraft.android.net.JfProgressIn
import org.watchcraft.android.net.JfToggleIn
import org.watchcraft.android.net.OkOut
import org.watchcraft.android.net.TrailerState
import org.watchcraft.android.net.apiCall

/**
 * What a Jellyfin library has: the library shelves, browsable item lists, and one title's playback session.
 *
 * The Jellyfin token never reaches the app — every image and media URL comes back signed and proxied — so this
 * is the same `/api/jellyfin` surface the web app uses and nothing more.
 *
 * Playback is three calls, in this order: [play] decides direct play, HLS or transcode and opens a session,
 * [progress] reports the position on that session's token, and a final [progress] with
 * [JfProgressIn.EVENT_STOPPED] frees the server's transcoder (N-19).
 */
class JellyfinRepository(private val api: HubApi) {
    /** `GET /api/jellyfin/status`: configured, allowed for this profile, linked to a Jellyfin user. */
    suspend fun status(): ApiResult<JfStatus> = apiCall { api.jellyfinStatus() }

    /** `GET /api/jellyfin/views`: the libraries on the Jellyfin server. */
    suspend fun views(): ApiResult<List<JfItem>> = apiCall { api.jellyfinViews() }

    /** `GET /api/jellyfin/home`: resume, next up, libraries and "latest in" shelves. */
    suspend fun home(): ApiResult<JfHome> = apiCall { api.jellyfinHome() }

    /**
     * `GET /api/jellyfin/items`: one page of a library, filtered.
     *
     * [JfItemsQuery] mirrors the one object `jellyfin.items()` takes. Its switches are dropped rather than
     * sent as `false`, exactly like `qs()` in `jellyfin/api.ts`, because the server's defaults are `False`.
     */
    suspend fun items(query: JfItemsQuery = JfItemsQuery()): ApiResult<JfItemList> = apiCall {
        api.jellyfinItems(
            parentId = query.parentId?.takeIf { it.isNotEmpty() },
            types = query.types?.takeIf { it.isNotEmpty() },
            sort = query.sort?.takeIf { it.isNotEmpty() },
            descending = query.descending?.takeIf { it },
            start = query.start,
            limit = query.limit,
            q = query.q?.takeIf { it.isNotEmpty() },
            unplayed = query.unplayed?.takeIf { it },
            favorite = query.favorite?.takeIf { it },
            genre = query.genre?.takeIf { it.isNotEmpty() },
            maxAge = query.maxAge,
        )
    }

    /** `GET /api/jellyfin/items/{id}`: a film, series, season or episode, with its seasons/episodes. */
    suspend fun item(id: String): ApiResult<JfItem> = apiCall { api.jellyfinItem(HubPath.segment(id)) }

    /** `GET /api/jellyfin/shows/{id}/episodes`: a series' episodes, or one season's with [seasonId]. */
    suspend fun episodes(seriesId: String, seasonId: String? = null): ApiResult<JfItemList> =
        apiCall { api.jellyfinEpisodes(HubPath.segment(seriesId), seasonId) }

    /**
     * `POST /api/jellyfin/items/{id}/play`: open a playback session for [id].
     *
     * [body] carries what this device can decode, which is what decides between direct play, a remux and a
     * transcode; [JfPlay.session] is the token every [progress] call is keyed by.
     */
    suspend fun play(id: String, body: JfPlayIn): ApiResult<JfPlay> =
        apiCall { api.jellyfinPlay(HubPath.segment(id), body) }

    /**
     * `POST /api/jellyfin/progress`: report [positionS] on [session].
     *
     * [event] is [JfProgressIn.EVENT_PROGRESS] for the repeating heartbeat and [JfProgressIn.EVENT_STOPPED]
     * once, when playback ends.
     */
    suspend fun progress(
        session: String,
        positionS: Double,
        paused: Boolean,
        event: String = JfProgressIn.EVENT_PROGRESS,
    ): ApiResult<OkOut> = apiCall {
        api.jellyfinProgress(JfProgressIn(session = session, position_s = positionS, paused = paused, event = event))
    }

    /** `POST /api/jellyfin/items/{id}/played`: mark [id] watched ([on] true) or unwatched. */
    suspend fun played(id: String, on: Boolean): ApiResult<OkOut> =
        apiCall { api.jellyfinPlayed(HubPath.segment(id), JfToggleIn(on)) }

    /** `POST /api/jellyfin/items/{id}/favorite`: mark [id] a favourite, or unmark it. */
    suspend fun favorite(id: String, on: Boolean): ApiResult<OkOut> =
        apiCall { api.jellyfinFavorite(HubPath.segment(id), JfToggleIn(on)) }

    /** `GET /api/jellyfin/search?q=`: search the Jellyfin server for [query]. */
    suspend fun search(query: String): ApiResult<JfItemList> = apiCall { api.jellyfinSearch(query) }

    /**
     * `GET /api/jellyfin/trailer/{videoId}`: has the film's YouTube trailer been downloaded yet.
     *
     * The server queues a download when the item page opens; `status` goes `queued` → `downloading` → `ready`
     * and [TrailerState.url] is the copy to play once it is ready.
     */
    suspend fun trailer(videoId: String): ApiResult<TrailerState> =
        apiCall { api.jellyfinTrailer(HubPath.segment(videoId)) }

    /** `POST /api/jellyfin/trailer/{videoId}`: ask for the trailer again after a failure. */
    suspend fun retryTrailer(videoId: String): ApiResult<TrailerState> =
        apiCall { api.jellyfinTrailerFetch(HubPath.segment(videoId), EmptyBody()) }
}

/**
 * The filters `jellyfin.items()` takes in `frontend/src/lib/jellyfin/api.ts`, in the same order and with the
 * same names.
 *
 * The arrays are not here on purpose: the endpoint takes `types` and `genre` as comma-joined strings, which
 * the caller builds (`types = "Movie,Series"`), so nothing has to be guessed about how a list is joined.
 */
data class JfItemsQuery(
    /** The library (or folder) to list. */
    val parentId: String? = null,
    /** Jellyfin item types, comma-joined: `Movie`, `Series`, `Episode`, `Video`, `MusicVideo`. */
    val types: String? = null,
    /** Sort field; the server falls back to `SortName` for one it does not know. */
    val sort: String? = null,
    /** Newest first. `false` and `null` both mean the server's ascending default, so neither is sent. */
    val descending: Boolean? = null,
    /** Offset into the list, for paging. */
    val start: Int? = null,
    /** Page size; the server clamps it to 200. */
    val limit: Int? = null,
    /** Search term inside the library. */
    val q: String? = null,
    /** Only titles this profile has not watched. */
    val unplayed: Boolean? = null,
    /** Only this profile's favourites. */
    val favorite: Boolean? = null,
    /** One genre, as Jellyfin spells it. */
    val genre: String? = null,
    /** Only titles whose official rating is at most this many years old, for a child profile. */
    val maxAge: Int? = null,
)
