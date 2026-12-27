package org.watchcraft.android.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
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
 * The top pick of the home screen: a still of the video on the right, and on the left the row it came from,
 * the title, one line of numbers, the curator's reason and the two things a viewer can do about it.
 *
 * It is the `.hero` section of `frontend/src/routes/+page.svelte`, with two deliberate omissions that belong to
 * the web's pointer behaviour rather than to this component: the silent thumbnail preview that starts when a
 * mouse rests on the hero, and the scroll-to-top that fires when the Play button takes focus. A TV has a focus
 * ring instead of a pointer, and a native list starts at the top.
 *
 * The backdrop is not the web's `mask-image` — Compose has no mask compositing — so the same look is built from
 * two gradients over the image: one fading out to the left where the text sits, one fading down into the page.
 * Both are remembered, so a hero that recomposes (a focus change on its buttons) allocates no `Brush`.
 *
 * @param model the pick, or `null` while the feed is loading — the hero then draws its own skeleton, the way
 *   `.skeleton-hero` does on the web, so a screen needs no second loading component for it.
 * @param onPlay the Play button, or `null` for a hero that only shows what the row under it has focused.
 * @param textLines the most lines the title and the reason may take: fewer in a lower hero.
 * @param onOpenList the "All of …" button; `null` (or a null [HeroBannerModel.listLabel]) draws Play alone.
 * @param playFocusRequester the handle a screen uses to set *initial* focus on the hero — the web's
 *   `autofocus` on the same button. A TV screen that starts on a shelf instead passes `null`.
 */
@Composable
fun HeroBanner(
    model: HeroBannerModel?,
    onPlay: (() -> Unit)?,
    modifier: Modifier = Modifier,
    height: Dp = HubMetrics.heroHeight(HubTheme.deviceClass),
    textLines: Int = 3,
    onOpenList: (() -> Unit)? = null,
    imageLoader: ImageLoader? = null,
    playFocusRequester: FocusRequester? = null,
) {
    val colors = HubTheme.colors
    val gutter = HubMetrics.gutter(HubTheme.deviceClass)
    val leftFade = remember(colors) {
        Brush.horizontalGradient(
            // Solid up to where the still starts, so it has no edge; then dark enough for a long title over a bright one.
            1f - HERO_BACKDROP_WIDTH to colors.background,
            0.6f to colors.background.copy(alpha = 0.6f),
            1f to colors.background.copy(alpha = 0.1f),
        )
    }
    val bottomFade = remember(colors) {
        Brush.verticalGradient(
            0.55f to colors.background.copy(alpha = 0f),
            1f to colors.background,
        )
    }

    Box(modifier = modifier.fillMaxWidth().height(height)) {
        if (model == null) {
            HeroSkeleton(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = gutter, bottom = 24.dp),
            )
        } else {
            HeroBackdrop(
                model = model,
                height = height,
                imageLoader = imageLoader,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .fillMaxWidth(HERO_BACKDROP_WIDTH),
            )
            Box(Modifier.fillMaxSize().background(leftFade))
            Box(Modifier.fillMaxSize().background(bottomFade))
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = gutter, end = gutter, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Eyebrow(text = model.eyebrow)
                Text(
                    text = model.title.ifBlank { "Untitled video" },
                    style = HubTheme.typography.headlineMedium,
                    color = colors.text,
                    maxLines = textLines,
                    overflow = TextOverflow.Ellipsis,
                )
                HeroMeta(model = model)
                if (!model.summary.isNullOrBlank()) {
                    HeroReason(summary = model.summary, maxLines = textLines)
                }
                if (onPlay != null) Row(modifier = Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HubButton(
                        label = "▶  Play",
                        onClick = onPlay,
                        primary = true,
                        focusRequester = playFocusRequester,
                    )
                    val listLabel = model.listLabel
                    if (onOpenList != null && !listLabel.isNullOrBlank()) {
                        HubButton(label = listLabel, onClick = onOpenList)
                    }
                }
            }
        }
    }
}

/**
 * What a hero shows.
 *
 * Separate from [VideoCardModel] because a hero states different things: the row it came from and the curator's
 * reason are the interesting parts, and a progress bar or an offline badge would be noise at this size. Build
 * it from a home row — `HomeRow.title`, `HomeRow.emoji`, `HomeItem.summary` and `HomeItem.video` — and resolve
 * [thumbnailUrl] at [HubThumbQuality.MAXRES], falling back to `hq` (what the web's `onerror` does).
 */
