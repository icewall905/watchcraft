package org.watchcraft.android.app

import org.watchcraft.android.data.AuthRepository
import org.watchcraft.android.data.BackCache
import org.watchcraft.android.data.FeedRepository
import org.watchcraft.android.data.HistoryRepository
import org.watchcraft.android.data.JellyfinRepository
import org.watchcraft.android.data.MusicRepository
import org.watchcraft.android.data.ProfileRepository
import org.watchcraft.android.data.SearchRepository
import org.watchcraft.android.data.VideoRepository
import org.watchcraft.android.net.HubApi
import org.watchcraft.android.net.HubHttpClient
import org.watchcraft.android.net.HubHttpConfig

/**
 * The repositories the app's screens share, over the one client [AppNetwork] built.
 *
 * One instance per client, owned by [AppContainer] and reached through `container.repositories`: a screen gets
 * these through its parameters (`HomeRoute`, `WatchDeps`), never by reaching into the container itself.
 *
 * Two properties are worth stating because they are what the instance boundary buys:
 *
 * - **The feed cache is shared.** [FeedRepository] is the only stateful repository (`BackCache`: the pages the
 *   home rows were drawn from, so opening a card and coming back does not refetch). The home screen and the
 *   player's up-next row read the same cache because they read the same instance.
 * - **One client is the auth.** Every repository here speaks through the client in [http], which is the one
 *   carrying the WebView's cookies, the `WatchCraftAndroid/<version>` User-Agent and the identity headers. A
 *   second `HubApi` somewhere else would sign its requests differently.
 *
 * @property config the config [http] was built from. `WatchDeps` needs it (the player reuses the cookie store
 *   and the profile for its own requests), and keeping it beside the client is what stops the two from being
 *   paired wrongly after a server change.
 */
class AppRepositories(val http: HubHttpClient, val config: HubHttpConfig) {

    /** The Retrofit surface over [http]; the repositories below are thin wrappers around it. */
    val api: HubApi = HubApi.create(http)

    /** Health, sign-in, the device-code flow, sign-out. */
    val auth = AuthRepository(api)

    /** The household's profiles and PIN unlock (the picker is N-10; the calls are needed by it). */
    val profile = ProfileRepository(api)

    /** Home rows, categories, category pages, channels, shorts feeds — and the one [BackCache]. */
    val feed = FeedRepository(api, BackCache())

    /** One video: card, channel block, progress, captions, SponsorBlock, feedback. */
    val video = VideoRepository(api)

    /** `GET /api/search`. */
    val search = SearchRepository(api)

    /** `GET /api/history` and the progress write the player makes. */
    val history = HistoryRepository(api)

    /** The Jukebox: `GET /api/music/home`, search, mixes, favourites, radio. */
    val music = MusicRepository(api)

    /** The Marquee: status, the library tree, items, play and progress. */
    val jellyfin = JellyfinRepository(api)
}
