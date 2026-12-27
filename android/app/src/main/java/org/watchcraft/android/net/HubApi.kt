package org.watchcraft.android.net

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import org.watchcraft.android.model.Account
import org.watchcraft.android.model.AuthStatus
import org.watchcraft.android.model.Candidate
import org.watchcraft.android.model.CaptionTrack
import org.watchcraft.android.model.Category
import org.watchcraft.android.model.ChannelInfo
import org.watchcraft.android.model.DeviceStart
import org.watchcraft.android.model.Favorites
import org.watchcraft.android.model.ForYou
import org.watchcraft.android.model.HistoryEntry
import org.watchcraft.android.model.HistoryIn
import org.watchcraft.android.model.HomeItem
import org.watchcraft.android.model.HomeRow
import org.watchcraft.android.model.HubJson
import org.watchcraft.android.model.JfHome
import org.watchcraft.android.model.JfItem
import org.watchcraft.android.model.JfItemList
import org.watchcraft.android.model.JfPlay
import org.watchcraft.android.model.JfPlayIn
import org.watchcraft.android.model.JfStatus
import org.watchcraft.android.model.Lyrics
import org.watchcraft.android.model.Mix
import org.watchcraft.android.model.MusicHome
import org.watchcraft.android.model.MusicTrack
import org.watchcraft.android.model.Profile
import org.watchcraft.android.model.SbSegment
import org.watchcraft.android.model.Video
import org.watchcraft.android.model.VideoDetail
import org.watchcraft.android.model.VideoRef
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * The Hub's HTTP surface as Retrofit sees it: one `suspend` function per endpoint the native screens call.
 *
 * It is a transcription, not a design: every path, query name, casing and body here is the one
 * `frontend/src/lib/api.ts`, `frontend/src/lib/music/api.ts` and `frontend/src/lib/jellyfin/api.ts` send,
 * because the server already speaks that contract and a native screen has to be interchangeable with the
 * web one.
 *
 * Two conventions to read the signatures with:
 *
 * - **`api/` prefix.** The FastAPI routers are mounted under `/api` on the server even where the module
 *   carries a bare prefix (`music/api.py` serves `/api/music`, `jellyfin/api.py` `/api/jellyfin`), and
 *   `request()` in `api.ts` prepends `/api` to every path it is given. Paths here are what goes on the wire
 *   from the server root, which is the base URL [HubHttpClient] hands Retrofit.
 * - **Path ids are `encoded = true`.** A caller passes an opaque id already run through
 *   [HubPath.segment], which is `encodeURIComponent` — so a `@handle` channel ref goes out as `%40handle`,
 *   exactly like the TS client. Numeric ids are plain [Path]s; a `Long` cannot need escaping.
 *
 * Query values are typed [Query] parameters, so OkHttp escapes them itself and a `null` drops the parameter
 * the way the TS `q()` helper drops `undefined`/`''`. OkHttp escapes a query value character for character as
 * `URLSearchParams` does — `,` is `%2C`, `:` is `%3A`, `&` is `%26` — with one exception: a space is `%20`
 * where `URLSearchParams` writes `+`. Both decode to the same value, so the names, casing, order and values
 * that reach the server are the web client's.
 *
 * Nothing here decides what an error means — that is [apiCall]'s job, in the repositories.
 */
interface HubApi {
    // ---- health ------------------------------------------------------------------------------------

    /** `GET /api/health`: the server answers at all, which is what the setup screen checks. */
    @GET("api/health")
    suspend fun health(): Health

    // ---- auth --------------------------------------------------------------------------------------

    /** `GET /api/auth/status`: open mode or accounts mode, and which account is active. */
    @GET("api/auth/status")
    suspend fun authStatus(): AuthStatus

    /** `POST /api/auth/login`: username and password, phone sign-in. */
    @POST("api/auth/login")
    suspend fun login(@Body body: LoginIn): LoginOk

    /** `POST /api/auth/switch`: act as another account this device already holds a cookie for. */
    @POST("api/auth/switch")
    suspend fun switchAccount(@Body body: SwitchIn): SwitchOk

    /** `POST /api/auth/logout`: drop one session, or every session of the account with `all`. */
    @POST("api/auth/logout")
    suspend fun logout(@Body body: LogoutIn): AuthStatus

