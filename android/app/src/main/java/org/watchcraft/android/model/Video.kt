package org.watchcraft.android.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** A chapter marker (`types.ts` `Chapter`). */
@Serializable
data class Chapter(
    val start_time: Double,
    val end_time: Double? = null,
    val title: String,
)

/**
 * A card (`types.ts` `Video`).
 *
 * `published_at` is `null` for a live or undated video. `download_status` is the row's download status —
 * `queued`, `downloading`, `done`, `error` or `evicted` — `null` when the video was never saved offline;
 * `offline` is true only for a finished local copy. `description`, `tags` and `chapters` come with the
 * detail payload only.
 */
@Serializable
data class Video(
    val id: String,
    val title: String,
    val channel_id: String,
    val channel_name: String,
    val duration_s: Double,
    val published_at: String? = null,
    val view_count: Long,
    val like_count: Long,
    val thumbnail: String,
    val is_short: Boolean,
    val is_live: Boolean,
    val offline: Boolean? = null,
    val download_status: String? = null,
    val has_transcript: Boolean? = null,
    val comment_count: Long? = null,
    val description: String? = null,
    val tags: List<String>? = null,
    val chapters: List<Chapter>? = null,
)

/** An offline copy (`types.ts` `DownloadSummary`). `status` uses the same values as [Video.download_status]. */
@Serializable
data class DownloadSummary(
    val status: String,
    val progress: Double,
    val height: Int,
    val size_bytes: Long,
    val pinned: Boolean,
)

/** The channel block of a [VideoDetail]. */
@Serializable
data class VideoChannel(
    val id: String,
    val name: String,
    val avatar: String? = null,
    val subscribed: Boolean,
    val blocked: Boolean,
)

/** Return YouTube Dislike's numbers, camelCased by that API (`types.ts` `VideoDetail['dislikes']`). */
@Serializable
data class VideoDislikes(
    val likes: Long? = null,
    val dislikes: Long? = null,
    val rating: Double? = null,
    val viewCount: Long? = null,
)

/** DeArrow's replacement title and thumbnail, `null` where DeArrow has none. */
@Serializable
data class Dearrow(
    val title: String? = null,
    val thumb: String? = null,
)

/** One entry of [VideoDetail.in_categories]: where this video sits in the household's lists. */
@Serializable
data class VideoCategory(
    val category_id: Long,
    val candidate_id: Long,
    val status: String,
    val score: Double? = null,
    val summary: String,
    val reasons: List<String>,
)

/** This profile's progress on the video (`types.ts` `VideoDetail['history']`). */
@Serializable
data class VideoHistory(
    val position_s: Double,
    val finished: Boolean,
)

/**
 * `GET /video/{id}` (`types.ts` `VideoDetail extends Video`).
 *
 * TypeScript's interface extension is flattened here, because the endpoint sends one flat object: the card
 * fields are repeated so this decodes on its own.
 */
@Serializable
data class VideoDetail(
    // Video
    val id: String,
    val title: String,
    val channel_id: String,
    val channel_name: String,
    val duration_s: Double,
    val published_at: String? = null,
    val view_count: Long,
    val like_count: Long,
    val thumbnail: String,
    val is_short: Boolean,
    val is_live: Boolean,
    val offline: Boolean? = null,
    val download_status: String? = null,
    val has_transcript: Boolean? = null,
    val comment_count: Long? = null,
    val description: String? = null,
    val tags: List<String>? = null,
    val chapters: List<Chapter>? = null,
    // detail only
    val channel: VideoChannel? = null,
    val dislikes: VideoDislikes? = null,
    val dearrow: Dearrow? = null,
    val in_categories: List<VideoCategory>,
    val has_captions: Boolean? = null,
    val history: VideoHistory? = null,
    val download: DownloadSummary? = null,
)

/**
 * TS: `Video | { id: string }`.
 *
 * The category feed and the shorts feed embed the whole [Video]; a candidate whose video row is missing (or a
 * `/history` row for a video that is gone) carries only `{ "id": "…" }`. Decoding both shapes here keeps one
 * missing card from failing a whole page, which a plain nullable [Video] cannot do.
 *
 * Use [video] for the card and [id] when only the reference is needed.
 */
@Serializable(with = VideoRefSerializer::class)
data class VideoRef(
    val id: String,
    val video: Video? = null,
) {
    /** The card's title, `null` for a bare reference. */
    val title: String? get() = video?.title
}

