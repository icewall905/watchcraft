package org.watchcraft.android.ui.video

import android.app.PendingIntent
import org.watchcraft.android.app.DeviceClass
import org.watchcraft.android.data.BackCache
import org.watchcraft.android.data.FeedRepository
import org.watchcraft.android.data.HistoryRepository
import org.watchcraft.android.data.VideoRepository
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.HubApi
import org.watchcraft.android.net.HubHttpClient
import org.watchcraft.android.net.HubHttpConfig
import org.watchcraft.android.player.PlayerSettings

/**
 * Everything the watch screen needs from the app, handed in as one value.
 *
 * `ui/video` owns no global state: it must not reach `HubApp.container`, which belongs to another ticket and
 * may still be growing its fields. So the screen takes what it uses — the player core's two prerequisites
 * ([http], [config]), the three repositories it reads, the device class the player tunes itself by, and the
 * settings provider the player asks for its ladder and SponsorBlock preferences.
 *
 * Build it once per client and `remember` it. `AppContainer.watchDeps(repositories)` is the app's call site: it
 * hands over the repositories the home rows already read, so the player shares their `BackCache` and their cookie
 * jar instead of building a second set.
 *
 * @param addToPlaylist the write behind "Save to playlist": `POST /api/candidates` (`api.ts:243`
 *   `addCandidate`) through `FeedRepository.addCandidate`. The container supplies it, so the chip is drawn; a
 *   caller that leaves it `null` gets the chip omitted rather than drawn dead — see [WatchDetailPanel].
 * @param sessionActivity what a media-session notification opens; `null` in 0.2.0, since the session only
 *   serves the remote's play/pause until N-18 adds the foreground service.
 */
class WatchDeps(
    val http: HubHttpClient,
    val config: HubHttpConfig,
    val video: VideoRepository,
    val feed: FeedRepository,
    val history: HistoryRepository,
    val deviceClass: DeviceClass,
    val playerSettings: () -> PlayerSettings = { PlayerSettings() },
    val addToPlaylist: (suspend (videoId: String, categoryId: Long) -> ApiResult<*>) ? = null,
    val sessionActivity: PendingIntent? = null,
) {
    /** The Hub's origin, which a thumbnail URL is resolved against ([org.watchcraft.android.ui.common.HubThumb]). */
    val baseUrl: String get() = http.baseUrl.toString()

    companion object {
        /**
         * The same value built from what a container realistically holds today: the client, its config and one
         * [HubApi]. The repositories over one `HubApi` are thin and stateless apart from the feed's page cache,
         * which [cache] lets the caller share with the home screen.
         */
        fun of(
            http: HubHttpClient,
            config: HubHttpConfig,
            api: HubApi,
            deviceClass: DeviceClass,
            cache: BackCache = BackCache(),
            playerSettings: () -> PlayerSettings = { PlayerSettings() },
            addToPlaylist: (suspend (videoId: String, categoryId: Long) -> ApiResult<*>) ? = null,
        ): WatchDeps = WatchDeps(
            http = http,
            config = config,
            video = VideoRepository(api),
            feed = FeedRepository(api, cache),
            history = HistoryRepository(api),
            deviceClass = deviceClass,
            playerSettings = playerSettings,
            addToPlaylist = addToPlaylist,
        )
    }
}