    /** `POST /api/auth/device/start`: the code and `link` the TV shows. */
    @POST("api/auth/device/start")
    suspend fun deviceStart(@Body body: DeviceStartIn): DeviceStart

    /** `POST /api/auth/device/poll`: `pending` until the phone approves the code. */
    @POST("api/auth/device/poll")
    suspend fun devicePoll(@Body body: DevicePollIn): DevicePollOut

    // ---- profiles ----------------------------------------------------------------------------------

    /** `GET /api/profiles`: the household's profiles this account can pick. */
    @GET("api/profiles")
    suspend fun profiles(): List<Profile>

    /** `POST /api/profiles/{id}/unlock`: a PIN-required profile, unlocked for this session. */
    @POST("api/profiles/{id}/unlock")
    suspend fun unlock(@Path("id") id: Long, @Body body: UnlockIn): OkOut

    // ---- feed --------------------------------------------------------------------------------------

    /** `GET /api/feed/home?per_row=`: continue-watching, one row per list, subscriptions. */
    @GET("api/feed/home")
    suspend fun home(@Query("per_row") perRow: Int): List<HomeRow>

    /** `GET /api/feed/latest`: the newest additions across all playlists, newest first. */
    @GET("api/feed/latest")
    suspend fun latest(): List<HomeItem>

    /**
     * `GET /api/feed/category/{id}?status=&offset=&limit=&include_watched=&after=`.
     *
     * [profileId] freezes the profile for this call, the way `api.categoryFeed(..., profileId)` sets the
     * header itself: the request's own header wins over the one [HubHeadersInterceptor] would stamp.
     */
    @GET("api/feed/category/{id}")
    suspend fun categoryFeed(
        @Path("id") id: Long,
        @Query("status") status: String,
        @Query("offset") offset: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("include_watched") includeWatched: Boolean? = null,
        @Query("after") after: String? = null,
        @Header("X-Profile-Id") profileId: Long? = null,
    ): List<Candidate>

    /**
     * `POST /api/candidates`: add one video to a playlist by hand (`addCandidate` in `api.ts:243`).
     *
     * The worker enriches and judges the video like any other, but a manual add is always accepted — this is
     * "Save to playlist" on the watch screen, not a way to offer something to the curator. The answer is
     * `{"ok": true}` and nothing else.
     */
    @POST("api/candidates")
    suspend fun addCandidate(@Body body: CandidateIn): OkOut

    /** `GET /api/categories`: this profile's lists, in display order. */
    @GET("api/categories")
    suspend fun categories(): List<Category>

    /** `GET /api/categories/{id}`: one list, for the category screen's header. */
    @GET("api/categories/{id}")
    suspend fun category(@Path("id") id: Long): Category

    /** `GET /api/channel/{ref}`: a channel by id or `@handle`, with its latest videos. */
    @GET("api/channel/{ref}")
    suspend fun channel(@Path("ref", encoded = true) ref: String): ChannelPayload

    /** `GET /api/shorts/feeds`: the shorts feeds, with how many clips each can serve. */
    @GET("api/shorts/feeds")
    suspend fun shortsFeeds(): List<ShortsFeed>

    /** `GET /api/shorts?limit=&offset=&category_id=&exclude_ids=`: one page of local clips. */
    @GET("api/shorts")
    suspend fun shorts(
        @Query("limit") limit: Int? = null,
        @Query("offset") offset: Int? = null,
        @Query("category_id") categoryId: Long? = null,
        @Query("exclude_ids") excludeIds: String? = null,
    ): ShortsPage

    // ---- search, video, feedback --------------------------------------------------------------------

    /** `GET /api/search?q=&n=`: YouTube search, [n] results. */
    @GET("api/search")
    suspend fun search(@Query("q") q: String, @Query("n") n: Int): List<Video>

    /** `GET /api/video/{id}`: the watch screen's payload (card, channel, history, download). */
    @GET("api/video/{id}")
    suspend fun video(@Path("id", encoded = true) id: String): VideoDetail

    /** `GET /api/video/{id}/captions`: side-loadable caption tracks. */
    @GET("api/video/{id}/captions")
    suspend fun captions(@Path("id", encoded = true) id: String): List<CaptionTrack>

    /** `GET /api/video/{id}/sponsorblock`: segments to skip, mute or show a marker for. */
    @GET("api/video/{id}/sponsorblock")
    suspend fun sponsorblock(@Path("id", encoded = true) id: String): List<SbSegment>

