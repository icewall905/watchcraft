package org.watchcraft.android.ui.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import org.watchcraft.android.ui.theme.HubFocus
import org.watchcraft.android.ui.theme.HubFocusIndication
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme

/**
 * The one focusable card surface: the amber ring, the 1.06 lift and the halo of [HubTheme.focus], applied once
 * so a video card, a hero's Play button and a retry button light up the same way.
 *
 * ### Why this is a component and not a `Modifier`
 *
 * The web states the look in one CSS rule (`html[data-modality='keys'] .focusable:focus` in
 * `frontend/src/app.css`): `transform: scale(var(--focus-scale))`, `box-shadow: 0 0 0 3px var(--accent)`,
 * `0 0 34px 6px var(--accent-glow)`. Compose has no "this element scales when focused", so a card has to own
 * its focus state — and owning it in one place is what keeps a second, hand-rolled focus style from appearing
 * on the next screen. All four values come from [HubTheme.focus]; nothing here retypes `1.06` or `3.dp`.
 *
 * ### What it costs per frame
 *
 * Focus is a `Boolean` from the interaction source, so *changing* focus recomposes this composable once. The
 * values that move afterwards — the scale and the ring's alpha — are read inside a `graphicsLayer` block and
 * inside a draw block, never in composition: a whole focus animation invalidates draw only, and the card's
 * content is not recomposed on any frame of it. The ring is drawn rather than laid out, so the card's measured
 * size is identical focused and unfocused and a LazyRow never relayouts because of a D-pad move.
 *
 * ### Touch
 *
 * [HubTheme.focus] resolves to `scale = 1` on phones and tablets, so nothing moves under a finger; there the
 * ring is the indicator and the platform ripple is left in place. On TV the ripple is off — the ring is the
 * feedback, as on the web — and no scale animation is created at all rather than an animation to 1.0.
 *
 * @param onClick what D-pad OK or a tap does. The card is one click target, like the web's stretched link.
 * @param onLongClick a press held on the card, or `null` for a card with no menu. Touch only: a remote's long
 *   press is the key handler a screen installs itself (`ui/home`'s `HoldToOpen`), because Compose's click handling
 *   does not turn a held D-pad centre into a long click. `null` is the default and leaves the card exactly as it
 *   was — one click target, no gesture to wait out.
 * @param cornerRadius the card's radius from [HubShapes]; the ring follows it and is drawn *outside* the card,
 *   like a `box-shadow` spread, so a row must leave [HubMetrics.focusRoom] around its cards.
 * @param focusRequester the handle a shelf uses to put focus back on this card after playback (see
 *   [ShelfRow]); `null` when nothing needs to address the card.
 * @param onFocusChanged reported on every focus move, so a shelf can remember which card was left focused. A
 *   plain callback rather than a composable read, so the caller decides whether that write costs anything.
 */
@Composable
fun FocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = HubShapes.cardRadius,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    onFocusChanged: ((Boolean) -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val focus = HubTheme.focus
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val focused by interactionSource.collectIsFocusedAsState()
    val visual = rememberFocusVisual(focused, focus)

    Box(
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .hubFocusVisual(visual, focus, shape)
            .onFocusChanged { state -> onFocusChanged?.invoke(state.isFocused) }
            .semantics(mergeDescendants = true) {}
            // `combinedClickable`, not `clickable`: a card with a menu has to be able to tell a press from a
            // hold, and on a phone there is no MENU key and no focused card to hold OK on. With `onLongClick` at
            // `null` this is `clickable` with one more defaulted argument — the gesture waits for nothing.
            .combinedClickable(
                interactionSource = interactionSource,
                indication = if (HubTheme.isTelevision) null else ripple(),
                enabled = enabled,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        content = content,
    )
}

/**
 * The animated part of a focus indication, as two [State]s.
 *
 * Deliberately not read in composition anywhere: [FocusCard] and [HubButton] hand this straight to
 * [hubFocusVisual], whose lambdas read it in the draw phase.
 */
internal class FocusVisual(
    val scale: State<Float>,
    val ringAlpha: State<Float>,
)

/** `scale = 1`, shared: the device classes that do not scale should not allocate an animation for it. */
private val NoScale: State<Float> = mutableFloatStateOf(1f)

/**
 * Tracks [focused] into the two values the indication animates: the scale at
 * [HubFocusIndication.scaleDurationMs] and the ring's alpha at [HubFocusIndication.fadeDurationMs].
 *
 * On a device class whose [HubFocusIndication.scales] is false — phone, tablet — the scale is the constant
 * [NoScale] instead of an `animateFloatAsState`, so a phone list of cards carries no extra animation state.
 */
@Composable
internal fun rememberFocusVisual(focused: Boolean, focus: HubFocusIndication): FocusVisual {
    val scale = if (focus.scales) {
        animateFloatAsState(
            targetValue = if (focused) focus.scale else 1f,
            animationSpec = tween(durationMillis = focus.scaleDurationMs),
            label = "hubFocusScale",
        )
    } else {
        NoScale
    }
    val ringAlpha = animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(durationMillis = focus.fadeDurationMs),
        label = "hubFocusRing",
    )
    return remember(scale, ringAlpha) { FocusVisual(scale = scale, ringAlpha = ringAlpha) }
}