/**
 * Decodes the `Video | { id }` union: a payload that carries `title` is a whole [Video], anything else is a
 * reference. Encoding writes back whichever shape this instance holds.
 */
object VideoRefSerializer : KSerializer<VideoRef> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("VideoRef") {
        element<String>("id")
        element("video", Video.serializer().descriptor, isOptional = true)
    }

    override fun deserialize(decoder: Decoder): VideoRef {
        val input = decoder as? JsonDecoder
            ?: throw SerializationException("VideoRef needs a JSON decoder")
        val payload = input.decodeJsonElement().jsonObject
        if (payload.containsKey("title")) {
            val video = input.json.decodeFromJsonElement(Video.serializer(), payload)
            return VideoRef(id = video.id, video = video)
        }
        val id = payload["id"]?.jsonPrimitive?.content
            ?: throw SerializationException("VideoRef needs an id")
        return VideoRef(id = id)
    }

    override fun serialize(encoder: Encoder, value: VideoRef) {
        val output = encoder as? JsonEncoder
            ?: throw SerializationException("VideoRef needs a JSON encoder")
        val video = value.video
        if (video != null) {
            output.encodeJsonElement(output.json.encodeToJsonElement(Video.serializer(), video))
        } else {
            output.encodeJsonElement(buildJsonObject { put("id", JsonPrimitive(value.id)) })
        }
    }
}

/**
 * A stored candidate (`types.ts` `Candidate`).
 *
 * `status` is `found`, `enriched`, `accepted`, `rejected` or `error`. `judged_at` stays `null` until the agent
 * has judged it.
 */
@Serializable
data class Candidate(
    val id: Long,
    val category_id: Long,
    val status: String,
    val source: String,
    val score: Double? = null,
    val summary: String,
    val reasons: List<String>,
    val red_flags: List<String>,
    val tags: List<String>,
    val error: String,
    val created_at: String,
    val judged_at: String? = null,
    val video: VideoRef,
)

/** `GET /channel/{ref}`'s `channel` (`types.ts` `ChannelInfo`). */
@Serializable
data class ChannelInfo(
    val id: String,
    val name: String,
    val handle: String? = null,
    val avatar: String? = null,
    val avatar_src: String? = null,
    val subscribed: Boolean? = null,
    val blocked: Boolean? = null,
    val description: String? = null,
    val subscriber_count: Long? = null,
)

/** One caption track of `GET /video/{id}/captions` (`types.ts` `CaptionTrack`). */
@Serializable
data class CaptionTrack(
    val lang: String,
    val key: String,
    val name: String,
    val auto: Boolean,
    val url: String,
)

/**
 * One SponsorBlock segment of `GET /video/{id}/sponsorblock` (`types.ts` `SbSegment`).
 *
 * `segment` is the `[start_s, end_s]` pair the API sends; `category` is e.g. `sponsor`, `selfpromo`, `intro`;
 * `actionType` is `skip`, `mute`, `poi` or `full`.
 */
@Serializable
data class SbSegment(
    val segment: List<Double>,
    val category: String,
    val actionType: String,
    @SerialName("UUID") val uuid: String,
)

/**
 * `GET /video/{id}/subtitles` (`types.ts` `SubtitleStatus`).
 *
 * `status` is `idle`, `queued`, `running`, `ready` or `failed`; `track` is the generated VTT once ready.
 */
@Serializable
data class SubtitleStatus(
    val enabled: Boolean,
    val status: String,
    val progress: Double,
    val error: String,
    val track: CaptionTrack? = null,
    val timing_approximate: Boolean? = null,
)

/**
 * The `POST /history` body (`types.ts` `api.ts` `saveHistory`, `bt/api/core.py` `HistoryIn`).
 *
 * The server fills in `duration_s = 0` and `finished = false` when they are left out.
 */
@Serializable
data class HistoryIn(
    val video_id: String,
    val position_s: Double,
    val duration_s: Double = 0.0,
    val category_id: Long? = null,
    val finished: Boolean = false,
)

/**
 * One row of `GET /history` (`types.ts` `HistoryEntry`).
 *
 * The endpoint adds the `video: Video | { id }` payload under the row; [VideoRef] is that union.
 * Nullable because a row whose video is gone may arrive without it.
 */
@Serializable
data class HistoryEntry(
    val video_id: String,
    val position_s: Double,
    val duration_s: Double? = null,
    val finished: Boolean,
    val updated_at: String? = null,
    val category_id: Long? = null,
    val video: VideoRef? = null,
)