    /** `POST /api/feedback`: a rating on a card, with optional chips and a note. */
    @POST("api/feedback")
    suspend fun feedback(@Body body: FeedbackIn): Feedback

    // ---- history ------------------------------------------------------------------------------------

    /** `GET /api/history?limit=`: this profile's watch history, newest first. */
    @GET("api/history")
    suspend fun history(@Query("limit") limit: Int): List<HistoryEntry>

    /** `POST /api/history`: save progress (the player's heartbeat). */
    @POST("api/history")
    suspend fun saveHistory(@Body body: HistoryIn): HistorySaved

    /** `POST /api/history/seen`: never suggest this video again. Idempotent, so it can be retried. */
    @POST("api/history/seen")
    suspend fun markSeen(@Body body: HistorySeenIn): HistorySeenOut

    /** `POST /api/history/{id}/restart`: forget the saved position, keeping `updated_at` as a guard. */
    @POST("api/history/{id}/restart")
    suspend fun restartHistory(@Path("id", encoded = true) id: String, @Body body: HistoryRestartIn): HistoryRestartOut

    // ---- music --------------------------------------------------------------------------------------

    /** `GET /api/music/home`: favourites, mixes, recently played, curators, moods. */
    @GET("api/music/home")
    suspend fun musicHome(): MusicHome

    /** `GET /api/music/search?q=`: YouTube music search. */
    @GET("api/music/search")
    suspend fun musicSearch(@Query("q") q: String): MusicTracks

    /** `GET /api/music/artist?name=`: one artist's tracks. */
    @GET("api/music/artist")
    suspend fun musicArtist(@Query("name") name: String): MusicArtistOut

    /** `GET /api/music/radio/{videoId}`: a radio seeded by one track. */
    @GET("api/music/radio/{id}")
    suspend fun musicRadio(@Path("id", encoded = true) videoId: String): MusicTracks

    /** `GET /api/music/for-you?refresh=`: loved and fresh tracks, `refresh` only when true. */
    @GET("api/music/for-you")
    suspend fun musicForYou(@Query("refresh") refresh: Boolean? = null): ForYou

    /** `GET /api/music/favorites`: favourite tracks and artists, plus what was taught away. */
    @GET("api/music/favorites")
    suspend fun musicFavorites(): Favorites

    /** `POST /api/music/favorites`: mark a track or artist, or teach the DJ away from one. */
    @POST("api/music/favorites")
    suspend fun musicFavorite(@Body body: MusicFavoritesIn): Favorites

    /** `POST /api/music/plays`: report a play so the DJ learns what was actually listened to. */
    @POST("api/music/plays")
    suspend fun musicPlay(@Body body: MusicPlayIn): OkOut

    /** `GET /api/music/mixes`: the mixes, each with its tracks only on its own request. */
    @GET("api/music/mixes")
    suspend fun musicMixes(): MusicMixes

    /** `GET /api/music/mixes/{id}`: one mix, with its tracks. */
    @GET("api/music/mixes/{id}")
    suspend fun musicMix(@Path("id") id: Long): Mix

    /** `GET /api/music/lyrics/{videoId}`: synced or plain lyrics, and the transcript behind them. */
    @GET("api/music/lyrics/{id}")
    suspend fun musicLyrics(@Path("id", encoded = true) videoId: String): Lyrics

    // ---- Jellyfin ------------------------------------------------------------------------------------

    /** `GET /api/jellyfin/status`: configured, allowed for this profile, linked. */
    @GET("api/jellyfin/status")
    suspend fun jellyfinStatus(): JfStatus

    /** `GET /api/jellyfin/views`: the libraries on the Jellyfin server. */
    @GET("api/jellyfin/views")
    suspend fun jellyfinViews(): List<JfItem>

    /** `GET /api/jellyfin/home`: resume, next up, libraries and "latest in" shelves. */
    @GET("api/jellyfin/home")
    suspend fun jellyfinHome(): JfHome

