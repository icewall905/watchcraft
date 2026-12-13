package org.watchcraft.android.ui.nav

import org.watchcraft.android.data.FeedRepository
import org.watchcraft.android.data.HistoryRepository
import org.watchcraft.android.data.JellyfinRepository
import org.watchcraft.android.ui.video.WatchDeps

/**
 * The app's data for the destinations this build draws natively, as one value: the two repositories the home
 * feed reads and the watch screen's dependencies, all already bound to the container's live client.
 *
 * It exists so `ui/nav` takes the container's *values* rather than the container: the shell is still renderable
 * without an Activity (its previews pass `null`, which is what leaves the placeholders on screen), and nothing
 * in this package reaches a singleton.
 *
 * One instance per client — `MainActivity` remembers it off `container.repositories` — so the home rows and the
 * player's up-next row share the feed's page cache and the same cookie jar.
 *
 * @param baseUrl the Hub's origin with its trailing slash (`https://hub.example/`), which is what a thumbnail
 *   URL is resolved against (`ui/common`'s `HubThumb`).
 * @param profileId the profile the screens belong to — `ActiveProfile.profileKey`, collected by `app/MainActivity`,
 *   not the header value: the page's choice in open mode, and `wc_profile_<active account>` in accounts mode, where
 *   the server resolves the request's profile from the cookies and the header stays empty. It is display-only and
 *   keys both the home view model and the feed cache, which is what makes a profile switch in the page refetch the
 *   rows instead of repainting the previous profile's.
 * @param watchDeps everything [org.watchcraft.android.ui.video.WatchScreen] needs: the client, its config, the
 *   three repositories it reads, the device class and the progress-write scope.
 * @param warmVideo `PlayerController.warm`, called by the home screen for the hero and one card per row
 *   (`HomePrefetch`). No-op until a controller outlives a screen; see the report on this pass.
 */
class HubContent(
    val feed: FeedRepository,
    val history: HistoryRepository,
    val baseUrl: String,
    val profileId: Long?,
    val watchDeps: WatchDeps,
    val warmVideo: (videoId: String, force: Boolean) -> Unit = { _, _ -> },
    /** The Marquee's calls, for its native player; `null` leaves `/jellyfin/play` to the page. */
    val jellyfin: JellyfinRepository? = null,
)
