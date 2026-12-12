package org.watchcraft.android.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Corner radii for the four container sizes the app draws, plus the pill the web uses for every button
 * and chip (`--r-pill: 999px`).
 *
 * The plan fixes the ladder at 12 / 18 / 24 / 28 dp. The web expresses the same intent in rem
 * (`--r-sm` .55, `--r-md` .9, `--r-lg` 1.35); those land at 8.8 / 14.4 / 21.6 px, so the dp ladder is the
 * rounded, Compose-native version of it rather than a different look.
 *
 * Shapes do not change between TV and phone — a 10-foot screen wants the same rounded rectangle, only
 * bigger — so this is a single immutable set rather than a per-device one.
 */
object HubShapes {

    /** 12 dp: thumbnails, badges, the smallest chips. */
    val thumbnailRadius: Dp = 12.dp

    /** 18 dp: a video card, a row tile. */
    val cardRadius: Dp = 18.dp

    /** 24 dp: a panel, a shelf background, a sheet. */
    val panelRadius: Dp = 24.dp

    /** 28 dp: the hero banner, a dialog, a full-screen overlay edge. */
    val heroRadius: Dp = 28.dp

    val thumbnail: RoundedCornerShape = RoundedCornerShape(thumbnailRadius)
    val card: RoundedCornerShape = RoundedCornerShape(cardRadius)
    val panel: RoundedCornerShape = RoundedCornerShape(panelRadius)
    val hero: RoundedCornerShape = RoundedCornerShape(heroRadius)

    /** Fully rounded: `.btn`, `.chip`, `.pill`. */
    val pill: RoundedCornerShape = RoundedCornerShape(percent = 50)

    /**
     * Material3's five slots mapped onto the ladder so built-in components (Card, Button, Sheet, Dialog)
     * land on a Hub radius instead of a Material default.
     *
     * `medium` is [cardRadius] because that is the slot `Card` reads, and [panelRadius] is `large` because
     * that is what bottom sheets read; `extraLarge` lands on [heroRadius], which is also the ceiling
     * Material's own shape scale puts on it.
     */
    internal val material: Shapes = Shapes(
        extraSmall = thumbnail,
        small = thumbnail,
        medium = card,
        large = panel,
        extraLarge = hero,
    )
}
