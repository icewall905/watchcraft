package org.watchcraft.android.ui.common

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.watchcraft.android.ui.theme.HubDeviceClass

/**
 * The sizes `ui/common` draws at, per device class — the Compose version of the three custom properties the
 * web shell lays cards out with in `frontend/src/app.css`.
 *
 * The values come from those formulas rather than from taste:
 *
 * - `--card-w: clamp(15rem, 17vw + 6rem, 22rem)`. On the 960 dp-wide TV surface the middle term wins, and at
 *   the 10-foot root (18.5 px) it is 277.5 dp → [TV_CARD_WIDTH] = 280 dp. On a 411 dp handset the floor
 *   wins: 15rem × 16 px = 240 dp → [PHONE_CARD_WIDTH].
 * - `.scroller { gap: clamp(0.9rem, 1.3vw, 1.6rem) }`: 16.7 dp on the TV, 14.4 dp on the phone.
 * - `--gutter: clamp(1rem, 3.2vw, 4rem)`: 30.7 dp on the TV, 16 dp on the phone.
 * - The hero's `clamp(20rem, 46vh, 34rem)`: 370 dp at the 10-foot root on a 1080p set, 320 dp on the phone.
 *
 * The heights are not web numbers: every thumbnail is `aspect-ratio: 16 / 9`, so a card's height follows
 * from its width and [thumbHeight] computes it once instead of each card re-deriving the ratio.
 *
 * Everything is a `Dp` returned from a pure function — no `data class` to allocate per recomposition, and no
 * `CompositionLocal` to add to `ui/theme` for it.
 */
object HubMetrics {

    /** `--card-w` at the 10-foot root, rounded: 277.5 dp. */
    val TV_CARD_WIDTH: Dp = 280.dp

    /** `--card-w`'s floor at the phone root: 15rem × 16 px. */
    val PHONE_CARD_WIDTH: Dp = 240.dp

    /** `aspect-ratio: 16 / 9` on `.thumb`. */
    const val THUMB_ASPECT: Float = 16f / 9f

    /** `--card-w` for [deviceClass]. Tablets read at the phone ramp, like the type scale. */
    fun cardWidth(deviceClass: HubDeviceClass): Dp =
        if (deviceClass == HubDeviceClass.TV) TV_CARD_WIDTH else PHONE_CARD_WIDTH

    /** The height of a card's thumbnail: [width] over 16:9. */
    fun thumbHeight(width: Dp): Dp = width / THUMB_ASPECT

    /** `.scroller` gap. */
    fun gap(deviceClass: HubDeviceClass): Dp =
        if (deviceClass == HubDeviceClass.TV) 16.dp else 14.dp

    /** `--gutter`: the page margin a row's header and its first card start from. */
    fun gutter(deviceClass: HubDeviceClass): Dp =
        if (deviceClass == HubDeviceClass.TV) 30.dp else 16.dp

    /** The hero's `clamp(20rem, 46vh, 34rem)` at each root size. */
    fun heroHeight(deviceClass: HubDeviceClass): Dp = when (deviceClass) {
        HubDeviceClass.TV -> 370.dp
        HubDeviceClass.PHONE -> 320.dp
        HubDeviceClass.TABLET -> 360.dp
    }

    /** `.btn.big` / `.btn` minimum heights at each root size, rounded. */
    fun buttonMinHeight(deviceClass: HubDeviceClass): Dp =
        if (deviceClass == HubDeviceClass.TV) 60.dp else 52.dp

    /**
     * The room a LazyRow must leave around its cards so the focus ring and the 1.06 scale are not clipped by
     * the row's own bounds: half of `HubFocus.BorderWidth` plus the growth of the tallest side when the card
     * scales — 10 dp covers both, and the 12 dp halo shadow's outer edge is the one part the row still trims.
     */
    val focusRoom: Dp = 10.dp
}