    /**
     * `GET /api/jellyfin/items?parent_id=&types=&sort=&descending=&start=&limit=&q=&unplayed=&favorite=&genre=&max_age=`.
     *
     * A `false` switch is sent as no parameter at all: `qs()` in `jellyfin/api.ts` drops `false`, and the
     * server's defaults are `False` too, so dropping them changes nothing on the wire but keeps the URL the
     * same as the web app's.
     */
    @GET("api/jellyfin/items")
    suspend fun jellyfinItems(
        @Query("parent_id") parentId: String? = null,
        @Query("types") types: String? = null,
        @Query("sort") sort: String? = null,
        @Query("descending") descending: Boolean? = null,
        @Query("start") start: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("q") q: String? = null,
        @Query("unplayed") unplayed: Boolean? = null,
        @Query("favorite") favorite: Boolean? = null,
        @Query("genre") genre: String? = null,
        @Query("max_age") maxAge: Int? = null,
    ): JfItemList

    /** `GET /api/jellyfin/items/{id}`: a film, series, season or episode with its seasons/episodes. */
    @GET("api/jellyfin/items/{id}")
    suspend fun jellyfinItem(@Path("id", encoded = true) id: String): JfItem

    /** `GET /api/jellyfin/shows/{id}/episodes?season_id=`: a series' episodes, or one season's. */
    @GET("api/jellyfin/shows/{id}/episodes")
    suspend fun jellyfinEpisodes(
        @Path("id", encoded = true) seriesId: String,
        @Query("season_id") seasonId: String? = null,
    ): JfItemList

    /** `POST /api/jellyfin/items/{id}/play`: decide direct play/HLS/transcode and open a session. */
    @POST("api/jellyfin/items/{id}/play")
    suspend fun jellyfinPlay(@Path("id", encoded = true) id: String, @Body body: JfPlayIn): JfPlay

    /** `POST /api/jellyfin/progress`: the player's heartbeat for the session it was given. */
    @POST("api/jellyfin/progress")
    suspend fun jellyfinProgress(@Body body: JfProgressIn): OkOut

    /** `POST /api/jellyfin/items/{id}/played`: mark watched or unwatched. */
    @POST("api/jellyfin/items/{id}/played")
    suspend fun jellyfinPlayed(@Path("id", encoded = true) id: String, @Body body: JfToggleIn): OkOut

    /** `POST /api/jellyfin/items/{id}/favorite`: mark or unmark a favourite. */
    @POST("api/jellyfin/items/{id}/favorite")
    suspend fun jellyfinFavorite(@Path("id", encoded = true) id: String, @Body body: JfToggleIn): OkOut

    /** `GET /api/jellyfin/search?q=`: search the Jellyfin server. */
    @GET("api/jellyfin/search")
    suspend fun jellyfinSearch(@Query("q") q: String): JfItemList

    /** `GET /api/jellyfin/trailer/{videoId}`: whether a film's YouTube trailer is on disk yet. */
    @GET("api/jellyfin/trailer/{id}")
    suspend fun jellyfinTrailer(@Path("id", encoded = true) videoId: String): TrailerState

    /** `POST /api/jellyfin/trailer/{videoId}`: fetch the trailer again after a failure. */
    @POST("api/jellyfin/trailer/{id}")
    suspend fun jellyfinTrailerFetch(@Path("id", encoded = true) videoId: String, @Body body: EmptyBody): TrailerState

    companion object {
        /**
         * The app's [HubApi]: Retrofit over the one shared client, decoding (and encoding request bodies)
         * with [HubJson].
         *
         * Cookies, the User-Agent and the two identity headers come from the client itself, so every call
         * made here is the same signed-in request the WebView would make.
         */
        fun create(http: HubHttpClient): HubApi = Retrofit.Builder()
            .baseUrl(http.baseUrl)
            .client(http.client)
            .addConverterFactory(HubJson.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(HubApi::class.java)

        /** [create] for a container that only holds a config: builds the stack, then the API on it. */
        fun create(config: HubHttpConfig): HubApi = create(HubHttpClient.create(config))
    }
}

/**
 * `encodeURIComponent`, for an opaque id that goes into a path segment.
 *
 * Retrofit's own `@Path` encoding is applied to a decoded value, which cannot express "this id is already
 * escaped", so the id-bearing segments in [HubApi] are `encoded = true` and the id arrives here first. The
 * two encoders differ only where the TS client's does: everything outside `A-Za-z0-9-_.!~*'()` is escaped
 * from its UTF-8 bytes, so `@handle` becomes `%40handle` and `a/b` becomes `a%2Fb` — the same bytes the web
 * app puts on the wire.
 */
object HubPath {
    /** [value] as one path segment, escaped the way `encodeURIComponent` escapes it. */
    fun segment(value: String): String = buildString(value.length) {
        for (byte in value.encodeToByteArray()) {
            val code = byte.toInt() and 0xFF
            val char = code.toChar()
            if (code < 0x80 && (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' ||
                    char in UNRESERVED_PUNCTUATION)
            ) {
                append(char)
            } else {
                append('%')
                append(HEX[(code shr 4) and 0xF])
                append(HEX[code and 0xF])
            }
        }
    }

