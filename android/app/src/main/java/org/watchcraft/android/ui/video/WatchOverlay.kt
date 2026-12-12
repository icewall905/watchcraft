package org.watchcraft.android.ui.video

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.focusable
import androidx.compose.ui.semantics.Role
import org.watchcraft.android.model.Chapter
import org.watchcraft.android.player.PlaybackSource
import org.watchcraft.android.player.SponsorSkipper
import org.watchcraft.android.ui.common.HubGlyph
import org.watchcraft.android.ui.common.HubIcon
import org.watchcraft.android.ui.common.HubMetrics
import org.watchcraft.android.ui.common.hubFocusVisual
import org.watchcraft.android.ui.common.rememberFocusVisual
import org.watchcraft.android.ui.theme.HubColors
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme
import kotlin.math.roundToLong

/** The two menus the overlay opens; the screen owns which one, if any, is showing. */
internal enum class WatchMenu { CAPTIONS, QUALITY }

/**
 * The controls over the video: what is playing at the top, the scrubber and the buttons at the bottom.
 *
 * This is `routes/watch/[id]/+page.svelte`'s `.player` block in Compose: the title, channel, list chip and
 * chapter at the top (`p-top`), then the clock, the seek bar (`p-bar`) and the row of buttons (`p-btns`) at
 * the bottom. The buttons are the ones the ticket names — play/pause, ±10 s, next, the feedback chips,
 * captions, quality, info — plus the one hint line that tells a viewer what the D-pad does, because a
 * television cannot show a tooltip.
 *
 * Everything drawn here is a 10-foot size: the buttons are [HubMetrics.buttonMinHeight] tall, the type comes
 * from the TV ramp of [HubTheme.typography], and the only colour that is not a theme token is the scrim,
 * which is the video's own black and not a palette entry.
 *
 * @param ceiling the height ceiling this device plays with, for the quality button's "Auto (up to 1080p)".
 * @param onScrubberFocus reported so the key map knows Left/Right belong to the bar while it is focused.
 */
