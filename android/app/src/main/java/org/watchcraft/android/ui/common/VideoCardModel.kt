package org.watchcraft.android.ui.common

import androidx.compose.runtime.Immutable
import org.watchcraft.android.model.HomeItem
import org.watchcraft.android.model.Video
import org.watchcraft.android.model.VideoDetail

/**
 * Everything a [VideoCard] draws, and nothing it has to work out.
 *
 * The card does not read a DTO, a server address or a clock: a row of fifty cards must not re-derive a
 * duration string or a "3 d ago" on every recomposition, so those arrive finished, built once per row in the
 * screen's `remember` (see the `toCardModel` helpers below). It also keeps the card previewable — a `@Preview`
 * has no server, and a model needs none.
 *
 * `@Immutable` is a promise the compiler uses to skip a card whose model did not change, which is what makes a
 * LazyRow of fifty cheap: moving focus does not recompose a single card.
 *
 * @param thumbnailUrl the finished URL Coil is handed, as produced by [HubThumb.url] / [HubThumb.resolve]. The
 *   DTO's own `thumbnail` is a path (`/api/thumb/…`), so a card given that directly would request a relative
 *   URL and fail — resolve it first, or leave it `null` and the card draws its gradient and ▶ placeholder.
 * @param progress the watched fraction, 0..1, from [HubFormat.progress]. Values of 0.01 or less draw no bar.
 * @param meta the secondary line after the channel — `"1.5M views · 3 d ago"`, built by the caller from
 *   [HubFormat.count] and [HubFormat.timeAgo] so the clock is read once per row rather than once per card.
 * @param score the curator's fit score (`HomeItem.score`), drawn as `✦ 0.8`; `null` for a plain row.
 */
@Immutable
data class VideoCardModel(
    val id: String,
    val title: String,
    val channelName: String = "",
    val durationS: Double = 0.0,
    val thumbnailUrl: String? = null,
    val progress: Float = 0f,
    val offline: Boolean = false,
    val isLive: Boolean = false,
    val meta: String? = null,
    val score: Double? = null,
)

/**
 * A card from a feed DTO (`types.ts` `Video`).
 *
 * [thumbnailUrl] is not defaulted from [Video.thumbnail] on purpose: that field is a *path*, and a model that
 * silently carried it would produce a hundred broken image requests. Resolve it with
 * [HubThumb.resolve] — `HubThumb.resolve(base, video.thumbnail)` — or ask for a specific size with
 * [HubThumb.url].
 */
fun Video.toCardModel(
    thumbnailUrl: String? = null,
    progress: Float = 0f,
    meta: String? = null,
    score: Double? = null,
): VideoCardModel = VideoCardModel(
    id = id,
    title = title,
    channelName = channel_name,
    durationS = duration_s,
    thumbnailUrl = thumbnailUrl,
    progress = progress,
    offline = offline == true,
    isLive = is_live,
    meta = meta,
    score = score,
)

/**
 * A card from `GET /video/{id}`, whose progress is already known: the detail payload carries this profile's
 * `history.position_s`, so the watch screen's "continue" bar needs no extra work.
 */
fun VideoDetail.toCardModel(
    thumbnailUrl: String? = null,
    progress: Float = HubFormat.progress(history?.position_s, duration_s),
    meta: String? = null,
    score: Double? = null,
): VideoCardModel = VideoCardModel(
    id = id,
    title = title,
    channelName = channel_name,
    durationS = duration_s,
    thumbnailUrl = thumbnailUrl,
    progress = progress,
    offline = offline == true,
    isLive = is_live,
    meta = meta,
    score = score,
)

/**
 * A card from one item of `GET /feed/home`, or `null` for the bare `{ "id": … }` reference a candidate whose
 * video row is gone carries.
 *
 * The `continue` row is the reason this helper exists: its items carry `position_s` instead of a duration, so
 * the watched fraction is `position_s / video.duration_s` — the same fraction the web computes before handing
 * it to `VideoCard.svelte`.
 */
fun HomeItem.toCardModel(
    thumbnailUrl: String? = null,
    meta: String? = null,
): VideoCardModel? {
    val card = video ?: return null
    return card.toCardModel(
        thumbnailUrl = thumbnailUrl,
        progress = HubFormat.progress(position_s, card.duration_s),
        meta = meta,
        score = score,
    )
}