/**
 * Applies [HubFocus] to this element: the scale and the glow on the layer, the ring in the draw phase.
 *
 * The block given to [graphicsLayer] and the block given to [drawWithContent] both run *outside* composition,
 * which is the whole point — reading [visual] there means a focus animation never recomposes or relayouts
 * anything.
 *
 * The halo is an elevation shadow rather than a blur: Compose has no `box-shadow: 0 0 34px 6px`, and a
 * `BlurMaskFilter` is not honoured on a hardware canvas, so the web's 34 px glow at 50% amber becomes a
 * coloured shadow of `GlowSpread × 2` (12 dp). Below API 28 a shadow cannot be coloured, so a TV set there
 * gets the ring alone — the touch look — rather than a black smudge.
 */
internal fun Modifier.hubFocusVisual(
    visual: FocusVisual,
    focus: HubFocusIndication,
    shape: Shape,
): Modifier {
    val haloElevation: Dp = focus.glowSpread * 2
    return this
        .graphicsLayer {
            val currentScale = visual.scale.value
            scaleX = currentScale
            scaleY = currentScale
            val halo = visual.ringAlpha.value
            shadowElevation = if (halo > 0f) halo * haloElevation.toPx() else 0f
            this.shape = shape
            ambientShadowColor = focus.glowColor
            spotShadowColor = focus.glowColor
        }
        .drawWithContent {
            drawContent()
            val alpha = visual.ringAlpha.value
            if (alpha <= 0f) return@drawWithContent
            drawFocusRing(shape, focus.borderColor, focus.borderWidth.toPx(), alpha)
        }
}

/**
 * Draws [shape]'s outline as a ring of [strokeWidth] px sitting *outside* this element, the way
 * `box-shadow: 0 0 0 3px` spreads outward from a border box.
 *
 * A rounded outline is inflated — box and corner radius both — so the ring's inner edge meets the element's
 * edge and a pill stays a pill. Only the uniform corner radius is inflated: every shape in `ui/common` is
 * uniform, and a per-corner one would need four radii passed to a draw call that takes one. A generic path
 * outline cannot be inflated without re-tessellating it, so it is stroked on the outline itself and the ring
 * straddles the edge by half a stroke; nothing in `ui/common` passes one today.
 */
private fun DrawScope.drawFocusRing(
    shape: Shape,
    color: Color,
    strokeWidth: Float,
    alpha: Float,
) {
    if (strokeWidth <= 0f) return
    val half = strokeWidth / 2f
    val ringColor = color.copy(alpha = color.alpha * alpha)
    when (val outline = shape.createOutline(size, layoutDirection, this)) {
        is Outline.Rounded -> {
            val box = outline.roundRect
            val radius = box.topLeftCornerRadius
            drawRoundRect(
                color = ringColor,
                topLeft = Offset(box.left - half, box.top - half),
                size = Size(box.width + strokeWidth, box.height + strokeWidth),
                cornerRadius = CornerRadius(radius.x + half, radius.y + half),
                style = Stroke(width = strokeWidth),
            )
        }

        is Outline.Rectangle -> drawRect(
            color = ringColor,
            topLeft = Offset(-half, -half),
            size = Size(size.width + strokeWidth, size.height + strokeWidth),
            style = Stroke(width = strokeWidth),
        )

        is Outline.Generic -> drawPath(
            path = outline.path,
            color = ringColor,
            style = Stroke(width = strokeWidth),
        )
    }
}