    /** The punctuation `encodeURIComponent` leaves alone; `!~*'()` are legal in a path segment anyway. */
    private const val UNRESERVED_PUNCTUATION = "-_.!~*'()"
    private const val HEX = "0123456789ABCDEF"
}

// ---------------------------------------------------------------------------------------------------
// Payloads. model/ holds every body and answer that shared (a Video, a Profile, a MusicHome); what
// follows are the small envelopes a single endpoint wraps around them, or the ones model/ does not name
// at all. They live in this file because it is the endpoint contract's home, next to the calls that
// produce them.
// ---------------------------------------------------------------------------------------------------

/** `GET /api/health`. */
@Serializable
data class Health(val ok: Boolean)

/** The `POST /api/auth/login` body. `device_label` is optional and left out when absent. */
@Serializable
data class LoginIn(
    val username: String,
    val password: String,
    val device_label: String? = null,
)

/** The `POST /api/auth/login` answer: the account's public id and the account itself. */
@Serializable
data class LoginOk(
    val public_id: String,
    val account: Account,
)

/** The `POST /api/auth/switch` body. */
@Serializable
data class SwitchIn(val public_id: String)

/** The `POST /api/auth/switch` answer (`{ ok?: boolean }`). */
@Serializable
data class SwitchOk(val ok: Boolean? = null)

/**
 * The `POST /api/auth/logout` body: one account, or — with [all] — every session of it.
 *
 * Both fields absent encodes as `{}`, which is what `api.logout()` sends by default.
 */
@Serializable
data class LogoutIn(
    val public_id: String? = null,
    val all: Boolean? = null,
)

/** The `POST /api/auth/device/start` body. */
@Serializable
data class DeviceStartIn(val device_label: String? = null)

/** The `POST /api/auth/device/poll` body: the opaque `poll` token [DeviceStart] handed out. */
@Serializable
data class DevicePollIn(val poll: String)

/**
 * The `POST /api/auth/device/poll` answer.
 *
 * `status` is `pending` until someone approves the code, then `approved` together with the account that
 * did it. Nothing is polled again after that.
 */
@Serializable
data class DevicePollOut(
    val status: String,
    val public_id: String? = null,
    val account: Account? = null,
)

/** The `POST /api/profiles/{id}/unlock` body. */
@Serializable
data class UnlockIn(val pin: String)

/** The `{ "ok": true }` envelope most write endpoints answer with. */
@Serializable
data class OkOut(val ok: Boolean)

/**
 * The `POST /api/candidates` body (`CandidateIn` in `backend/bt/api/core.py`): the video and the list it joins.
 *
 * Both fields are required by the server and neither has a Kotlin default, so `HubJson` cannot drop one from the
 * body — a candidate without its category is a 422.
 */
@Serializable
data class CandidateIn(
    val video_id: String,
    val category_id: Long,
)

/** The `POST /api/feedback` body. `category_id`, `chips` and `text` are only sent when given. */
@Serializable
data class FeedbackIn(
    val video_id: String,
    val category_id: Long? = null,
    val rating: Int,
    val chips: List<String>? = null,
    val text: String? = null,
)

/** The `POST /api/feedback` answer: the stored rating. */
@Serializable
data class Feedback(
    val id: Long,
    val content_type: String? = null,
    val item_id: Long? = null,
    val video_id: String,
    val category_id: Long? = null,
    val rating: Int,
    val chips: List<String>,
    val text: String,
    val processed: Boolean,
    val created_at: String,
    val video: VideoRef? = null,
    val item: FeedbackItem? = null,
)

/** An article a rating was left on (`Feedback['item']`). */
@Serializable
data class FeedbackItem(
    val id: Long,
    val title: String,
)

/** The `POST /api/history/seen` body. */
@Serializable
data class HistorySeenIn(val video_id: String)

/** The `POST /api/history/seen` answer: [dismissed] is how many queued suggestions it dropped. */
@Serializable
data class HistorySeenOut(
    val ok: Boolean,
    val dismissed: Int,
)

/** The `POST /api/history/{id}/restart` body: the row's `updated_at`, so a newer save is not undone. */
@Serializable
data class HistoryRestartIn(val updated_at: String)

/** The `POST /api/history/{id}/restart` answer. */
@Serializable
data class HistoryRestartOut(
    val ok: Boolean,
    val restarted: Boolean,
)

/** The `POST /api/history` answer. */
@Serializable
data class HistorySaved(
    val ok: Boolean,
    val finished: Boolean,
)

/** The `GET /api/channel/{ref}` answer: the channel block and its videos. */
@Serializable
data class ChannelPayload(
    val channel: ChannelInfo,
    val videos: List<Video>,
)

/** The `GET /api/shorts` answer: one page of local clips, and where the next page starts. */
@Serializable
data class ShortsPage(
    val items: List<Candidate>,
    val total: Long,
    val next_offset: Long? = null,
)

/**
 * One entry of `GET /api/shorts/feeds` (`types.ts` `ShortsFeed extends Category`).
 *
 * The counters say how many clips a feed can actually serve; they are what the shorts picker shows. The
 * category half is [Category] itself, so this decodes the payload twice — once as a category, once for the
 * counters — rather than restating twenty-four fields here and letting them drift.
 */
@Serializable(with = ShortsFeedSerializer::class)
data class ShortsFeed(
    val category: Category,
    val ready_count: Int,
    val pending_count: Int,
    val error_count: Int,
    val caption_ready_count: Int? = null,
    val caption_pending_count: Int? = null,
    val caption_error_count: Int? = null,
)

/** Decodes a [ShortsFeed] from the flat payload: [Category]'s fields, then the six counters. */
object ShortsFeedSerializer : KSerializer<ShortsFeed> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ShortsFeed") {
        element("category", Category.serializer().descriptor)
        element<Int>("ready_count")
        element<Int>("pending_count")
        element<Int>("error_count")
        element<Int>("caption_ready_count")
        element<Int>("caption_pending_count")
        element<Int>("caption_error_count")
    }

    override fun deserialize(decoder: Decoder): ShortsFeed {
        val input = decoder as? JsonDecoder
            ?: throw SerializationException("ShortsFeed needs a JSON decoder")
        val payload = input.decodeJsonElement().jsonObject
        fun count(key: String): Int? = (payload[key] as? JsonPrimitive)?.intOrNull
        return ShortsFeed(
            category = input.json.decodeFromJsonElement(Category.serializer(), payload),
            // A server that predates a counter leaves it out; zero is the truthful reading of "none".
            ready_count = count("ready_count") ?: 0,
            pending_count = count("pending_count") ?: 0,
            error_count = count("error_count") ?: 0,
            caption_ready_count = count("caption_ready_count"),
            caption_pending_count = count("caption_pending_count"),
            caption_error_count = count("caption_error_count"),
        )
    }

    override fun serialize(encoder: Encoder, value: ShortsFeed) {
        val output = encoder as? JsonEncoder
            ?: throw SerializationException("ShortsFeed needs a JSON encoder")
        val flat = output.json.encodeToJsonElement(Category.serializer(), value.category)
            .jsonObject.toMutableMap()
        flat["ready_count"] = JsonPrimitive(value.ready_count)
        flat["pending_count"] = JsonPrimitive(value.pending_count)
        flat["error_count"] = JsonPrimitive(value.error_count)
        value.caption_ready_count?.let { flat["caption_ready_count"] = JsonPrimitive(it) }
        value.caption_pending_count?.let { flat["caption_pending_count"] = JsonPrimitive(it) }
        value.caption_error_count?.let { flat["caption_error_count"] = JsonPrimitive(it) }
        output.encodeJsonElement(JsonObject(flat))
    }
}

