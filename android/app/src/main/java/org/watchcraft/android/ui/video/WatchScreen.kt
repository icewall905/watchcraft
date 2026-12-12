package org.watchcraft.android.ui.video

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import org.watchcraft.android.app.DeviceClass
import org.watchcraft.android.model.Category
import org.watchcraft.android.ui.common.ErrorState
import org.watchcraft.android.ui.common.HubThumb
import org.watchcraft.android.ui.common.toCardModel
import org.watchcraft.android.ui.common.HubMetrics
import org.watchcraft.android.ui.theme.HubTheme

/*
 * N-16 — the watch screen's key map, which is the ticket's acceptance line. Every row is produced by
 * `WatchKeys.action` (`WatchKey.kt`) and unit-tested in `WatchKeyTest`; this table is the one the reviewer
 * checks against "all remote keys (DPAD, media keys, Back hides overlay then exits)".
 *
 *  | key                            | overlay hidden (surface focused) | overlay shown (controls)                 |
 *  |--------------------------------|----------------------------------|------------------------------------------|
 *  | DPAD CENTER / ENTER            | play / pause                     | the focused control (not ours)           |
 *  | DPAD LEFT                      | −10 s, overlay appears           | −10 s — unless the scrubber is focused   |
 *  | DPAD RIGHT                     | +10 s, overlay appears           | +10 s — unless the scrubber is focused   |
 *  | DPAD UP / DOWN                 | overlay appears                  | focus traversal (Compose's)              |
 *  | MEDIA PLAY/PAUSE, HEADSETHOOK  | play / pause                     | play / pause                             |
 *  | MEDIA FAST FORWARD             | +30 s                            | +30 s                                    |
 *  | MEDIA REWIND                   | −30 s                            | −30 s                                    |
 *  | MEDIA NEXT                     | first up-next card               | first up-next card                       |
 *  | MEDIA PREVIOUS                 | restart at 0:00                  | restart at 0:00                          |
 *  | BACK                           | leave the screen (the shell pops)| close menu → close details → hide overlay|
 *
 * ### How the two "kinds" of Left/Right are kept apart
 *
 * The player-wide ±10 s lives in the **bubble** phase of this screen's root (`Modifier.onKeyEvent`), and the
 * scrubber's fine ±5 s lives in the bubble phase of the scrubber's own node. Compose walks a key event from
 * the focused node up to its ancestors and stops at the first node that consumes it, so a focused scrubber
 * scrubs and a focused button seeks, with no flag, no "who has priority" branch and no chance of both. The
 * media keys — which must work even with nothing focused — are the only ones taken in the capture phase
 * (`onPreviewKeyEvent`), where they cannot be swallowed by a focused button.
 *
 * ### Back
 *
 * One `BackHandler`, enabled while there is something to dismiss, so Back is: menu → details → overlay →
 * *disabled*, at which point the shell's own BackHandler pops the route and the screen exits — exactly
 * "hides the overlay then exits", and with the guard's registration order the shell describes.
 */

/**
 * The watch screen: a fullscreen Media3 surface with the TV controls over it, the detail panel, and the end
 * card that autoplays the next card of the row the video came from.
 *
 * ### Where it is drawn
 *
 * `HubNavHost` draws it at `Patterns.Watch` with the container's dependencies (`WatchDeps`), and `HubShell` draws a
 * `Route.Watch` destination *without* the header, the rail and the bottom bar — the player hides the system bars and
 * takes the whole content area, because a header over a video is wrong at ten feet.
 *
 * ### What it owns
 *
 * - **The player.** Through [WatchViewModel], which creates one [org.watchcraft.android.player.PlayerController]
 *   per back-stack entry, releases it when the entry dies, and stops it when this screen leaves the foreground.
 * - **The keys.** See the table above; nothing else in the app maps D-pad keys for playback.
 * - **The window.** [WatchWindowEffects]: screen on, bars hidden, PiP armed on a phone.
 * - **Progress.** Not here: the controller's `ProgressReporter` saves every 10 s and on pause/stop, and the
 *   screen's job is only to make sure `stop()` happens (lifecycle, disposal).
 *
 * @param startSeconds the route's `t`, which overrides the remembered position for the first load.
 * @param onVideoChanged called when the screen starts playing another video in place (autoplay, a next-up
 *   card): the host may keep the route in step. Optional — the screen is self-contained without it.
 * @param onSignIn offered by the error state when a `401` ends the session (N-24 owns where it goes).
 */