@Composable
internal fun WatchControls(
    ui: WatchUi,
    chapter: Chapter?,
    categoryName: String?,
    ceiling: Int,
    onTogglePlay: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onNext: (() -> Unit)?,
    onOpenCaptions: () -> Unit,
    onOpenQuality: () -> Unit,
    onOpenInfo: () -> Unit,
    onFeedback: (Int, String) -> Unit,
    playFocus: FocusRequester,
    scrubFocus: FocusRequester,
    infoFocus: FocusRequester,
    onScrubberFocus: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gutter = HubMetrics.gutter(HubTheme.deviceClass)
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to ScrimStrong,
                    0.28f to ScrimClear,
                    0.62f to ScrimClear,
                    1f to ScrimStrong,
                )
            )
            .padding(horizontal = gutter, vertical = gutter),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = ui.detail?.dearrow?.title?.takeIf { it.isNotBlank() } ?: ui.detail?.title.orEmpty(),
                style = HubTheme.typography.headlineSmall,
                color = HubTheme.colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = ui.detail?.channel_name.orEmpty(),
                    style = HubTheme.typography.bodyMedium,
                    color = HubTheme.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (categoryName != null) {
                    Text(
                        text = categoryName,
                        style = HubTheme.typography.bodyMedium,
                        color = HubTheme.colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (chapter != null) {
                    Text(
                        text = chapter.title,
                        style = HubTheme.typography.bodyMedium,
                        color = HubTheme.colors.textFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = clock(ui.positionMs),
                    style = HubTheme.typography.labelLarge,
                    color = HubTheme.colors.text,
                )
                Text(
                    text = clock(ui.durationMs),
                    style = HubTheme.typography.labelLarge,
                    color = HubTheme.colors.textMuted,
                )
            }
            WatchScrubber(
                positionMs = ui.positionMs,
                durationMs = ui.durationMs,
                bufferedMs = ui.bufferedMs,
                segments = ui.segments,
                chapters = ui.detail?.chapters.orEmpty(),
                focusRequester = scrubFocus,
                onFocusChanged = onScrubberFocus,
                onSeekTo = onSeekTo,
                onTogglePlay = onTogglePlay,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WatchControl(
                    label = if (ui.playing) "Pause" else "Play",
                    onClick = onTogglePlay,
                    focusRequester = playFocus,
                    size = ControlSize.Big,
                ) {
                    PlayPauseGlyph(playing = ui.playing)
                }
                WatchControl(label = "Back 10 seconds", onClick = { onSeekBy(-10_000) }) { ControlText("-10 s") }
                WatchControl(label = "Forward 10 seconds", onClick = { onSeekBy(10_000) }) { ControlText("+10 s") }
                if (onNext != null) {
                    WatchControl(label = "Next video", onClick = onNext) { ControlText("Next") }
                }
                Spacer(modifier = Modifier.weight(1f))
                WatchControl(label = "Like", onClick = { onFeedback(1, Liked) }) { ControlText("Like", emoji = "👍") }
                WatchControl(label = "Love", onClick = { onFeedback(2, Loved) }) { ControlText("Love", emoji = "❤️") }
                WatchControl(label = "Not for us", onClick = { onFeedback(-1, NotForUs) }) {
                    ControlText("Not for us", emoji = "👎")
                }
                WatchControl(label = "Captions", onClick = onOpenCaptions) {
                    ControlText("Subs", selected = ui.captionId != null)
                }
                WatchControl(label = "Quality", onClick = onOpenQuality) {
                    ControlText(qualityButtonLabel(ui, ceiling))
                }
                WatchControl(label = "Info", onClick = onOpenInfo, focusRequester = infoFocus) {
                    ControlText("Info")
                }
            }
            Text(
                text = "Select: play or pause · left / right: 10 s (5 s on the bar) · up / down: reach the bar · back: hide",
                style = HubTheme.typography.bodySmall,
                color = HubTheme.colors.textFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/**
 * The seek bar: buffered, watched and SponsorBlock-marked, focusable, and the one control that owns
 * Left/Right for itself.
 *
 * Three inputs, one state:
 *
 * - **D-pad.** While the bar has focus, Left/Right move the playhead by [WatchKeys.SCRUB_STEP_MS] and are
 *   consumed here, so the screen's player-wide ±10 s never sees them (see the table in `WatchScreen.kt`).
 *   OK is play/pause, like the web bar's `seekKey`.
 * - **Touch.** A tap seeks to where the finger landed; a horizontal drag scrubs continuously. Both also take
 *   focus, so a phone that then gains a D-pad (a TV remote app) is on the bar already.
 * - **Nothing.** The bar is a picture: buffered ahead of the playhead, the watched part filled, SponsorBlock
 *   segments in their category colour, chapter marks as hairlines.
 */
@Composable
internal fun WatchScrubber(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    segments: List<SponsorSkipper.Segment>,
    chapters: List<Chapter>,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    onSeekTo: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = HubTheme.colors
    val focus = HubTheme.focus
    var focused by remember { mutableStateOf(false) }
    val visual = rememberFocusVisual(focused, focus)
    val duration = durationMs.coerceAtLeast(1L)
    val barShape = remember { RoundedCornerShape(percent = 50) }
    val interactionSource = remember { MutableInteractionSource() }

    fun seekAt(x: Float, width: Int) {
        if (width <= 0) return
        val fraction = (x / width.toFloat()).coerceIn(0f, 1f)
        onSeekTo((fraction * durationMs).roundToLong())
    }

    Box(
        modifier = modifier
            .heightIn(min = ScrubberTouchHeight)
            .focusRequester(focusRequester)
            .onFocusChanged {
                focused = it.isFocused
                onFocusChanged(it.isFocused)
            }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (WatchKey.of(event.nativeKeyEvent.keyCode)) {
                    WatchKey.LEFT -> {
                        onSeekTo(WatchKeys.seekTarget(positionMs, -WatchKeys.SCRUB_STEP_MS, durationMs))
                        true
                    }

                    WatchKey.RIGHT -> {
                        onSeekTo(WatchKeys.seekTarget(positionMs, WatchKeys.SCRUB_STEP_MS, durationMs))
                        true
                    }

                    WatchKey.ENTER -> {
                        onTogglePlay()
                        true
                    }

                    else -> false
                }
            }
            .focusable(interactionSource = interactionSource)
            .hubFocusVisual(visual, focus, barShape)
            .semantics {
                contentDescription = "Seek"
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = positionMs / 1000f,
                    range = 0f..(durationMs / 1000f).coerceAtLeast(1f),
                )
            }
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    focusRequester.requestFocus()
                    seekAt(offset.x, size.width)
                }
            }
            .pointerInput(durationMs) {
                detectHorizontalDragGestures { change, _ -> seekAt(change.position.x, size.width) }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(BarHeight)) {
            val track = size.height
            fun span(startMs: Long, endMs: Long): Pair<Float, Float> {
                val from = (startMs.toFloat() / duration).coerceIn(0f, 1f) * size.width
                val to = (endMs.toFloat() / duration).coerceIn(0f, 1f) * size.width
                return from to to
            }

            val radius = CornerRadius(track / 2f, track / 2f)
            drawRoundRect(color = colors.line, size = size, cornerRadius = radius)
            val buffered = (bufferedMs.toFloat() / duration).coerceIn(0f, 1f)
            drawRoundRect(
                color = colors.lineStrong,
                size = Size(size.width * buffered, track),
                cornerRadius = radius,
            )
            for (segment in segments) {
                val (from, to) = span(segment.startMs, segment.endMs)
                if (segment.poi) {
                    drawRoundRect(
                        color = segmentColor(segment.category, colors),
                        topLeft = Offset(from, -track / 2f),
                        size = Size(track / 2f, track * 2f),
                        cornerRadius = CornerRadius(track / 4f, track / 4f),
                    )
                } else if (to > from) {
                    drawRoundRect(
                        color = segmentColor(segment.category, colors),
                        topLeft = Offset(from, 0f),
                        size = Size(to - from, track),
                        cornerRadius = radius,
                    )
                }
            }
            for (chapter in chapters) {
                if (chapter.start_time <= 0) continue
                val x = (chapter.start_time.toFloat() / (duration / 1000f)).coerceIn(0f, 1f) * size.width
                drawLine(
                    color = colors.textFaint.copy(alpha = 0.7f),
                    start = Offset(x, 0f),
                    end = Offset(x, track),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            val played = (positionMs.toFloat() / duration).coerceIn(0f, 1f)
            drawRoundRect(
                color = colors.accent,
                size = Size(size.width * played, track),
                cornerRadius = radius,
            )
            if (focused) {
                drawCircle(
                    color = colors.accent,
                    radius = track * 0.9f,
                    center = Offset((size.width * played).coerceIn(track * 0.9f, size.width - track * 0.9f), track / 2f),
                )
            }
        }
    }
}

/**
 * One button of the overlay: a pill that lights up like a card, because it *is* one — the same ring, the same
 * 1.06 lift on a television ([org.watchcraft.android.ui.common.FocusCard]'s tokens, applied here so the pill
 * keeps its shape).
 *
 * `ui/common`'s `HubButton` is internal to that package's design and draws a label-only pill at a fixed
 * padding; the overlay needs round buttons, a selected state and an icon slot, so it is its own control on the
 * same tokens rather than a variant nobody else uses.
 */
@Composable
internal fun WatchControl(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    size: ControlSize = ControlSize.Normal,
    content: @Composable () -> Unit,
) {
    val colors = HubTheme.colors
    val focus = HubTheme.focus
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val visual = rememberFocusVisual(focused, focus)
    val shape = HubShapes.pill
    val minHeight = HubMetrics.buttonMinHeight(HubTheme.deviceClass)
    val boxSize: Dp = if (size == ControlSize.Big) minHeight else minHeight - 8.dp

    Box(
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .hubFocusVisual(visual, focus, shape)
            .background(colors.surfaceRaised.copy(alpha = 0.92f), shape)
            .border(1.dp, colors.lineStrong, shape)
            .then(if (size == ControlSize.Big) Modifier.size(boxSize) else Modifier.heightIn(min = boxSize))
            .semantics(mergeDescendants = true) { contentDescription = label }
            .clickable(
                interactionSource = interactionSource,
                indication = if (HubTheme.isTelevision) null else ripple(),
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            )
            .padding(horizontal = if (size == ControlSize.Big) 0.dp else 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** A button's size class: a round 60 dp target for play/pause, a labelled pill for the rest. */
internal enum class ControlSize { Normal, Big }

/** Text inside a [WatchControl]; [selected] marks a control that is on (captions), [emoji] prefixes a chip. */
@Composable
internal fun ControlText(text: String, emoji: String? = null, selected: Boolean = false) {
    Text(
        text = if (emoji != null) "$emoji $text" else text,
        style = HubTheme.typography.labelLarge,
        color = if (selected) HubTheme.colors.accent else HubTheme.colors.text,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The play triangle from the shared icon set, and a pause drawn as two bars — the set has no pause glyph. */
@Composable
internal fun PlayPauseGlyph(playing: Boolean) {
    val tint = HubTheme.colors.text
    if (playing) {
        Canvas(modifier = Modifier.size(22.dp)) {
            val barWidth = size.width * 0.3f
            val gap = size.width * 0.16f
            val height = size.height
            drawRoundRect(
                color = tint,
                topLeft = Offset(0f, 0f),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(2f, 2f),
            )
            drawRoundRect(
                color = tint,
                topLeft = Offset(barWidth + gap, 0f),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(2f, 2f),
            )
        }
    } else {
        HubIcon(glyph = HubGlyph.PLAY, tint = tint, modifier = Modifier.size(26.dp))
    }
}

/** One row of a menu: its label, whether it is the chosen one, and what pressing OK does. */
internal data class WatchMenuOption(
    val id: String,
    val label: String,
    val selected: Boolean,
    val onSelect: () -> Unit,
)

/**
 * The captions and quality menus: a panel over the video, one focusable row per option, the chosen one
 * focused first.
 *
 * Back closes it before it hides the overlay (the screen's `BackHandler` decides, in that order), and the
 * panel requests [WatchMenuOption]s' focus itself so a D-pad user is never stranded on nothing after the
 * overlay's own button loses focus.
 */
@Composable
internal fun WatchMenuPanel(
    title: String,
    options: List<WatchMenuOption>,
    note: String?,
    modifier: Modifier = Modifier,
) {
    val colors = HubTheme.colors
    val requesters = remember(options) { options.map { FocusRequester() } }
    LaunchedEffect(options) {
        val index = options.indexOfFirst { it.selected }.takeIf { it >= 0 } ?: 0
        requesters.getOrNull(index)?.focusNextFrame()
    }
    Box(
        modifier = modifier.fillMaxSize().background(ScrimHeavy),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 320.dp, max = 460.dp)
                .background(colors.panel, HubShapes.panel)
                .border(1.dp, colors.lineStrong, HubShapes.panel)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = title, style = HubTheme.typography.titleLarge, color = colors.text)
            if (note != null) {
                Text(text = note, style = HubTheme.typography.bodySmall, color = colors.textMuted)
            }
            for ((index, option) in options.withIndex()) {
                WatchControl(
                    label = option.label,
                    onClick = option.onSelect,
                    focusRequester = requesters.getOrNull(index),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ControlText(option.label, selected = option.selected, emoji = if (option.selected) "✓" else null)
                    }
                }
            }
            Text(
                text = "Back closes this.",
                style = HubTheme.typography.bodySmall,
                color = colors.textFaint,
            )
        }
    }
}

/**
 * The SponsorBlock prompt, for the segments this household asked to be shown rather than skipped
 * (`SbAction.Ask`): the player stops nothing until this answers, which is what
 * [PlayerController.acceptAsk]/[PlayerController.dismissAsk] are for.
 */
@Composable
internal fun WatchAskPrompt(
    segment: SponsorSkipper.Segment,
    onSkip: () -> Unit,
    onKeepWatching: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = HubTheme.colors
    val skipFocus = remember { FocusRequester() }
    LaunchedEffect(segment.uuid) { skipFocus.focusNextFrame() }
    Column(
        modifier = modifier
            .background(colors.panel, HubShapes.panel)
            .border(1.dp, colors.lineStrong, HubShapes.panel)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Skip ${segment.category.replace('_', ' ')}?",
            style = HubTheme.typography.titleMedium,
            color = colors.text,
        )
        Text(
            text = "${clock(segment.startMs)} – ${clock(segment.endMs)}",
            style = HubTheme.typography.bodySmall,
            color = colors.textMuted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WatchControl(label = "Skip it", onClick = onSkip, focusRequester = skipFocus) { ControlText("Skip it") }
            WatchControl(label = "Keep watching", onClick = onKeepWatching) { ControlText("Keep watching") }
        }
    }
}

/** `mm:ss`, or `h:mm:ss` past an hour: the web's `fmtDuration` for a playhead. */
internal fun clock(millis: Long): String {
    val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}

/** What the quality button says, in the web's own words: the offline copy's height, "Basic", or the ladder. */
internal fun qualityButtonLabel(ui: WatchUi, ceiling: Int): String = when (val source = ui.source) {
    is PlaybackSource.Offline ->
        ui.detail?.download?.height?.takeIf { height -> height > 0 }?.let { height -> "Offline ${height}p" } ?: "Offline"

    is PlaybackSource.Progressive -> "Basic"
    is PlaybackSource.Dash, null -> TrackChoices.qualityLabel(ui.quality, ceiling)
}

/** The note the quality menu shows for a rung that is not the adaptive ladder, or `null` on DASH. */
internal fun qualityNote(ui: WatchUi): String? = when (ui.source) {
    is PlaybackSource.Offline -> "Playing the copy saved on this server. No YouTube traffic."
    is PlaybackSource.Progressive -> "Basic mode: the high-quality stream did not load, so one combined stream is playing."
    is PlaybackSource.Dash, null -> null
}

/**
 * A SponsorBlock category's colour on the bar; the web's `SB_COLORS`, mapped onto the Hub palette.
 *
 * Takes the palette rather than reading [HubTheme] so it can be called from a draw scope, where reading a
 * composition local is not allowed.
 */
private fun segmentColor(category: String, colors: HubColors): Color = when (category) {
    "sponsor" -> colors.warn
    "selfpromo", "preview" -> colors.ai
    "intro", "outro" -> colors.info
    else -> colors.bad
}

/** The three quick ratings, worded the way the end card and the chips both use them. */
internal const val Liked = "Liked. The AI will learn from this."
internal const val Loved = "Loved. The AI will learn from this."
internal const val NotForUs = "Noted. The AI will learn from this."

/**
 * Focus requests happen one frame after the target appears, and a target can leave again in between (a menu
 * closed by a fast Back, an overlay hidden while the panel opened). Both are normal, so the failure is
 * swallowed rather than thrown into the composition — the same guard `ShelfRow` uses.
 */
internal suspend fun FocusRequester.focusNextFrame() {
    androidx.compose.runtime.withFrameNanos { }
    try {
        requestFocus()
    } catch (_: IllegalStateException) {
        // The node is gone; the next key press picks focus up wherever it is.
    }
}

/** Half the bar's height: the track, and the knob's reach. */
private val BarHeight: Dp = 6.dp

/** The bar's touch target, which is taller than what it draws. */
private val ScrubberTouchHeight: Dp = 40.dp

/** The top and bottom of the video, darkened so white text survives a bright frame. */
internal val ScrimStrong: Color = Color.Black.copy(alpha = 0.82f)
internal val ScrimClear: Color = Color.Black.copy(alpha = 0.12f)
internal val ScrimHeavy: Color = Color.Black.copy(alpha = 0.7f)
