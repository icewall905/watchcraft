package org.watchcraft.android.player

import android.app.PendingIntent
import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import android.os.SystemClock
import android.util.Log
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.watchcraft.android.app.DeviceClass
import org.watchcraft.android.data.HistoryRepository
import org.watchcraft.android.data.VideoRepository
import org.watchcraft.android.model.CaptionTrack
import org.watchcraft.android.model.VideoDetail
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.HubHttpClient
import org.watchcraft.android.net.HubHttpConfig
import org.watchcraft.android.net.getOrNull
import androidx.media3.common.util.UnstableApi

/**
 * The Media3 player core: one `ExoPlayer` per Activity, the sources it plays, the progress it reports and
 * the SponsorBlock segments it cuts.
 *
 * There is no UI here on purpose — N-16 owns `ui/video`. What a screen needs is small:
 *
 * ```kotlin
 * val controller = PlayerController(context, http, config, historyRepo, videoRepo, deviceClass, { playerSettings })
 * playerView.player = controller.player          // the one surface; tunneling needs no special view
 * lifecycleScope.launch { controller.prepare(videoId, categoryId, startPositionMs = null) }
 * lifecycleScope.launch { controller.state.collect { /* quality badge, error card, skip prompt */ } }
 * // in onStop / onDestroy
 * controller.stop(); controller.release()
 * ```
 *
 * ### What it does about the hard parts
 *
 * - **Source ladder.** [MediaSourceFactory] picks offline → DASH → progressive; a `PlaybackException` whose
 *   code is IO or parsing steps down one rung and resumes at the position the failure happened
 *   (`onPlayerError`), rather than dropping the viewer out of the video. When the ladder runs out the code
 *   lands in [State.errorCode] for the screen to explain.
 * - **Resume.** The start position comes from `VideoDetail.history` through [ResumePoint]: under five
 *   seconds is the beginning, a finished video is the beginning. `GET /api/video/{id}` is the payload that
 *   carries it, because `GET /api/history/{id}` was never part of the native API surface (N-05).
 * - **Progress.** [ProgressReporter] posts every 10 s while playing and once more on pause, on stop and at
 *   the end. Every report is tied to this controller's scope, which [release] cancels — a report cannot
 *   outlive the player it reads, and only one is ever on the wire.
 * - **Cookies.** Media requests go through Media3's `OkHttpDataSource` over the same [HubHttpClient] the API
 *   uses — one connection pool, cache and TLS session — and [MediaHttp] still stamps the session cookie and
 *   `X-Profile-Id` onto each request from the same `CookieStore`, per request, for the Hub's origin only.
 * - **TV.** Tunneling is enabled for [DeviceClass.TV] together with [C.VIDEO_SCALING_MODE_SCALE_TO_FIT],
 *   which Media3 requires for a tunneled surface. Both are set before the player is built; a device that
 *   cannot tunnel simply ignores it ([ExoPlayer.isTunnelingEnabled] says which happened).
 * - **Remote keys.** A [MediaSession] is attached for the life of the controller, so the TV remote's
 *   play/pause reaches the player even before N-18 adds a foreground service.
 *
 * ### Threading
 *
 * Build it, and call everything on it, from the main thread: `ExoPlayer` and `MediaSession` require it, and
 * the controller's scope is `Dispatchers.Main.immediate`. [prepare] suspends only for its two network
 * reads, so it can be awaited from a `viewModelScope`.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerController(
    context: Context,
    http: HubHttpClient,
    private val config: HubHttpConfig,
    private val videoRepository: VideoRepository,
    private val historyRepository: HistoryRepository,
    private val deviceClass: DeviceClass,
    private val settings: () -> PlayerSettings = { PlayerSettings() },
    private val sessionActivity: PendingIntent? = null,
    dataSourceFactory: DataSource.Factory = MediaHttp.dataSourceFactory(http.client, config),
) {
    /** One playing source plus everything needed to report on it and to step down from it. */
    private data class Current(
        val videoId: String,
        val categoryId: Long?,
        val startMs: Long,
        val source: PlaybackSource,
        val captions: List<CaptionTrack> = emptyList(),
    )

    /** What the screen draws around the player; nothing here is a Media3 type. */
    data class State(
        /** The video now loaded, `null` before the first [prepare]. */
        val videoId: String? = null,
        /** Which rung of the ladder is playing — N-16 shows "Basic" when it is not [PlaybackSource.Dash]. */
        val source: PlaybackSource? = null,
        /** The prepared SponsorBlock segments, sorted, `off` and too-short ones already dropped. */
        val segments: List<SponsorSkipper.Segment> = emptyList(),
        /** A segment the household asked to be prompted about; clear it with [acceptAsk]/[dismissAsk]. */
        val ask: SponsorSkipper.Segment? = null,
        /** `PlaybackException.errorCode` once nothing is left to try, `null` while playing or retrying. */
        val errorCode: Int? = null,
    )

    /** The outcome of [prepare]: either the player is starting, or the video cannot be played at all. */
    sealed interface Prepared {
        /** Preparing [source], resuming at [startPositionMs]. */
        data class Playing(val source: PlaybackSource, val startPositionMs: Long) : Prepared

        /**
         * The video itself could not be loaded — `ApiResult.HttpError(404, …)` for a deleted video, or no
         * answer at all. The screen shows its error state; nothing was attached to the player.
         */
        data class Unavailable(val error: ApiResult<VideoDetail>) : Prepared
    }

    // Declaration order is initialisation order: everything the player is built from comes before it, and
    // the coroutines that read the player start last, in init.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val sources = MediaSourceFactory(http.baseUrl, deviceClass, settings)

    private val mediaSources = MediaSources(http.baseUrl, dataSourceFactory, settings)

    private val skipper = SponsorSkipper()

    private val warmer = PlaybackWarmer.forClient(http.client, sources, scope)

    /** `uptimeMillis` of the last [prepare], for the `HubPlay` timing lines. */
    private var preparedAt = 0L

    private val _state = MutableStateFlow(State())

    /** Screen-facing state; see [State]. */
    val state: StateFlow<State> = _state.asStateFlow()

    private val reporter = ProgressReporter(
        scope = scope,
        save = { body -> historyRepository.save(body) },
        snapshot = {
            ProgressReporter.Snapshot(
                positionMs = player.currentPosition,
                // C.TIME_UNSET is "not known yet", which is a duration of zero for the server's row.
                durationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L,
                playing = player.isPlaying,
            )
        },
    )

    private val listener = object : Player.Listener {
        /**
         * Reports on a pause, not on every stall.
         *
         * `isPlaying` also goes false while a buffer refills, and a rebuffering TV would then post a
         * heartbeat every second or two. `playWhenReady` only changes when the viewer, the system or an
         * audio-focus loss actually pauses, which is what the web player's `onpause` handler is.
         */
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && player.playbackState != Player.STATE_ENDED) reporter.pause()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) reporter.finish()
        }

        override fun onRenderedFirstFrame() {
            Log.d(TIMING_TAG, "first frame +${SystemClock.uptimeMillis() - preparedAt} ms")
        }

        override fun onPlayerError(error: PlaybackException) {
            onPlaybackError(error)
        }
    }

    /** The player to attach to a `PlayerView` (phone) or a `TvPlayerView` (TV). */
    val player: ExoPlayer = buildPlayer(context)

    /**
     * Remote play/pause keys. Not a foreground service — that arrives with N-18's `PlaybackService`; this is
     * enough for a remote that talks to the running player, which is what the ticket asks for.
     */
    private val mediaSession: MediaSession = MediaSession.Builder(context, player)
        .apply { sessionActivity?.let { setSessionActivity(it) } }
        .build()

    private var current: Current? = null
    private var extras: Job? = null
    private var released = false
    private var ticker: Job? = null

    init {
        // Started last, so the loop cannot read a half-built player: its first statement is the delay.
        ticker = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                if (!player.isPlaying) continue
                when (val action = skipper.at(player.currentPosition)) {
                    is SponsorSkipper.Action.Skip -> player.seekTo(action.segment.endMs)
                    is SponsorSkipper.Action.Ask -> _state.update { it.copy(ask = action.segment) }
                    null -> Unit
                }
            }
        }
    }

    /**
     * Loads [videoId] and starts playing it.
     *
     * The offline copy, the resume position and the caption tracks are resolved here and then handed to
     * [MediaSourceFactory] and [MediaSources]; a failure to get the video at all comes back as
     * [Prepared.Unavailable] instead of an exception, so a screen can show the server's own message.
     *
     * @param categoryId the list the video is being watched from: it rides along to `POST /api/history` as
     *   `category_id`, which is how the server keeps continue-watching inside the right row.
     * @param startPositionMs overrides the remembered position — "restart" or "resume from here" from N-16.
     * @param known the detail the caller already read for this video: the watch screen reads it for its own
     *   panel first, and asking the server again cost a second round trip before the first frame.
     */
    suspend fun prepare(
        videoId: String,
        categoryId: Long? = null,
        startPositionMs: Long? = null,
        known: VideoDetail? = null,
    ): Prepared {
        preparedAt = SystemClock.uptimeMillis()
        Log.d(TIMING_TAG, "prepare $videoId")
        // Only fetched when the household actually wants captions: with the default (off) there is no track
        // to select, and waiting for a list nobody asked for would only delay the first frame.
        val wantedCaptions = !settings().captionsLanguage.isNullOrBlank()
        val captionsJob = if (wantedCaptions) {
            scope.async { videoRepository.captions(videoId).getOrNull().orEmpty() }
        } else {
            null
        }

        val detail = known?.let { ApiResult.Ok(it) } ?: videoRepository.video(videoId)
        if (detail !is ApiResult.Ok) {
            _state.value = State(videoId = videoId)
            captionsJob?.cancel()
            return Prepared.Unavailable(detail)
        }

        val video = detail.value
        Log.d(TIMING_TAG, "detail +${SystemClock.uptimeMillis() - preparedAt} ms")
        // The track list is in flight next to the detail read; if it is slow the video still starts, and the
        // caption is simply not pre-selected for this one.
        val captions = captionsJob?.let { job -> withTimeoutOrNull(CAPTIONS_BUDGET_MS) { job.await() } }.orEmpty()

        val startMs = startPositionMs
            ?: ResumePoint.of(video.history?.position_s, video.history?.finished == true)
        val source = sources.first(videoId, offline = video.hasOfflineCopy())

        current = Current(videoId, categoryId, startMs, source, captions)
        skipper.clear()
        _state.value = State(videoId = videoId, source = source)
        reporter.start(videoId, categoryId)
        load(source, startMs, captions)
        loadExtras(videoId)
        return Prepared.Playing(source, startMs)
    }

    /** Play, or resume after [pause]. */
    fun play() {
        player.play()
    }

    /** Pause and report the position immediately, like the web player's `onpause`. */
    fun pause() {
        player.pause()
        reporter.pause()
    }

    /** Seek within the current video (the overlay's ±10 s and the scrub bar). */
    fun seekTo(positionMs: Long) {
        player.seekTo(positionMs)
    }

    /**
     * The screen is going away but the player may come back — an Activity's `onStop`.
     *
     * Pauses and flushes the last position; it does not release anything, so a rotation or a trip to the
     * launcher keeps the player and lets the next `onStart` resume from where it was.
     */
    fun stop() {
        reporter.stop()
        player.pause()
    }

    /** Accept a prompted skip: jump to the end of the segment. */
    fun acceptAsk() {
        val segment = _state.value.ask ?: return
        player.seekTo(segment.endMs)
        _state.update { it.copy(ask = null) }
    }

    /** Keep watching through a prompted segment. */
    fun dismissAsk() {
        _state.update { it.copy(ask = null) }
    }

    /**
     * Prefetches [videoId]'s manifest so a press of play starts without the server's extraction.
     *
     * Fire and forget: no suspension, no result. N-13 calls it for the hero and the first card of each row;
     * the throttling lives in [PlaybackWarmer].
     */
    fun warm(videoId: String) {
        warmer.warm(videoId)
    }

    /**
     * Releases the player, the session and everything running on its behalf. Idempotent; nothing on this
     * controller may be used afterwards.
     *
     * The last progress save is the one thing that outlives the player by a moment, and deliberately so: the
     * reporter's final report is taken from the player *here*, before it is released, and its write is given
     * [RELEASE_FLUSH_TIMEOUT_MS] to reach the server on this controller's own scope. Without it, backing out of a
     * video lost up to a heartbeat of position — precisely what resume reads next time (see
     * [ProgressReporter.release]). Nothing is left running after that wait: a completed flush cancels the scope
     * immediately, and a failed one is cancelled at the timeout.
     */
    fun release() {
        if (released) return
        released = true
        player.removeListener(listener)
        // First, while the player can still answer: the body comes from the snapshot the reporter takes now.
        val flush = reporter.release()
        warmer.release()
        ticker?.cancel()
        ticker = null
        extras?.cancel()
        extras = null
        mediaSession.release()
        player.release()
        current = null
        if (flush == null) {
            scope.cancel()
        } else {
            scope.launch {
                withTimeoutOrNull(RELEASE_FLUSH_TIMEOUT_MS) { flush.join() }
                scope.cancel()
            }
        }
    }

    /** Attaches [source], starts at [startMs] and begins playing. */
    private fun load(source: PlaybackSource, startMs: Long, captions: List<CaptionTrack>) {
        player.setMediaItem(mediaSources.of(source, captions), startMs)
        player.prepare()
        player.playWhenReady = true
        _state.update { it.copy(source = source, errorCode = null, segments = skipper.segments()) }
    }

    /**
     * Side data, after playback has started (the web player's `extras()`): segments first, since they are
     * the ones that change what the viewer sees, and only for the video still playing.
     */
    private fun loadExtras(videoId: String) {
        extras?.cancel()
        extras = scope.launch {
            val segments = videoRepository.sponsorblock(videoId).getOrNull().orEmpty()
            if (current?.videoId != videoId) return@launch
            skipper.prepare(segments, settings().sponsorBlock)
            _state.update { it.copy(segments = skipper.segments()) }
        }
    }

    /**
     * Steps down the ladder when a source fails, resuming where the failure happened.
     *
     * Resuming matters: a manifest that fails 40 minutes in must not send the viewer back to the start.
     * When there is nothing left to try, the exception's code is published and the screen takes over.
     */
    private fun onPlaybackError(error: PlaybackException) {
        val playing = current
        val next = playing?.let { sources.after(it.source) }
        if (playing != null && next != null && sources.shouldFallBack(error.errorCode)) {
            // `currentPosition` is 0 before the first frame; the resume point is then still the right answer.
            val at = player.currentPosition.takeIf { it > 0 } ?: playing.startMs
            current = playing.copy(source = next, startMs = at)
            load(next, at, playing.captions)
            return
        }
        _state.update { it.copy(errorCode = error.errorCode) }
    }

    /** Whether this video has a finished offline copy the server can hand back from `/api/video/{id}/file`. */
    private fun VideoDetail.hasOfflineCopy(): Boolean =
        download?.status == DOWNLOAD_DONE || offline == true

    /**
     * The player itself.
     *
     * A television gets tunneling and `SCALE_TO_FIT`, which Media3 requires for a tunneled surface; without
     * the scaling mode the tunneling request is ignored. Audio focus is claimed so a second player cannot
     * talk over this one.
     */
    private fun buildPlayer(context: Context): ExoPlayer {
        val builder = ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSources.factory)
            .setLoadControl(startSoonLoadControl())
        if (deviceClass == DeviceClass.TV) {
            val parameters = DefaultTrackSelector.Parameters.DEFAULT.buildUpon()
                .setTunnelingEnabled(true)
                .build()
            builder.setTrackSelector(DefaultTrackSelector(context, parameters))
            builder.setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
        }
        return builder.build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            addListener(listener)
        }
    }

    /**
     * Media3's default waits for 2.5 s of media before the first frame (5 s after a stall). On the LAN the
     * Hub's proxy fills a second in a fraction of that, so the start waits for one second and a refill for two;
     * the long-term buffer targets stay Media3's own.
     */
    private fun startSoonLoadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
            DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
            START_BUFFER_MS,
            REBUFFER_MS,
        )
        .build()

    companion object {
        /** `adb logcat -s HubPlay`: prepare, detail and first-frame times of each start. */
        private const val TIMING_TAG = "HubPlay"

        /** Media buffered before the first frame; Media3's default is 2.5 s. */
        const val START_BUFFER_MS = 1_000

        /** Media buffered before playing again after a stall; Media3's default is 5 s. */
        const val REBUFFER_MS = 2_000

        /** How often the SponsorBlock ticker looks at the playhead. */
        const val TICK_MS = 250L

        /**
         * How long the final progress write may outlive the player.
         *
         * Bounded on purpose: [release] is called from `onCleared` and from a composition's disposal, so this is
         * the only thing still running when the screen is gone. Five seconds is several times a heartbeat's worth
         * of work on the LAN and well inside the OkHttp timeouts the write itself has.
         */
        const val RELEASE_FLUSH_TIMEOUT_MS = 5_000L

        /**
         * How long [prepare] waits for the caption list before starting anyway.
         *
         * Captions are a nicety; the video starting is not. The request keeps running in the background and
         * its result is dropped, which is the same trade the web player makes by attaching tracks after the
         * first frame.
         */
        const val CAPTIONS_BUDGET_MS = 1_500L

        /** `VideoDetail.download.status` for a copy that is complete and playable. */
        private const val DOWNLOAD_DONE = "done"
    }
}
