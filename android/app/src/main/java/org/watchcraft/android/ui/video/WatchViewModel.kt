package org.watchcraft.android.ui.video

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.watchcraft.android.data.FeedRepository
import org.watchcraft.android.model.Category
import org.watchcraft.android.model.Video
import org.watchcraft.android.model.VideoDetail
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.getOrNull
import org.watchcraft.android.player.PlaybackSource
import org.watchcraft.android.player.PlayerController
import org.watchcraft.android.player.SponsorSkipper

/**
 * Everything the watch screen draws, in one value.
 *
 * Nothing here is a Media3 type except [source] (a [PlaybackSource], the N-15 enum the overlay names in its
 * quality button) and [segments]/[ask] ([SponsorSkipper.Segment], which the scrubber marks). The player itself
 * is the controller's, never copied into this state: a position sampled into a `StateFlow` is a picture, and
 * the truth stays where the playhead is.
 */
data class WatchUi(
    /** The video now loaded or being loaded; changes when the screen autoplays the next one in place. */
    val videoId: String,
    val detail: VideoDetail? = null,
    /** The household's lists, for the "in this playlist" chips and the save-to-playlist menu. */
    val categories: List<Category> = emptyList(),
    /** The row context's other cards, first one first; empty when the video is in no list. */
    val upNext: List<Video> = emptyList(),
    /** The list this video is being watched from ([NextUp.rowContext]), for the overlay's chip and the header. */
    val rowCategoryId: Long? = null,
    val loading: Boolean = true,
    /** A failure worth a card: the server's message, a dead network, or a video that cannot be played. */
    val message: String? = null,
    /** `401` anywhere: the shell's job to send the viewer to sign-in (N-24). */
    val unauthorized: Boolean = false,
    val source: PlaybackSource? = null,
    /** `PlaybackException.errorCode` once the ladder ran out ([PlayerController.State.errorCode]). */
    val playerErrorCode: Int? = null,
    val segments: List<SponsorSkipper.Segment> = emptyList(),
    val ask: SponsorSkipper.Segment? = null,
    val playing: Boolean = false,
    val ended: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val bufferedMs: Long = 0,
    val textOptions: List<TextOption> = TrackChoices.textOptions(emptyList()),
    /** The id of the selected caption track, `null` for off. */
    val captionId: String? = null,
    val qualityOptions: List<QualityOption> = listOf(QualityOption(null)),
    val quality: QualityOption = QualityOption(null),
    /** A one-line confirmation under the chips: "Liked. The AI will learn from this." */
    val notice: String? = null,
)

/**
 * The watch screen's owner: one [PlayerController], one load coroutine, one position ticker.
 *
 * ### One `prepare`, always
 *
 * [PlayerController.prepare] is not guarded against being entered twice, and it does its own network reads,
 * so two overlapping calls would fight over `current` and the reporter. This class therefore never calls it
 * from a click handler or a composition: every load — the first one, a retry, the autoplay of the next video
 * — is a [Load] sent to one [Channel], consumed by exactly one worker coroutine. Two presses of "next" within
 * a second collapse into one load (the channel is conflated), and a load can never overlap another.
 *
 * ### Nothing outlives the screen
 *
 * [onCleared] is the only place that releases the player, and it runs after `viewModelScope` is cancelled, so
 * a `prepare` suspended in a network read is cancelled at that suspension rather than resuming against a
 * released player. The media session, the SponsorBlock ticker and the progress reporter are all inside the
 * controller's own scope, which its [PlayerController.release] cancels.
 *
 * @param initialStartMs the route's `t` (`/[id]?t=`), which overrides the remembered position for the first
 *   load only, like the web player's `load(vid, resume)`.
 */