/** The `GET /api/music/search` and `/api/music/radio/{id}` answer: a list of tracks. */
@Serializable
data class MusicTracks(val tracks: List<MusicTrack>)

/** The `GET /api/music/artist?name=` answer: who it is, whether they are a favourite, their tracks. */
@Serializable
data class MusicArtistOut(
    val name: String,
    val fav: Boolean,
    val tracks: List<MusicTrack>,
)

/** The `GET /api/music/mixes` answer. Each [Mix] carries its tracks only on its own request. */
@Serializable
data class MusicMixes(val mixes: List<Mix>)

/** The `POST /api/music/plays` body. */
@Serializable
data class MusicPlayIn(
    val video_id: String,
    val skipped: Boolean,
)

/**
 * A track as the favourites endpoint stores it (`slim()` in `music/api.ts`): only the fields the backend
 * keeps, so `fav`, `dj_line` and the rest of the client-only extras stay out of the body.
 */
@Serializable
data class SlimTrack(
    val video_id: String,
    val title: String,
    val artist: String,
    val artist_id: String,
    val views: Long,
    val duration_s: Double,
    val thumbnail: String,
) {
    companion object {
        /** [track] reduced to what the server stores. */
        fun of(track: MusicTrack): SlimTrack = SlimTrack(
            video_id = track.video_id,
            title = track.title,
            artist = track.artist,
            artist_id = track.artist_id,
            views = track.views,
            duration_s = track.duration_s,
            thumbnail = track.thumbnail,
        )
    }
}

