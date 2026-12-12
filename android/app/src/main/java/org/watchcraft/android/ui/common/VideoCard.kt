package org.watchcraft.android.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme
import kotlin.math.roundToInt

/**
 * One video, as the home rows and the watch screen's "up next" draw it: a 16:9 thumbnail, the duration, the
 * watched progress bar and the offline badge, over a two-line title.
 *
 * It is the native `VideoCard.svelte`. What came across: the thumbnail's radius and its 16:9 ratio, the
 * duration badge bottom-right, the progress bar along the bottom edge shown only past 1%, the offline badge
 * top-right, the fit score top-left, two lines of title and one of channel — and the focus look, which is
 * [FocusCard]'s and therefore identical on every screen.
 *
 * What did not: the hover-only "why the AI picked it" overlay and the hover action strip. Both exist on the
 * web so a mouse can reveal something a D-pad cannot hover; "save to playlist" and "mark as seen" belong on
 * the watch screen (N-16), where there is room for them.
 *
 * ### Images
 *
 * Coil is asked for a bitmap the size of the card in *pixels* — `width × density` — not for a full-size
 * thumbnail, because a 280 dp card on a 1080p set at density 2 is 560 px wide and a 1280 px still for it is
 * bandwidth a weak SoC has none of to spare. The quality is the caller's choice when it builds the model's
 * URL ([HubThumb]).
 *
 * The loader is a parameter, defaulting to Coil's singleton, so this file never builds one: an `ImageLoader`
 * with its own `OkHttpClient` would lose the session cookies the shared client carries.
 *
 * @param onLongClick "the card menu", for a touch screen: a press held on the card. `null` (the default) keeps the
 *   card a single click target. A television gets the same menu from its own key handler, because a held D-pad
 *   centre is not a long click.
 * @param width the card's width; the thumbnail's height follows at 16:9 ([HubMetrics]). Pass the row's width in
 *   rather than sizing the card from the outside, so the image request and the layout agree on one number.
 * @param imageLoader the app's loader, or `null` for Coil's singleton. The container supplies it once, from the
 *   shared client (`net/HubHttpClient.client`) so thumbnails are authenticated and disk-cached with the JSON:
 *
 *   ```
 *   SingletonImageLoader.setSafe { context ->                       // HubApp, next to the container
 *       ImageLoader.Builder(context)
 *           .components { add(OkHttpNetworkFetcherFactory(callFactory = { http.client })) }
 *           .build()
 *   }
 *   ```
 *
 *   With that, `null` is already the cookie-carrying loader and no screen passes anything. A preview or a test
 *   passes its own.
 */
