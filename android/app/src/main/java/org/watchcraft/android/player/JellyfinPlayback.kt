package org.watchcraft.android.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import org.watchcraft.android.app.DeviceClass
import org.watchcraft.android.data.JellyfinRepository
import org.watchcraft.android.model.JfCaps
import org.watchcraft.android.model.JfItem
import org.watchcraft.android.model.JfPlay
import org.watchcraft.android.model.JfPlayIn
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.JfProgressIn

/**
 * The Marquee's player core: one Jellyfin title on Media3, its session's heartbeat, and the frame rate the TV
 * should switch to.
 *
 * The server decides the stream (`POST /api/jellyfin/items/{id}/play`): a direct-played file or an HLS
 * transcode, both proxied, so the Hub's session cookie is all a request needs ([MediaHttp]). Audio and in-file
 * subtitle tracks are switched by Media3 inside the file; only external subtitle files are side-loaded.
 *
 * A stream that fails — or that draws no first frame at all — is asked for again at the same position as the
 * plainest stream the server can send ([JfCaps.compatible]: H.264 and AAC in MPEG-TS). Asking again with the same
 * caps was no fallback at all: on 2026-12-13 one episode was served as HEVC five times, never started, and
 * played at once in the official Jellyfin app, which takes MPEG-TS. When the compatible stream fails too,
 * [State.error] says so.
 */
