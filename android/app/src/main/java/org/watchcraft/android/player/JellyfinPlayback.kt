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
 * A direct play that fails is asked for again as a transcode at the same position, which is what the web
 * player's "Try a lower quality" did by hand; when that fails too, [State.error] says so.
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
    private var transcoded = false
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

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && player.playbackState != Player.STATE_ENDED) report()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) ended()
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "playback error ${error.errorCodeName}", error)
            val id = itemId ?: return
            if (!transcoded) {
                transcoded = true
                val at = player.currentPosition.takeIf { it > 0 } ?: ((_state.value.play?.start_s ?: 0.0) * 1000).toLong()
                stopSession()
                scope.launch { open(id, startS = at / 1000.0, forceTranscode = true) }
                return
            }
            _state.update { it.copy(loading = false, error = "Jellyfin could not play this (${error.errorCodeName}).") }
        }
    }

    init {
        player.addListener(listener)
    }

    /** Starts [id], resuming where Jellyfin remembers unless [startS] says otherwise. */
    fun start(id: String, startS: Double? = null) {
        transcoded = false
        scope.launch { open(id, startS, forceTranscode = false) }
    }

    /** Try again after [State.error]: a transcode from where it stopped. */
    fun retry() {
        val id = itemId ?: return
        val at = player.currentPosition / 1000.0
        transcoded = true
        scope.launch { open(id, at, forceTranscode = true) }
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

    private suspend fun open(id: String, startS: Double?, forceTranscode: Boolean) {
        itemId = id
        countdown?.cancel()
        _state.value = State(loading = true)
        val body = JfPlayIn(caps = caps, start_s = startS, force_transcode = forceTranscode.takeIf { it })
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
        _state.value = State(loading = false, play = play, frameRate = play.video?.framerate)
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
    }
}
