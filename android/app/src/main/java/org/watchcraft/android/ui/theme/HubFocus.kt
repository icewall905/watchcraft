package org.watchcraft.android.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The D-pad focus indication, as named values.
 *
 * `ui/common` (`FocusCard`, N-12) and every focusable piece of a screen read these instead of retyping
 * `1.06f` and `3.dp`, so a card, a button and a nav-rail item light up identically. The source is the
 * `html[data-modality='keys'] .focusable:focus` rule in `frontend/src/app.css`:
 *
 * - `transform: scale(var(--focus-scale))` — `--focus-scale` is 1.06.
 * - `box-shadow: 0 0 0 3px var(--accent)` — the amber ring.
 * - `box-shadow: 0 0 34px 6px var(--accent-glow)` — the lamp halo around it.
 * - `transition: transform 0.22s var(--ease-spring), box-shadow 0.18s var(--ease)` — the timing.
 *
 * The rule's third shadow (`0 18px 42px -8px rgba(0, 0, 0, .75)`, the lift) is not a token here: it is an
 * elevation, so N-12 draws it with `shadowElevation` and keeps this file to the ring, the halo and the
 * scale it can describe exactly.
 *
 * Material3's own indication is a ripple — plus, on some components, a thin outline — and never scales the
 * focused element, so this look cannot be expressed through `LocalIndication`: consumers apply the tokens.
 */
object HubFocus {

    /** `--focus-scale`. `.btn` raises its own copy to 1.08; the base value is what cards use. */
    const val Scale = 1.06f

    /** The amber ring width: `0 0 0 3px var(--accent)`. */
    val BorderWidth: Dp = 3.dp

    /** The halo blur radius: `0 0 34px …`. */
    val GlowRadius: Dp = 34.dp

    /** The halo spread: `0 0 … 6px …`. */
    val GlowSpread: Dp = 6.dp

    /** `transform 0.22s` — fast enough to feel immediate on a D-pad, slow enough not to snap. */
    const val ScaleDurationMs = 220

    /** `box-shadow 0.18s`, `border-color 0.18s` — the ring fades in slightly quicker than it grows. */
    const val FadeDurationMs = 180
}

/**
 * [HubFocus] resolved against the palette and the device class — the value screens actually use.
 *
 * [scale] carries the whole TV/phone difference: `app.css` only scales under
 * `html[data-modality='keys']`, so on a touch screen the ring is the indicator and nothing moves under the
 * finger.
 */
@Immutable
data class HubFocusIndication(
    /** 1.06 on TV; 1.0 on phone and tablet, where the ring is the indicator. */
    val scale: Float,
    val borderWidth: Dp,
    val borderColor: Color,
    val glowColor: Color,
    val glowRadius: Dp,
    val glowSpread: Dp,
    val scaleDurationMs: Int,
    val fadeDurationMs: Int,
) {
    /** False on touch screens: skip the scale animation entirely rather than animating to 1.0. */
    val scales: Boolean get() = scale != 1f
}

internal fun hubFocusIndication(deviceClass: HubDeviceClass, colors: HubColors): HubFocusIndication =
    HubFocusIndication(
        scale = if (deviceClass == HubDeviceClass.TV) HubFocus.Scale else 1f,
        borderWidth = HubFocus.BorderWidth,
        borderColor = colors.accent,
        glowColor = colors.accentGlow,
        glowRadius = HubFocus.GlowRadius,
        glowSpread = HubFocus.GlowSpread,
        scaleDurationMs = HubFocus.ScaleDurationMs,
        fadeDurationMs = HubFocus.FadeDurationMs,
    )
