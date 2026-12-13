package org.watchcraft.android.ui.jellyfin

import android.view.KeyEvent as AndroidKeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import org.watchcraft.android.app.DeviceClass
import org.watchcraft.android.data.JellyfinRepository
import org.watchcraft.android.player.JellyfinCaps
import org.watchcraft.android.player.JellyfinPlayback
import org.watchcraft.android.player.MediaHttp
import org.watchcraft.android.player.RefreshRate
import org.watchcraft.android.ui.theme.HubTheme
import org.watchcraft.android.ui.video.WatchDeps
import org.watchcraft.android.ui.video.WatchWindowEffects
import org.watchcraft.android.ui.video.findActivity

/**
 * The Marquee's player (N-19): a Jellyfin film or episode on the app's own Media3 player.
 *
 * It replaced the web page's `<video>`, which on the Chromecast played everything at 60 Hz inside the WebView's
 * compositor. Here the TV switches to the film's own refresh rate for as long as it plays ([RefreshRate]), the
 * video is tunneled, and Media3's controls handle the remote: OK or any arrow shows them, with seeking, audio and
 * subtitle tracks. Back hides the controls first, then leaves.
 */
@OptIn(UnstableApi::class)
@Composable
fun JellyfinPlayerScreen(
    itemId: String,
    startSeconds: Int?,
    deps: WatchDeps,
    jellyfin: JellyfinRepository,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val playback = remember(itemId) {
        JellyfinPlayback(
            context = context,
            repository = jellyfin,
            baseUrl = deps.http.baseUrl,
            caps = JellyfinCaps.of(context),
            deviceClass = deps.deviceClass,
            dataSourceFactory = MediaHttp.dataSourceFactory(deps.http.client, deps.config),
        ).also { it.start(itemId, startSeconds?.toDouble()) }
    }
    DisposableEffect(playback) { onDispose { playback.release() } }
    val state by playback.state.collectAsState()
    var view by remember { mutableStateOf<PlayerView?>(null) }
    var controlsShown by remember { mutableStateOf(true) }

    WatchWindowEffects(phone = deps.deviceClass != DeviceClass.TV)
    if (deps.deviceClass == DeviceClass.TV) MatchRefreshRate(state.frameRate)

    BackHandler {
        when {
            state.nextIn != null -> playback.cancelNext()
            view?.isControllerFullyVisible == true -> view?.hideController()
            else -> onExit()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                val ok = event.key.nativeKeyCode.let {
                    it == AndroidKeyEvent.KEYCODE_DPAD_CENTER || it == AndroidKeyEvent.KEYCODE_ENTER
                }
                when {
                    !ok || event.type != KeyEventType.KeyUp -> false
                    state.nextIn != null -> { playback.playNext(); true }
                    state.error != null -> { playback.retry(); true }
                    else -> false
                }
            },
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = playback.player
                    useController = true
                    controllerShowTimeoutMs = CONTROLS_MS
                    setShowSubtitleButton(true)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    keepScreenOn = true
                    isFocusable = true
                    isFocusableInTouchMode = true
                    setControllerVisibilityListener(
                        PlayerView.ControllerVisibilityListener { visibility -> controlsShown = visibility == android.view.View.VISIBLE },
                    )
                    post { requestFocus() }
                    view = this
                }
            },
            update = { v -> if (v.player !== playback.player) v.player = playback.player },
            modifier = Modifier.fillMaxSize(),
        )

        val play = state.play
        if (controlsShown && play != null) {
            Text(
                text = title(play.item),
                style = HubTheme.typography.titleLarge,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .background(Color(0xAA000000))
                    .padding(horizontal = 32.dp, vertical = 20.dp),
            )
        }

        if (state.loading) {
            CircularProgressIndicator(color = HubTheme.colors.accent, modifier = Modifier.align(Alignment.Center))
        }

        state.error?.let { message ->
            Notice(message, "OK to try again · Back to leave", Modifier.align(Alignment.Center))
        }

        val next = play?.next
        val left = state.nextIn
        if (next != null && left != null) {
            Notice(
                "Next: ${title(next)} in $left s",
                "OK to play now · Back to stay",
                Modifier.align(Alignment.BottomEnd).padding(48.dp),
            )
        }
    }
}

/** A short message over the video: what happened, and which key does what. */
@Composable
private fun Notice(text: String, hint: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(Color(0xDD000000), RoundedCornerShape(12.dp))
            .padding(horizontal = 28.dp, vertical = 20.dp),
    ) {
        Text(text, style = HubTheme.typography.titleMedium, color = Color.White)
        Text(hint, style = HubTheme.typography.bodyMedium, color = Color(0xCCFFFFFF), modifier = Modifier.padding(top = 6.dp))
    }
}

private fun title(item: org.watchcraft.android.model.JfItem): String =
    if (item.type == "Episode") {
        "${item.series_name.orEmpty()} · S${item.season ?: "?"}E${item.episode ?: "?"} · ${item.name}"
    } else {
        item.name
    }

/**
 * Switches the display to the film's refresh rate while this screen shows, and back when it leaves.
 *
 * `preferredDisplayModeId` is the window's own request, so leaving the screen (or the app) drops it and the TV
 * returns to its usual mode by itself; the explicit restore only makes that immediate.
 */
@Composable
private fun MatchRefreshRate(fps: Double?) {
    val activity = LocalContext.current.findActivity() ?: return
    val window = activity.window
    DisposableEffect(window) {
        val before = window.attributes.preferredDisplayModeId
        onDispose { window.setMode(before) }
    }
    LaunchedEffect(fps) {
        val display = androidx.core.content.ContextCompat.getDisplayOrDefault(activity)
        val current = display.mode.let { RefreshRate.Mode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
        val modes = display.supportedModes.map { RefreshRate.Mode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
        val target = RefreshRate.pick(modes, current, fps) ?: return@LaunchedEffect
        android.util.Log.i("HubMarquee", "fps $fps: display ${current.refreshRate} Hz -> ${target.refreshRate} Hz")
        window.setMode(target.id)
    }
}

private fun android.view.Window.setMode(id: Int) {
    val params: WindowManager.LayoutParams = attributes
    if (params.preferredDisplayModeId == id) return
    params.preferredDisplayModeId = id
    attributes = params
}

/** How long the controls stay up without a key press. */
private const val CONTROLS_MS = 4_000