@OptIn(UnstableApi::class)
class JellyfinPlayback(
    context: Context,
    private val repository: JellyfinRepository,
    private val baseUrl: HttpUrl,
    private val caps: JfCaps,
    deviceClass: DeviceClass,
    dataSourceFactory: DataSource.Factory,
) {
    data class State(
        val loading: Boolean = true,
        val play: JfPlay? = null,
        /** The frame rate of what is playing, once known: from the stream itself, else from Jellyfin. */
        val frameRate: Double? = null,
        val error: String? = null,
        /** Counts down to the next episode after one ends; `null` when nothing is queued. */
        val nextIn: Int? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var itemId: String? = null
    /** The current attempt asks for [JfCaps.compatible]: nothing plainer is left to try. */
    private var compatible = false
    /** The current stream has drawn its first frame, so [watchdog] can stand down. */
    private var firstFrame = false
    private var watchdog: Job? = null
    private var heartbeat: Job? = null
    private var countdown: Job? = null
    private var released = false

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
        .apply {
            if (deviceClass == DeviceClass.TV) {
                setTrackSelector(
                    DefaultTrackSelector(
                        context,
                        DefaultTrackSelector.Parameters.DEFAULT.buildUpon().setTunnelingEnabled(true).build(),
                    ),
                )
                setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            }
        }
        .build()
        .apply {
            setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
        }

    private val listener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            val rate = player.videoFormat?.frameRate?.takeIf { it > 0f }?.toDouble() ?: return
            _state.update { it.copy(frameRate = rate) }
        }

        override fun onRenderedFirstFrame() {
            firstFrame = true
            watchdog?.cancel()
            _state.update { it.copy(loading = false) }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && player.playbackState != Player.STATE_ENDED) report()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) ended()
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "playback error ${error.errorCodeName} on ${describe()}", error)
            val message = "Jellyfin could not play this (${error.errorCodeName})."
            // A failure the device causes itself is worth the compatible stream; one that no stream would fix
            // (a deleted item, a refused token) is shown at once, and OK then asks for the plain one by hand.
            if (compatible || shouldFallBack(error.errorCode)) fail(message)
            else _state.update { it.copy(loading = false, error = message) }
        }
    }

    init {
        player.addListener(listener)
    }

    /** Starts [id], resuming where Jellyfin remembers unless [startS] says otherwise. */
    fun start(id: String, startS: Double? = null) {
        compatible = false
        scope.launch { open(id, startS) }
    }

    /**
     * Try again after [State.error]: the compatible stream from where it stopped.
     *
     * This is also what a failure that got no fallback of its own (see [shouldFallBack]) gets from the
     * remote's OK: the press has to change something, and the plain stream is the one thing left.
     */
    fun retry() {
        val id = itemId ?: return
        val at = player.currentPosition / 1000.0
        compatible = true
        scope.launch { open(id, at) }
    }

    /** Play the queued next episode now instead of waiting for the countdown. */
    fun playNext() {
        val next = _state.value.play?.next ?: return
        countdown?.cancel()
        stopSession()
        start(next.id, startS = 0.0)
    }

    /** Stay on the finished episode: the countdown stops. */
    fun cancelNext() {
        countdown?.cancel()
        _state.update { it.copy(nextIn = null) }
    }

    private suspend fun open(id: String, startS: Double?) {
        itemId = id
        countdown?.cancel()
        watchdog?.cancel()
        _state.value = State(loading = true)
        val body = JfPlayIn(
            caps = if (compatible) caps.compatible() else caps,
            start_s = startS,
            force_transcode = compatible.takeIf { it },
        )
        when (val result = repository.play(id, body)) {
            is ApiResult.Ok -> load(result.value)
            else -> _state.value = State(loading = false, error = "Jellyfin could not start this.")
        }
    }

    private fun load(play: JfPlay) {
        val uri = Uri.parse(baseUrl.resolve(play.url).toString())
        val subtitles = play.subtitles
            .filter { it.external == true && it.url != null && it.burned != true }
            .map { track ->
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(baseUrl.resolve(track.url!!).toString()))
                    .setMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage(track.lang)
                    .setLabel(track.label)
                    .setSelectionFlags(if (track.index == play.subtitle_index) C.SELECTION_FLAG_DEFAULT else 0)
                    .build()
            }
        val item = MediaItem.Builder()
            .setUri(uri)
            .setMimeType(if (play.kind == KIND_HLS) MimeTypes.APPLICATION_M3U8 else null)
            .setSubtitleConfigurations(subtitles)
            .build()
        player.setMediaItem(item, (play.start_s * 1000).toLong())
        player.prepare()
        player.playWhenReady = true
        firstFrame = false
        // The spinner stays up until a frame is on screen. A stream that never gets there reports no error at
        // all — the player simply sits at position 0 — which is the case [watchdog] exists for.
        _state.value = State(loading = true, play = play, frameRate = play.video?.framerate)
        Log.i(TAG, "playing ${play.item.id} as ${play.method}/${play.kind} ${play.transcode_reasons}")
        watchdog?.cancel()
        watchdog = scope.launch {
            delay(START_MS)
            if (!firstFrame) fail("Jellyfin's stream did not start.")
        }
        heartbeat?.cancel()
        heartbeat = scope.launch {
            while (isActive) {
                delay(HEARTBEAT_MS)
                if (player.isPlaying) report()
            }
        }
    }

    private fun report(event: String = JfProgressIn.EVENT_PROGRESS) {
        val session = _state.value.play?.session ?: return
        val at = player.currentPosition / 1000.0
        val paused = !player.isPlaying
        scope.launch { repository.progress(session, at, paused, event) }
    }

    private fun ended() {
        val play = _state.value.play ?: return
        report(JfProgressIn.EVENT_STOPPED)
        heartbeat?.cancel()
        watchdog?.cancel()
        val next: JfItem = play.next ?: return
        countdown = scope.launch {
            for (left in NEXT_COUNTDOWN_S downTo 1) {
                _state.update { it.copy(nextIn = left) }
                delay(1_000)
            }
            _state.update { it.copy(nextIn = null) }
            start(next.id, startS = 0.0)
        }
    }

    /** Ends this session on the server, which frees a transcode; the player keeps its item. */
    private fun stopSession() {
        heartbeat?.cancel()
        if (player.playbackState != Player.STATE_ENDED) report(JfProgressIn.EVENT_STOPPED)
    }

    /**
     * The current stream cannot be used: ask for the compatible one from the same position, or show [reason].
     *
     * One step only. Looping here would keep a TV that cannot play an item grinding transcodes on the server,
     * which is what five attempts at one episode did on 2026-12-13.
     */
    private fun fail(reason: String) {
        val id = itemId ?: return
        watchdog?.cancel()
        if (!compatible) {
            compatible = true
            Log.w(TAG, "$reason Asking for H.264/AAC in MPEG-TS instead.")
            // Before the first frame `currentPosition` is 0; the resume point is then still the right answer.
            val at = player.currentPosition.takeIf { it > 0 } ?: ((_state.value.play?.start_s ?: 0.0) * 1000).toLong()
            stopSession()
            scope.launch { open(id, startS = at / 1000.0) }
            return
        }
        _state.update { it.copy(loading = false, error = reason) }
    }

    /** What is playing, for the log line that has to explain a failure after the fact. */
    private fun describe(): String {
        val play = _state.value.play ?: return "no stream"
        val reasons = play.transcode_reasons.ifEmpty { listOf("none") }
        return "${play.method}/${play.kind} from ${play.start_s}s, reasons $reasons"
    }

    /** The screen is gone: report the stop (with a short grace, as the watch player does), then free everything. */
    fun release() {
        if (released) return
        released = true
        val session = _state.value.play?.session
        val at = player.currentPosition / 1000.0
        val finished = player.playbackState == Player.STATE_ENDED
        player.removeListener(listener)
        player.release()
        heartbeat?.cancel()
        watchdog?.cancel()
        countdown?.cancel()
        scope.launch {
            if (session != null && !finished) {
                withContext(NonCancellable) {
                    withTimeoutOrNull(FLUSH_MS) { repository.progress(session, at, true, JfProgressIn.EVENT_STOPPED) }
                }
            }
            scope.cancel()
        }
    }

    companion object {
        private const val TAG = "HubMarquee"
        private const val KIND_HLS = "hls"
        private const val HEARTBEAT_MS = 10_000L
        private const val NEXT_COUNTDOWN_S = 10
        private const val FLUSH_MS = 5_000L

        /**
         * How long a stream may take to draw its first frame before it counts as failed.
         *
         * A cold NVENC transcode on this server reaches the TV in about five seconds, and a black screen for
         * twenty is already longer than anyone waits before pressing Back — which reports the stop at position
         * zero and says nothing about why.
         */
        private const val START_MS = 20_000L

        /**
         * Whether a failure with [errorCode] is one the stream itself causes, so another stream may fix it.
         *
         * The four families a different codec and container can answer:
         * `2000..2008` is IO (`ERROR_CODE_IO_UNSPECIFIED` through `ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE`)
         * — on this path the request that fails is Jellyfin's HLS endpoint, and a different transcode is a
         * different endpoint; `3001..3004` is parsing (`ERROR_CODE_PARSING_CONTAINER_MALFORMED` through
         * `ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED`); `4001..4005` is the video decoder refusing the codec or
         * choking on it (`ERROR_CODE_DECODER_INIT_FAILED` through `ERROR_CODE_DECODING_FORMAT_UNSUPPORTED`);
         * and `5001..5004` is an audio track that cannot be opened or written, which is the AC-3 that the
         * compatible stream replaces with AAC stereo.
         *
         * `4006` (`ERROR_CODE_DECODING_RESOURCES_RECLAIMED`) is deliberately outside: the decoder was taken
         * away under memory pressure and the same stream is what should resume. Everything else — an unknown
         * error, DRM — would fail the same way whatever was sent.
         */
        fun shouldFallBack(errorCode: Int): Boolean =
            errorCode in 2000..2008 || errorCode in 3001..3004 ||
                errorCode in 4001..4005 || errorCode in 5001..5004
    }
}