@Composable
fun VideoCard(
    model: VideoCardModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = HubMetrics.cardWidth(HubTheme.deviceClass),
    imageLoader: ImageLoader? = null,
    focusRequester: FocusRequester? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    onFocusChanged: ((Boolean) -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = HubTheme.colors
    val typography = HubTheme.typography
    val title = remember(model.title) { model.title.ifBlank { "Untitled video" } }
    val subtitle = remember(model.channelName, model.meta) {
        val meta = model.meta
        when {
            meta.isNullOrEmpty() -> model.channelName
            model.channelName.isEmpty() -> meta
            else -> model.channelName + " · " + meta
        }
    }
    val duration = remember(model.durationS) { HubFormat.duration(model.durationS) }
    val score = remember(model.score) { model.score?.let { formatScore(it) } }

    FocusCard(
        onClick = onClick,
        modifier = modifier.width(width),
        focusRequester = focusRequester,
        interactionSource = interactionSource,
        onFocusChanged = onFocusChanged,
        onLongClick = onLongClick,
    ) {
        Column {
            Thumbnail(
                model = model,
                width = width,
                duration = duration,
                score = score,
                imageLoader = imageLoader,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = title,
                style = typography.titleSmall,
                color = colors.text,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The thumbnail and the badges that sit on it.
 *
 * The ▶ placeholder is drawn *under* the image instead of being chosen by an error callback: a missing or
 * failed thumbnail simply leaves it visible, which costs no state and cannot flicker between two painters.
 */
@Composable
private fun Thumbnail(
    model: VideoCardModel,
    width: Dp,
    duration: String,
    score: String?,
    imageLoader: ImageLoader?,
) {
    val colors = HubTheme.colors
    val backdrop = remember(colors) {
        Brush.linearGradient(listOf(colors.backgroundRaised, colors.background))
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(HubMetrics.thumbHeight(width))
            .clip(HubShapes.thumbnail)
            .background(backdrop),
    ) {
        HubIcon(
            glyph = HubGlyph.PLAY,
            modifier = Modifier.align(Alignment.Center).size(30.dp),
            tint = colors.textFaint,
        )
        ThumbImage(model = model, width = width, imageLoader = imageLoader)
        if (score != null) {
            Badge(
                text = "✦ $score",
                textColor = colors.text,
                background = colors.backgroundDeep.copy(alpha = 0.72f),
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
            )
        }
        if (model.offline) {
            Badge(
                text = "⤓ Offline",
                textColor = colors.ok,
                background = colors.backgroundDeep.copy(alpha = 0.8f),
                borderColor = colors.ok.copy(alpha = 0.5f),
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            )
        }
        if (model.isLive) {
            Badge(
                text = "LIVE",
                textColor = colors.badInk,
                background = colors.badSurface,
                borderColor = colors.bad.copy(alpha = 0.45f),
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
            )
        } else if (model.durationS > 0.0) {
            Badge(
                text = duration,
                textColor = colors.text,
                background = colors.backgroundDeep.copy(alpha = 0.78f),
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
            )
        }
        if (model.progress > PROGRESS_VISIBLE) {
            ProgressBar(
                fraction = model.progress,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/**
 * The image itself, or nothing when the model has no URL — in which case the Box's gradient and ▶ stay
 * visible.
 *
 * The [ImageRequest] is remembered on the URL and the pixel size, so a card that recomposes (a focus change,
 * a scroll) hands Coil the *same* request object and it does not restart a load. Its equality is structural,
 * so even a rebuilt request with the same values is a cache hit.
 */
@Composable
private fun ThumbImage(model: VideoCardModel, width: Dp, imageLoader: ImageLoader?) {
    val url = model.thumbnailUrl ?: return
    val density = LocalDensity.current
    val platformContext = LocalPlatformContext.current
    val pixelWidth = remember(width, density.density) { (width.value * density.density).roundToInt() }
    val pixelHeight = remember(pixelWidth) { (pixelWidth / HubMetrics.THUMB_ASPECT).roundToInt() }
    val request = remember(url, platformContext, pixelWidth, pixelHeight) {
        ImageRequest.Builder(platformContext)
            .data(url)
            .size(pixelWidth, pixelHeight)
            .build()
    }
    if (imageLoader == null) {
        AsyncImage(
            model = request,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
    } else {
        AsyncImage(
            model = request,
            contentDescription = null,
            imageLoader = imageLoader,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
    }
}

/** A badge on the thumbnail: a translucent pill, 7 dp/2 dp of padding, one line. */
@Composable
private fun Badge(
    text: String,
    textColor: Color,
    background: Color,
    modifier: Modifier = Modifier,
    borderColor: Color = Color.Transparent,
) {
    Box(
        modifier = modifier
            .background(background, HubShapes.pill)
            .border(1.dp, borderColor, HubShapes.pill)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = HubTheme.typography.labelSmall,
            color = textColor,
            maxLines = 1,
        )
    }
}

/** The watched-progress bar: a 3 dp track along the bottom edge, filled in the lamp amber. */
@Composable
private fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    val colors = HubTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(colors.text.copy(alpha = 0.25f)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .background(colors.accent),
        )
    }
}

/** `✦ 0.8`, and `✦ 87` for a whole number — how JavaScript prints the same score into the web card. */
internal fun formatScore(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

/** `progress > 0.01` in `VideoCard.svelte`: two seconds watched is not a progress bar. */
private const val PROGRESS_VISIBLE = 0.01f