@Immutable
data class HeroBannerModel(
    val title: String,
    /** `"🛋️ Cosy: top pick"`: the row's emoji, its title, and that this is the top of it. */
    val eyebrow: String,
    val thumbnailUrl: String? = null,
    val channelName: String = "",
    val durationS: Double = 0.0,
    val score: Double? = null,
    /** `HomeItem.summary`: the curator's reason, shown as the web's `blockquote.why`. */
    val summary: String? = null,
    /** `"All of Cosy"`: the second button's label. */
    val listLabel: String? = null,
)

/** The still, cropped into the right-hand part of the hero at 75% opacity, like the web's backdrop. */
@Composable
private fun HeroBackdrop(model: HeroBannerModel, height: Dp, imageLoader: ImageLoader?, modifier: Modifier = Modifier) {
    val url = model.thumbnailUrl
    if (url.isNullOrEmpty()) return
    // The still is asked for at the hero's own pixel size, not the full-size master.
    val density = LocalDensity.current
    val platformContext = LocalPlatformContext.current
    val pixelHeight = remember(height, density.density) { (height.value * density.density).roundToInt() }
    val pixelWidth = remember(pixelHeight) { (pixelHeight * 16f / 9f).roundToInt() }
    val request = remember(url, platformContext, pixelWidth, pixelHeight) {
        ImageRequest.Builder(platformContext).data(url).size(pixelWidth, pixelHeight).build()
    }
    Box(modifier = modifier) {
        if (imageLoader == null) {
            AsyncImage(
                model = request,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alpha = 0.75f,
            )
        } else {
            AsyncImage(
                model = request,
                contentDescription = null,
                imageLoader = imageLoader,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alpha = 0.75f,
            )
        }
    }
}

/** `.eyebrow`: a lit dot and the row's name, in the muted tone. */
@Composable
private fun Eyebrow(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .width(8.dp)
                .height(8.dp)
                .background(HubTheme.colors.accent, HubShapes.pill),
        )
        Text(
            text = text,
            style = HubTheme.typography.labelLarge,
            color = HubTheme.colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** `.meta`: channel, then the duration, then the fit score, separated by the web's faint dots. */
@Composable
private fun HeroMeta(model: HeroBannerModel) {
    val colors = HubTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (model.channelName.isNotEmpty()) {
            Text(
                text = model.channelName,
                style = HubTheme.typography.bodyMedium,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (model.durationS > 0.0) {
            MetaDot()
            Text(
                text = HubFormat.duration(model.durationS),
                style = HubTheme.typography.bodyMedium,
                color = colors.textMuted,
                maxLines = 1,
            )
        }
        val score = model.score
        if (score != null) {
            MetaDot()
            Text(
                text = "✦ ${formatScore(score)} fit",
                style = HubTheme.typography.bodyMedium,
                color = colors.accent,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MetaDot() {
    Box(
        Modifier
            .width(4.dp)
            .height(4.dp)
            .background(HubTheme.colors.textFaint, HubShapes.pill),
    )
}

/** `blockquote.why`: the curator's reason, behind a column of the lamp amber. */
@Composable
private fun HeroReason(summary: String, maxLines: Int) {
    Row(modifier = Modifier.height(IntrinsicSize.Min)) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(HubTheme.colors.accent),
        )
        Text(
            text = summary,
            modifier = Modifier.padding(start = 14.dp, top = 2.dp, bottom = 2.dp),
            style = HubTheme.typography.bodyLarge,
            color = HubTheme.colors.text,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * `.skeleton-hero`: a title bar, a meta bar and a pill where Play will be, in the same place, so the hero does
 * not jump when the feed arrives.
 */
@Composable
private fun HeroSkeleton(modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LoadingShimmer(Modifier.width(160.dp).height(16.dp), shape = HubShapes.pill)
        LoadingShimmer(Modifier.width(420.dp).height(40.dp), shape = HubShapes.thumbnail)
        LoadingShimmer(Modifier.width(280.dp).height(18.dp), shape = HubShapes.pill)
        LoadingShimmer(Modifier.width(180.dp).height(52.dp), shape = HubShapes.pill)
    }
}

/** `width: min(100%, 72rem)` on the web: the right-hand 78% of the hero. */
private const val HERO_BACKDROP_WIDTH = 0.78f
