package org.watchcraft.android.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme

/**
 * The loading placeholder: a panel with a band of light sweeping across it, the `.skeleton` of
 * `frontend/src/app.css`.
 *
 * One block, sized by its caller: `LoadingShimmer(Modifier.width(240.dp).height(135.dp))` is a card slot,
 * `…height(16.dp)` a line of text, `HubShapes.pill` a button. The home screen builds its skeleton from these
 * instead of a second loading component per shape.
 *
 * ### What it costs per frame
 *
 * A shimmer runs for as long as it is on screen, so it is the one thing in `ui/common` that *is* a per-frame
 * animation — and it is built so that a frame costs one `translate` and one `drawRect`:
 *
 * - the sweep position is read inside `onDrawBehind`, so a frame invalidates draw, never composition;
 * - the gradient is built once per size in the `drawWithCache` block, not per frame, and moved by translating
 *   the canvas rather than by rebuilding a `Brush` with new coordinates.
 */
@Composable
fun LoadingShimmer(
    modifier: Modifier = Modifier,
    shape: Shape = HubShapes.card,
) {
    val colors = HubTheme.colors
    val transition = rememberInfiniteTransition(label = "shimmer")
    val phase = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = SWEEP_MILLIS, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerPhase",
    )

    Box(
        modifier = modifier
            .clip(shape)
            .drawWithCache {
                val band = size.width * BAND_FRACTION
                // Built here — once per size — and slid across the block by translating the canvas.
                val brush = Brush.horizontalGradient(
                    colorStops = arrayOf(
                        0f to colors.panel,
                        0.5f to colors.surfaceRaised,
                        1f to colors.panel,
                    ),
                    startX = 0f,
                    endX = band,
                )
                onDrawBehind {
                    drawRect(colors.panel)
                    val travelled = phase.value * (size.width + band)
                    translate(left = travelled - band) {
                        drawRect(brush = brush, topLeft = Offset.Zero, size = Size(band, size.height))
                    }
                }
            },
    )
}

/** One sweep every 1.4 s: slow enough to read as "waiting", quick enough not to look stalled on a TV. */
private const val SWEEP_MILLIS = 1400

/** The lit band is 60% of the block, so its edges stay off-screen for most of the sweep. */
private const val BAND_FRACTION = 0.6f
