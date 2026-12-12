package org.watchcraft.android.data

import org.watchcraft.android.model.CaptionTrack
import org.watchcraft.android.model.SbSegment
import org.watchcraft.android.model.VideoDetail
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.Feedback
import org.watchcraft.android.net.FeedbackIn
import org.watchcraft.android.net.HubApi
import org.watchcraft.android.net.HubPath
import org.watchcraft.android.net.apiCall

/**
 * The watch screen's data: what a video is, its captions and SponsorBlock segments, and the rating a viewer
 * leaves on it.
 *
 * `GET /api/video/{id}` is fetched with `toast: false` in the web app because the watch screen shows the
 * failure itself; here it is an ordinary [ApiResult], so the same is up to the screen. Nothing is cached: a
 * detail is opened, played and left, and its progress changes under it.
 */
class VideoRepository(private val api: HubApi) {
    /** `GET /api/video/{id}`: the card, channel block, dislike counts, this profile's progress, download. */
    suspend fun video(id: String): ApiResult<VideoDetail> = apiCall { api.video(HubPath.segment(id)) }

    /** `GET /api/video/{id}/captions`: the tracks Media3 can side-load as VTT. */
    suspend fun captions(id: String): ApiResult<List<CaptionTrack>> =
        apiCall { api.captions(HubPath.segment(id)) }

    /** `GET /api/video/{id}/sponsorblock`: the segments to skip or mute while playing. */
    suspend fun sponsorblock(id: String): ApiResult<List<SbSegment>> =
        apiCall { api.sponsorblock(HubPath.segment(id)) }

    /**
     * `POST /api/feedback`: rate [videoId] with [rating] (`-1` down, `1` up, `0` neutral), optionally why.
     *
     * [categoryId], [chips] and [text] are only sent when given, like the TS object literal they come from.
     */
    suspend fun feedback(
        videoId: String,
        rating: Int,
        categoryId: Long? = null,
        chips: List<String>? = null,
        text: String? = null,
    ): ApiResult<Feedback> = apiCall {
        api.feedback(
            FeedbackIn(
                video_id = videoId,
                category_id = categoryId,
                rating = rating,
                chips = chips,
                text = text,
            )
        )
    }
}
