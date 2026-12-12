package org.watchcraft.android.ui.video

import org.watchcraft.android.data.FeedRepository
import org.watchcraft.android.model.Candidate
import org.watchcraft.android.model.Video
import org.watchcraft.android.model.VideoDetail

/**
 * What plays next, from the list the video was reached from.
 *
 * The web player gets its row context from the URL (`/watch/{id}?c={category}`), which this app's
 * `Route.Watch` does not carry — it holds `videoId` and `t` only, and `ui/nav` belongs to another ticket.
 * The server already puts the same information in the payload the player has to fetch anyway: a
 * [VideoDetail]'s `in_categories` lists every list the video sits in, with the candidate status. So the row
 * context is read from there instead of being threaded through the route, and up-next is then the same
 * call the web screen makes (`FeedRepository.categoryFeed(..., after = videoId)`).
 *
 * Nothing here touches the network or a `Player`: [rowContext] and [videos] are pure so that "autoplay next
 * from row context" is testable without a device.
 */
object NextUp {

    /**
     * How many candidates the next-up read asks for: `limit: 12` in the web screen's `extras()`.
     *
     * The list is longer than the row draws because the first entries can be the current video, or a bare
     * `{ id }` reference whose card is gone, and both are dropped here.
     */
    const val FETCH_LIMIT: Int = 12

    /** How many cards the end card and the detail panel draw: `upNext.slice(0, 4)` on the web. */
    const val SHOWN: Int = 4

    /**
     * The list this video is being watched from, or `null` when it is in no list at all (a search result, a
     * channel page).
     *
     * [preferred] is a category the caller already knows about — the row a card was tapped in, when a future
     * shell can pass it; it only wins when the video really is in it, so a stale id cannot send the household
     * to a list the video left.
     *
     * Otherwise: the first entry the household has accepted (the same `status` the feed is read with, so the
     * next-up list is the one whose cards are in the row), and failing that the first entry, since a pending
     * or rejected video opened by hand still belongs somewhere.
     */
    fun rowContext(detail: VideoDetail, preferred: Long? = null): Long? {
        val entries = detail.in_categories
        if (preferred != null && entries.any { it.category_id == preferred }) return preferred
        return entries.firstOrNull { it.status == FeedRepository.STATUS_ACCEPTED }?.category_id
            ?: entries.firstOrNull()?.category_id
    }

    /**
     * The cards to offer after [currentId], in the order the feed returned them.
     *
     * A candidate whose video row is gone carries only `{ "id": … }` ([org.watchcraft.android.model.VideoRef]);
     * it has no title or still to draw, so it is skipped rather than rendered as an empty card. The current
     * video is dropped the way the web drops it (`filter(c => c.video.id !== vid)`), because a feed read
     * `after` a video still returns it in practice.
     */
    fun videos(
        candidates: List<Candidate>,
        currentId: String,
        limit: Int = FETCH_LIMIT,
    ): List<Video> {
        if (limit <= 0) return emptyList()
        val seen = LinkedHashSet<String>()
        val result = ArrayList<Video>(minOf(limit, candidates.size))
        for (candidate in candidates) {
            val video = candidate.video.video ?: continue
            if (video.id == currentId || !seen.add(video.id)) continue
            result += video
            if (result.size == limit) break
        }
        return result
    }
}