@Composable
fun WatchScreen(
    videoId: String,
    deps: WatchDeps,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    startSeconds: Int? = null,
    onVideoChanged: (String) -> Unit = {},
    onSignIn: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val startMs = remember(startSeconds) {
        startSeconds?.takeIf { it >= 0 }?.toLong()?.times(1_000L)
    }
    val vm: WatchViewModel = viewModel(
        key = videoId,
        factory = remember(deps, videoId, startMs) {
            WatchViewModel.provider(deps, context.applicationContext, videoId, startMs)
        },
    )
    val ui by vm.ui.collectAsState()

    var overlay by rememberSaveable { mutableStateOf(true) }
    var panel by rememberSaveable { mutableStateOf(false) }
    var openMenu by remember { mutableStateOf<WatchMenu?>(null) }
    var scrubberFocused by remember { mutableStateOf(false) }
    var autoplayIn by remember { mutableStateOf<Int?>(null) }
    var autoplayCanceled by remember(ui.videoId) { mutableStateOf(false) }

    // Where focus goes when the details close: back to the button that opened them, not to the top of the row.
    // Not a key of the effect below — a `true` written there must not re-run it and undo itself.
    val returnToInfo = remember { mutableStateOf(false) }

    val surfaceFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val scrubFocus = remember { FocusRequester() }
    val infoFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val panelCloseFocus = remember { FocusRequester() }
    val endFocus = remember { FocusRequester() }

    val phone = deps.deviceClass != DeviceClass.TV
    WatchWindowEffects(phone = phone)

    // The player is stopped when this screen stops being visible, and released by the view model when the
    // back-stack entry dies. Both are needed: a route left under another one is not cleared, but it is stopped.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) vm.stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            // Leaving for good: `leave` pauses and writes the last position itself, because the player's own
            // reporter is released with the player a moment after this (see `WatchViewModel.leave`).
            vm.leave()
        }
    }

    val failure = ui.message ?: ui.playerErrorCode?.let { PLAYBACK_FAILED }
    val keyInput = WatchInput(
        overlay = overlay,
        focus = when {
            scrubberFocused -> WatchFocus.SCRUBBER
            overlay -> WatchFocus.CONTROLS
            else -> WatchFocus.SURFACE
        },
        hasNext = ui.upNext.isNotEmpty(),
    )

    val wake: () -> Unit = { overlay = true }
    val playVideo: (String) -> Unit = { id -> vm.play(id); onVideoChanged(id) }

    val perform: (WatchAction) -> Unit = { action ->
        when (action) {
            WatchAction.TogglePlay -> vm.togglePlay()
            WatchAction.ShowOverlay -> wake()
            is WatchAction.SeekBy -> {
                vm.seekBy(action.deltaMs)
                wake()
            }

            WatchAction.PlayNext -> vm.playNext()
            WatchAction.Restart -> vm.seekTo(0)
        }
    }

    // Bubble phase: the focused control is asked first, so the scrubber's Left/Right never reach this.
    val onKey: (KeyEvent) -> Boolean = { event ->
        if (event.type != KeyEventType.KeyDown) {
            false
        } else {
            val key = WatchKey.of(event.nativeKeyEvent.keyCode)
            val action = key?.let { WatchKeys.action(it, keyInput) }
            if (action != null) perform(action)
            action != null
        }
    }

    // Capture phase: media keys work whatever is focused, including nothing at all.
    val onMediaKey: (KeyEvent) -> Boolean = { event ->
        if (event.type != KeyEventType.KeyDown) {
            false
        } else {
            when (WatchKey.of(event.nativeKeyEvent.keyCode)) {
                WatchKey.PLAY_PAUSE -> {
                    perform(WatchAction.TogglePlay)
                    true
                }

                WatchKey.FAST_FORWARD -> {
                    perform(WatchAction.SeekBy(WatchKeys.SKIP_STEP_MS))
                    true
                }

                WatchKey.REWIND -> {
                    perform(WatchAction.SeekBy(-WatchKeys.SKIP_STEP_MS))
                    true
                }

                WatchKey.NEXT -> if (keyInput.hasNext) {
                    perform(WatchAction.PlayNext)
                    true
                } else {
                    false
                }

                WatchKey.PREVIOUS -> {
                    perform(WatchAction.Restart)
                    true
                }

                else -> false
            }
        }
    }

    // Back: menu, then details, then the overlay — and once none of those is showing the callback is disabled
    // and the shell's handler pops the route, which is the exit. Registered after the shell's, so it is asked
    // first (see `ui/nav/BackOrderTest`).
    BackHandler(enabled = overlay || panel || openMenu != null || ui.ended) {
        when {
            openMenu != null -> openMenu = null
            panel -> panel = false
            ui.ended -> onExit()
            else -> overlay = false
        }
    }

    // The controls hide themselves while the video plays, like the web's 3 s `poke()` timer: everything that
    // should keep them up (a paused video, an open menu, the details, the end card) is part of the condition.
    LaunchedEffect(overlay, panel, openMenu, ui.playing, ui.ended) {
        if (overlay && ui.playing && !panel && openMenu == null && !ui.ended) {
            delay(OVERLAY_HIDE_MS)
            overlay = false
        }
    }

    // One focus handoff per visible state, never per frame: moving focus inside a state must not be undone.
    LaunchedEffect(overlay, panel, openMenu, ui.ended, failure) {
        when {
            failure != null -> retryFocus.focusNextFrame()
            ui.ended -> endFocus.focusNextFrame()
            panel -> panelCloseFocus.focusNextFrame()
            openMenu != null -> Unit // the menu focuses its selected option itself
            !overlay -> surfaceFocus.focusNextFrame()
            returnToInfo.value -> {
                returnToInfo.value = false
                infoFocus.focusNextFrame()
            }
            else -> playFocus.focusNextFrame()
        }
    }

    // Autoplay: the end card counts down and then plays the first up-next card in place, the way the web
    // navigates to it with `replaceState`. Cancel stops this effect, and a new video restarts it from scratch.
    val nextId = ui.upNext.firstOrNull()?.id
    LaunchedEffect(ui.ended, ui.videoId, nextId, autoplayCanceled) {
        if (!ui.ended || nextId == null || autoplayCanceled) {
            autoplayIn = null
            return@LaunchedEffect
        }
        for (remaining in AUTOPLAY_SECONDS downTo 1) {
            autoplayIn = remaining
            delay(1_000L)
        }
        autoplayIn = null
        playVideo(nextId)
    }

    val nowMillis = remember(ui.detail?.id) { System.currentTimeMillis() }
    val ceiling = remember(deps) { deps.playerSettings().maxHeightFor(deps.deviceClass) }
    val upNextCards = remember(ui.upNext, deps.baseUrl) {
        ui.upNext.map { video ->
            video.toCardModel(thumbnailUrl = HubThumb.url(deps.baseUrl, video.id))
        }
    }
    val chapter = remember(ui.detail?.chapters, ui.positionMs) {
        val seconds = ui.positionMs / 1_000.0
        ui.detail?.chapters.orEmpty().lastOrNull { it.start_time <= seconds }
    }
    val rowCategory = remember(ui.rowCategoryId, ui.categories) {
        ui.categories.firstOrNull { it.id == ui.rowCategoryId }
    }
    val categoryName = rowCategory?.let { "${it.emoji} ${it.name}" }
    val addToPlaylist: ((Category) -> Unit)? = remember(deps, vm) {
        if (deps.addToPlaylist == null) {
            null
        } else {
            val add: (Category) -> Unit = { category -> vm.addToPlaylist(category.id, category.name) }
            add
        }
    }
    val feedback: (Int, String) -> Unit = { rating, confirmation -> vm.sendFeedback(rating, confirmation) }

    // The surface is a focus target only while nothing else is: with the controls up, a full-screen focusable
    // ancestor would be a candidate for every Up/Down press, which is how a D-pad loses its place on a screen.
    val surfaceTakesFocus = !overlay && !panel && openMenu == null && !ui.ended && failure == null
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(VideoLetterbox)
            .onPreviewKeyEvent(onMediaKey)
            .onKeyEvent(onKey)
            .focusRequester(surfaceFocus)
            .focusable(enabled = surfaceTakesFocus),
    ) {
        PlayerSurface(player = vm.player, modifier = Modifier.fillMaxSize())

        if (ui.loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = HubTheme.colors.accent)
            }
        }

        if (failure != null) {
            val signIn = ui.unauthorized && onSignIn != null
            val retryAction: () -> Unit = onSignIn?.takeIf { signIn } ?: { vm.retry() }
            Box(
                modifier = Modifier.fillMaxSize().background(ScrimHeavy),
                contentAlignment = Alignment.Center,
            ) {
                ErrorState(
                    message = failure,
                    onRetry = retryAction,
                    title = if (ui.unauthorized) "Sign in again" else "This video will not play",
                    retryLabel = if (signIn) "Sign in" else "Try again",
                    retryFocusRequester = retryFocus,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (overlay && !ui.ended && !panel && openMenu == null) {
            WatchControls(
                ui = ui,
                chapter = chapter,
                categoryName = categoryName,
                ceiling = ceiling,
                onTogglePlay = vm::togglePlay,
                onSeekBy = vm::seekBy,
                onSeekTo = vm::seekTo,
                onNext = if (nextId != null) vm::playNext else null,
                onOpenCaptions = { openMenu = WatchMenu.CAPTIONS },
                onOpenQuality = { openMenu = WatchMenu.QUALITY },
                onOpenInfo = {
                    panel = true
                    returnToInfo.value = true
                },
                onFeedback = feedback,
                playFocus = playFocus,
                scrubFocus = scrubFocus,
                infoFocus = infoFocus,
                onScrubberFocus = { scrubberFocused = it },
            )
        }

        if (panel) {
            WatchDetailPanel(
                ui = ui,
                nowMillis = nowMillis,
                categoryName = categoryName,
                playlists = remember(ui.categories) { ui.categories.filter { it.kind != SHORTS } },
                upNext = upNextCards,
                onClose = { panel = false },
                onFeedback = feedback,
                onPlay = playVideo,
                onAddToPlaylist = addToPlaylist,
                closeFocus = panelCloseFocus,
            )
        }

        when (openMenu) {
            WatchMenu.CAPTIONS -> WatchMenuPanel(
                title = "Captions",
                options = ui.textOptions.map { option ->
                    WatchMenuOption(
                        id = option.id,
                        label = option.label,
                        selected = if (option.id.isEmpty()) ui.captionId == null else ui.captionId == option.id,
                        onSelect = {
                            openMenu = null
                            vm.selectCaptions(option)
                        },
                    )
                },
                note = if (ui.textOptions.size <= 1) "This video has no caption tracks." else null,
            )

            WatchMenu.QUALITY -> WatchMenuPanel(
                title = "Quality",
                options = ui.qualityOptions.map { option ->
                    WatchMenuOption(
                        id = option.height?.toString() ?: AUTO,
                        label = TrackChoices.qualityLabel(option, ceiling),
                        selected = option == ui.quality,
                        onSelect = {
                            openMenu = null
                            vm.selectQuality(option)
                        },
                    )
                },
                note = qualityNote(ui),
            )

            null -> Unit
        }

        if (ui.ended) {
            WatchEndCard(
                ui = ui,
                upNext = upNextCards,
                autoplayIn = autoplayIn,
                categoryName = categoryName,
                onFeedback = feedback,
                onPlay = playVideo,
                onCancelAutoplay = { autoplayCanceled = true },
                onReplay = vm::replay,
                onExit = onExit,
                firstFocus = endFocus,
            )
        }

        val ask = ui.ask
        if (ask != null) {
            WatchAskPrompt(
                segment = ask,
                onSkip = vm::acceptAsk,
                onKeepWatching = vm::dismissAsk,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(HubMetrics.gutter(HubTheme.deviceClass)),
            )
        }
    }
}

/**
 * The video itself: a `PlayerView` with its own controls off.
 *
 * `useController = false` because the overlay above *is* the controller — two sets of controls, one of them
 * unreachable from the ticket's key map, would both respond to OK. The view is also taken out of the focus
 * order: a `PlayerView` handles D-pad keys itself, and a decorated view stealing focus from the Compose overlay
 * is how a TV player ends up with a remote that does nothing.
 *
 * Subtitles are drawn by this view, which is why it is a `PlayerView` and not a bare `SurfaceView`: the
 * side-loaded VTT tracks Media3 selects have no other renderer.
 */
@OptIn(UnstableApi::class)
@Composable
private fun PlayerSurface(player: ExoPlayer, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context ->
            PlayerView(context).apply {
                useController = false
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                isFocusable = false
                isFocusableInTouchMode = false
                keepScreenOn = true
                this.player = player
            }
        },
        update = { view -> if (view.player !== player) view.player = player },
        modifier = modifier,
    )
}

/** How long the controls stay up while a video plays: the web player's 3 s `poke()` timer. */
private const val OVERLAY_HIDE_MS = 3_000L

/** How long the end card waits for the viewer before playing the next card (`autoplay_delay_s`, default 10). */
private const val AUTOPLAY_SECONDS = 10

/** The `WatchMenuOption` id of the "Auto" quality entry, which has no height. */
private const val AUTO = "auto"

/** `Category.kind` of a shorts feed, which is not somewhere a video is "saved to". */
private const val SHORTS = "shorts"

/**
 * What a video that cannot be played says, close to the web player's `DEFAULT_FAIL`: the ladder in `player/`
 * has already tried the offline copy, the DASH manifest and the progressive stream by the time this shows.
 */
private const val PLAYBACK_FAILED =
    "This video could not be played. YouTube may be blocking the server, or the video is restricted."

/** Letterboxing and the shutter behind the first frame: video black, not a palette entry. */
private val VideoLetterbox: Color = Color.Black