class WatchViewModel(
    private val deps: WatchDeps,
    context: Context,
    initialVideoId: String,
    initialStartMs: Long? = null,
) : ViewModel() {

    /** One request to play a video, with an optional position that overrides the remembered one. */
    private data class Load(val videoId: String, val startMs: Long? = null)

    /** A caption track as the player knows it: the menu entry plus the handles that select it. */
    private data class TextEntry(val option: TextOption, val group: TrackGroup, val index: Int)

    private val controller = PlayerController(
        context = context,
        http = deps.http,
        config = deps.config,
        videoRepository = deps.video,
        historyRepository = deps.history,
        deviceClass = deps.deviceClass,
        settings = deps.playerSettings,
        sessionActivity = deps.sessionActivity,
    )

    /** The surface: a `PlayerView` attaches to this, and nothing else in the app does. */
    val player: ExoPlayer get() = controller.player

    private val _ui = MutableStateFlow(WatchUi(videoId = initialVideoId))

    val ui: StateFlow<WatchUi> = _ui.asStateFlow()

    /** The one queue of loads. Conflated: a burst of "next" presses plays the last one only. */
    private val loads = Channel<Load>(Channel.CONFLATED)

    private var textEntries: List<TextEntry> = emptyList()

    /** The list this video is being watched from, for `category_id` on `/history` and `/feedback`. */
    private var rowContext: Long? = null

    private var extras: Job? = null
    private var released = false

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = publishPosition()

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                _ui.update { it.copy(ended = true, playing = false) }
            }
            publishPosition()
        }

        override fun onTracksChanged(tracks: Tracks) = publishTracks(tracks)

        override fun onPlayerError(error: PlaybackException) {
            _ui.update { it.copy(playerErrorCode = error.errorCode) }
        }
    }

    init {
        controller.player.addListener(listener)
        // The controller publishes its own view of the playback (source rung, segments, prompts, the error
        // code once the ladder is spent); the screen draws it next to the position sampled below.
        viewModelScope.launch {
            controller.state.collect { state ->
                _ui.update {
                    it.copy(
                        source = state.source,
                        segments = state.segments,
                        ask = state.ask,
                        playerErrorCode = state.errorCode,
                    )
                }
            }
        }
        // Started before the first load so its request is buffered (the channel is conflated).
        viewModelScope.launch {
            for (request in loads) runLoad(request)
        }
        viewModelScope.launch {
            while (isActive) {
                delay(POSITION_TICK_MS)
                if (controller.player.isPlaying) publishPosition()
            }
        }
        loads.trySend(Load(initialVideoId, initialStartMs))
    }

    /** Plays [videoId] from the position the server remembers, replacing whatever is loaded. */
    fun play(videoId: String) {
        if (videoId == _ui.value.videoId && _ui.value.message == null) return
        loads.trySend(Load(videoId))
    }

    /** Plays the first up-next card, if there is one. */
    fun playNext() {
        val next = _ui.value.upNext.firstOrNull() ?: return
        loads.trySend(Load(next.id))
    }

    /** Re-runs the load of the video on screen: the error card's "Try again". */
    fun retry() {
        loads.trySend(Load(_ui.value.videoId))
    }

    fun togglePlay() {
        if (controller.player.isPlaying) controller.pause() else controller.play()
        publishPosition()
    }

    /**
     * Plays this video again from the beginning — the end card's "Watch again".
     *
     * Not [play]: that is a load, and reloading a video that is already prepared would re-read the manifest and
     * lose the position `ProgressReporter` is holding. A seek and a play is what the web's `replay()` does, and
     * it clears the end card on the way.
     */
    fun replay() {
        _ui.update { it.copy(ended = false) }
        controller.seekTo(0)
        controller.play()
        publishPosition()
    }

    /** Moves the playhead by [deltaMs], clamped to the video — the overlay's ±10 s, the media keys' ±30 s. */
    fun seekBy(deltaMs: Long) {
        val ui = _ui.value
        val duration = ui.durationMs.takeIf { it > 0 } ?: controller.player.duration.orZero()
        seekTo(WatchKeys.seekTarget(ui.positionMs, deltaMs, duration))
    }

    fun seekTo(positionMs: Long) {
        controller.seekTo(positionMs.coerceAtLeast(0))
        publishPosition()
    }

    fun acceptAsk() = controller.acceptAsk()

    fun dismissAsk() = controller.dismissAsk()

    /**
     * Pauses and flushes the position — the screen is going away.
     *
     * Called from `ON_STOP` and from the composition's disposal, so a route left in the back stack (where the
     * view model is not cleared yet) is not still playing behind whatever was pushed on top of it.
     */
    fun stop() {
        if (released) return
        controller.stop()
        publishPosition()
    }

    /**
     * Leaving for good: pause, and let the player's own teardown write the last position.
     *
     * The write used to happen here, on a scope that outlived the player (`WatchDeps.appScope`), because [stop]
     * only *queued* its report on the reporter's scope and [onCleared] cancelled that scope a moment later. The
     * reporter now flushes before it is cancelled and [PlayerController.release] bounds that flush
     * (`ProgressReporter.release`, `RELEASE_FLUSH_TIMEOUT_MS`), so this second write — and the extra request it
     * made on every exit — is gone.
     *
     * What is left is the pause: a route left under another one is not cleared, and must not keep playing.
     */
    fun leave() {
        stop()
    }

    /** `POST /api/feedback` through the existing repository, with this video's row context. */
    fun sendFeedback(rating: Int, confirmation: String) {
        val videoId = _ui.value.videoId
        val categoryId = rowContext
        viewModelScope.launch {
            val result = deps.video.feedback(videoId = videoId, rating = rating, categoryId = categoryId)
            _ui.update { it.copy(notice = noticeFor(result, confirmation)) }
        }
    }

    /** `POST /api/candidates` through whatever the shell handed in; nothing happens without it. */
    fun addToPlaylist(categoryId: Long, playlistName: String) {
        val add = deps.addToPlaylist ?: return
        val videoId = _ui.value.videoId
        viewModelScope.launch {
            val result = add(videoId, categoryId)
            _ui.update { it.copy(notice = noticeFor(result, "Saved to $playlistName.")) }
        }
    }

    /** Selects [option] as the caption track, or turns captions off when it is [TrackChoices.Off] or `null`. */
    fun selectCaptions(option: TextOption?) {
        val parameters = controller.player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        val id = option?.id?.takeIf { it.isNotEmpty() }
        if (id == null) {
            controller.player.trackSelectionParameters = parameters
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            _ui.update { it.copy(captionId = null) }
            return
        }
        val entry = textEntries.firstOrNull { it.option.id == id } ?: return
        controller.player.trackSelectionParameters = parameters
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(entry.group, entry.index))
            .build()
        _ui.update { it.copy(captionId = id) }
    }

    /**
     * Caps the video at [option]'s height, or removes the cap for "Auto".
     *
     * The ceiling the ladder was built with is the server's (`max_height` on the manifest URL), so this only
     * ever narrows what the source already delivered — a phone cannot talk itself into a 4K track.
     */
    fun selectQuality(option: QualityOption) {
        val height = option.height
        controller.player.trackSelectionParameters = controller.player.trackSelectionParameters
            .buildUpon()
            .setMaxVideoSize(Int.MAX_VALUE, height ?: Int.MAX_VALUE)
            .build()
        _ui.update { it.copy(quality = option) }
    }

    override fun onCleared() {
        released = true
        extras?.cancel()
        extras = null
        controller.player.removeListener(listener)
        controller.release()
    }

    /**
     * One load: the detail read, then the player's own prepare with the row context it produced.
     *
     * `GET /api/video/{id}` is read twice for one video — once here for the title, the channel and
     * `in_categories`, and once inside [PlayerController.prepare], which resolves the resume point, the
     * offline copy and the caption tracks. That is one request more than the web screen makes, and it is the
     * price of `player/` not publishing the detail it fetched; both go through the same 50 MB HTTP cache and
     * the same cookies.
     *
     * The order matters and is not an accident: the category this video sits in is only in that payload, and
     * it is what `/history` files the progress under (`category_id`, which keeps the video inside its
     * continue-watching row instead of dropping it into "recently watched"). Waiting for the detail before
     * `prepare` therefore buys the right row on every heartbeat, including the first one.
     */
    private suspend fun runLoad(request: Load) {
        val videoId = request.videoId
        extras?.cancel()
        rowContext = null
        _ui.update {
            it.copy(
                videoId = videoId,
                detail = null,
                upNext = emptyList(),
                rowCategoryId = null,
                loading = true,
                message = null,
                unauthorized = false,
                ended = false,
                playerErrorCode = null,
                positionMs = 0,
                durationMs = 0,
                bufferedMs = 0,
                playing = false,
                textOptions = TrackChoices.textOptions(emptyList()),
                captionId = null,
                qualityOptions = listOf(QualityOption(null)),
                quality = QualityOption(null),
                notice = null,
            )
        }

        val detail = deps.video.video(videoId)
        when (val result = detail) {
            is ApiResult.Ok -> {
                val value = result.value
                rowContext = NextUp.rowContext(value)
                _ui.update { it.copy(detail = value, rowCategoryId = rowContext) }
            }

            is ApiResult.HttpError -> if (result.code == HTTP_NOT_FOUND) {
                _ui.update { it.copy(message = MESSAGE_GONE) }
            }

            ApiResult.Network -> Unit // the player's own failure, if any, is the message shown
            ApiResult.Unauthorized -> _ui.update { it.copy(unauthorized = true) }
        }

        // The row context is known now (or there is none, for a video in no list).
        val prepared = controller.prepare(
            videoId,
            categoryId = rowContext,
            startPositionMs = request.startMs,
            known = (detail as? ApiResult.Ok)?.value,
        )

        when (prepared) {
            is PlayerController.Prepared.Playing -> _ui.update {
                it.copy(loading = false, source = prepared.source, message = null)
            }

            is PlayerController.Prepared.Unavailable -> _ui.update {
                it.copy(
                    loading = false,
                    message = messageFor(prepared.error),
                    unauthorized = prepared.error is ApiResult.Unauthorized,
                )
            }
        }
        if (detail is ApiResult.Ok) loadExtras(videoId, rowContext)
        publishPosition()
    }

    /**
     * The row context's other cards and the household's lists, after playback has started — the web's
     * `extras()`, which also runs after the first frame and is allowed to fail silently.
     *
     * A failure leaves the rows empty rather than showing an error: up-next is an offer, not a promise, and the
     * video is already playing.
     */
    private fun loadExtras(videoId: String, categoryId: Long?) {
        extras = viewModelScope.launch {
            val categories = deps.feed.categories().getOrNull().orEmpty()
            if (_ui.value.videoId != videoId) return@launch
            if (categories.isNotEmpty()) _ui.update { it.copy(categories = categories) }
            if (categoryId == null) return@launch
            val candidates = deps.feed.categoryFeed(
                categoryId = categoryId,
                status = FeedRepository.STATUS_ACCEPTED,
                limit = NextUp.FETCH_LIMIT,
                after = videoId,
            ).getOrNull().orEmpty()
            if (candidates.isEmpty() || _ui.value.videoId != videoId) return@launch
            _ui.update { it.copy(upNext = NextUp.videos(candidates, videoId)) }
        }
    }

    /**
     * Mirrors the player's tracks into the two menus.
     *
     * The caption menu is the track list the player actually has — the side-loaded VTT tracks of
     * `GET /api/video/{id}/captions`, with the `Format.id` MediaSources set from the server's track key — so
     * picking an entry can always be applied. The quality menu is the heights the prepared manifest delivered.
     */
    private fun publishTracks(tracks: Tracks) {
        if (released) return
        val entries = ArrayList<TextEntry>()
        var selected: String? = null
        var heights = emptyList<Int>()
        for (group in tracks.groups) {
            when (group.type) {
                C.TRACK_TYPE_TEXT -> {
                    for (index in 0 until group.length) {
                        val format = group.getTrackFormat(index)
                        val id = format.id?.takeIf { it.isNotBlank() } ?: continue
                        val label = format.label?.takeIf { it.isNotBlank() }
                            ?: format.language?.takeIf { it.isNotBlank() }
                            ?: id
                        entries += TextEntry(TextOption(id, label), group.mediaTrackGroup, index)
                        if (group.isTrackSelected(index)) selected = id
                    }
                }

                C.TRACK_TYPE_VIDEO -> heights = heights + (0 until group.length).mapNotNull { index ->
                    group.getTrackFormat(index).height.takeIf { it > 0 }
                }
            }
        }
        textEntries = entries
        _ui.update {
            it.copy(
                textOptions = TrackChoices.textOptions(entries.map { entry -> entry.option }),
                captionId = selected,
                qualityOptions = TrackChoices.qualityOptions(heights),
                quality = TrackChoices.selectedQuality(controller.player.trackSelectionParameters.maxVideoHeight),
            )
        }
    }

    /** Samples the playhead; called on every state change and four times a second while playing. */
    private fun publishPosition() {
        if (released) return
        val player = controller.player
        val duration = player.duration.orZero()
        _ui.update {
            it.copy(
                positionMs = player.currentPosition.coerceAtLeast(0),
                durationMs = duration,
                bufferedMs = player.bufferedPosition.coerceAtLeast(0),
                playing = player.isPlaying,
            )
        }
    }

    companion object {
        /** How often the overlay's clock and scrubber are refreshed. */
        const val POSITION_TICK_MS = 500L

        /** Below one second of playback there is nothing worth remembering (`saveHistory`'s own guard). */

        private const val HTTP_NOT_FOUND = 404

        /** `Player.duration`'s `C.TIME_UNSET`, spelled out: "not known yet" is zero for the scrubber. */
        private fun Long.orZero(): Long = if (this == C.TIME_UNSET || this < 0) 0L else this

        private const val MESSAGE_GONE = "This video is not on the server any more."

        private const val MESSAGE_NETWORK = "Can't reach the server."
        private const val MESSAGE_UNAUTHORIZED = "Your session ended. Sign in again."

        /** The message a failure is shown with: the server's own words where it has any. */
        private fun messageFor(error: ApiResult<*>): String = when (error) {
            is ApiResult.Ok -> ""
            is ApiResult.HttpError -> if (error.code == HTTP_NOT_FOUND) MESSAGE_GONE else error.message
            ApiResult.Network -> MESSAGE_NETWORK
            ApiResult.Unauthorized -> MESSAGE_UNAUTHORIZED
        }

        /** The one-line confirmation under the chips, or the reason nothing was sent. */
        private fun noticeFor(result: ApiResult<*>, confirmation: String): String = when (result) {
            is ApiResult.Ok -> confirmation
            is ApiResult.HttpError -> "That did not go through: ${result.message}"
            ApiResult.Network -> "That did not go through: $MESSAGE_NETWORK"
            ApiResult.Unauthorized -> MESSAGE_UNAUTHORIZED
        }

        /** The factory for `viewModel(factory = …)`: one view model per back-stack entry, none global. */
        fun provider(
            deps: WatchDeps,
            context: Context,
            videoId: String,
            startMs: Long?,
        ): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return viewModelFactory {
                initializer { WatchViewModel(deps, appContext, videoId, startMs) }
            }
        }
    }
}