/**
 * The `POST /api/music/favorites` body.
 *
 * One endpoint, four payloads: [kind] is `track`, `artist`, `dislike` or `less`; a track-carrying one sends
 * [track], an artist one sends [artist] and [artist_id]. The factories below are the four the app calls, so
 * the strings are spelled once.
 */
@Serializable
data class MusicFavoritesIn(
    val kind: String,
    val on: Boolean,
    val artist: String? = null,
    val artist_id: String? = null,
    val track: SlimTrack? = null,
) {
    companion object {
        private const val KIND_TRACK = "track"
        private const val KIND_ARTIST = "artist"
        private const val KIND_DISLIKE = "dislike"
        private const val KIND_LESS = "less"

        /** Favourite or unfavourite one track. */
        fun track(track: MusicTrack, on: Boolean): MusicFavoritesIn =
            MusicFavoritesIn(KIND_TRACK, on, track = SlimTrack.of(track))

        /** Favourite or unfavourite one artist. */
        fun artist(name: String, artistId: String, on: Boolean): MusicFavoritesIn =
            MusicFavoritesIn(KIND_ARTIST, on, artist = name, artist_id = artistId)

        /** Teach the DJ away from a track (it skips it). */
        fun dislike(track: MusicTrack, on: Boolean): MusicFavoritesIn =
            MusicFavoritesIn(KIND_DISLIKE, on, track = SlimTrack.of(track))

        /** Play this artist less. */
        fun lessArtist(name: String, artistId: String, on: Boolean): MusicFavoritesIn =
            MusicFavoritesIn(KIND_LESS, on, artist = name, artist_id = artistId)
    }
}

/**
 * `GET /api/jellyfin/trailer/{videoId}` and its `POST` (`jellyfin/api.ts` `TrailerState`).
 *
 * `status` is `ready`, `queued`, `downloading`, `error` or `none`; [url] is the signed, proxied copy the
 * player can stream once it is `ready`.
 */
@Serializable
data class TrailerState(
    val status: String,
    val progress: Double,
    val error: String,
    val url: String,
)

/**
 * The `POST /api/jellyfin/progress` body. [event] is `progress` or `stopped`.
 *
 * None of the four fields has a Kotlin default on purpose: [HubJson] leaves `encodeDefaults` at kotlinx's
 * `false`, so a field still at its default would be dropped from the body, and the player's reports are the
 * one write whose whole content is these four values.
 */
@Serializable
data class JfProgressIn(
    val session: String,
    val position_s: Double,
    val paused: Boolean,
    val event: String,
) {
    companion object {
        /** The repeating heartbeat. */
        const val EVENT_PROGRESS = "progress"

        /** The last report when playback ends, which frees the server's transcoder. */
        const val EVENT_STOPPED = "stopped"
    }
}

/** The `POST /api/jellyfin/items/{id}/played` and `/favorite` body. */
@Serializable
data class JfToggleIn(val on: Boolean)

/** An empty JSON body, `{}`: the trailer refresh and logout calls send a body, not nothing. */
@Serializable
class EmptyBody
