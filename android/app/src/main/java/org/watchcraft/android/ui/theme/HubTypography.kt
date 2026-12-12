package org.watchcraft.android.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/*
 * Two type scales, one per device class, because a 10-foot TV and a hand-held phone cannot share one.
 *
 * The web ramp lives in `frontend/src/app.css` and `frontend/src/lib/design/tokens.css`, in rem against a
 * root the web itself grows for the 10-foot view — `html { font-size: clamp(15px, 0.42vw + 10.5px, 23px) }`,
 * "≈18.5px at 1920, 15px on phones". On a phone that root is 16px, so `--fs-base` is 16sp.
 *
 * Material3 names 15 slots and the web ramp has 11 steps, so the ladder below takes the web's size wherever
 * the web names one and leaves Material's baseline in the four slots above it (`--fs-3xl`, the largest step,
 * is 35). Line heights come from `--lh-tight` 1.15, `--lh-snug` 1.3 and `--lh-body` 1.6. No size is chosen
 * by eye:
 *
 * | slot | phone | source |
 * | --- | --- | --- |
 * | displayLarge | 57 | Material baseline — no web token |
 * | displayMedium | 45 | Material baseline — no web token |
 * | displaySmall | 35 | `--fs-3xl` (2.2rem) |
 * | headlineLarge | 32 | Material baseline — no web token |
 * | headlineMedium | 28 | `--fs-xl` (1.75rem) |
 * | headlineSmall | 24 | Material baseline — no web token |
 * | titleLarge | 22 | `--fs-lg` (1.375rem) |
 * | titleMedium | 18 | `--fs-md` (1.125rem) |
 * | titleSmall | 16 | `--fs-base` (1rem) |
 * | bodyLarge | 16 | `--fs-base` |
 * | bodyMedium | 14 | `--fs-sm` (.875rem) |
 * | bodySmall | 12 | `--fs-xs` (.75rem) |
 * | labelLarge | 15 | `.btn` (.95rem) |
 * | labelMedium | 14 | `.pill` (.88rem) |
 * | labelSmall | 12 | `.tiny` (.75rem) |
 *
 * `--fs-2xl` (1.9rem, 30) is the one web step the 15-slot ladder does not need: `--fs-xl` already fills
 * headlineMedium and 30 would sit between two Material-baseline neighbours.
 */

/** Phone and tablet: the web's ramp at a 16px root. */
val HubPhoneTypography: Typography = Typography(
    displayLarge = hubText(size = 57, lineHeight = 64, weight = FontWeight.SemiBold, tracking = -0.5f),
    displayMedium = hubText(size = 45, lineHeight = 52, weight = FontWeight.SemiBold, tracking = -0.5f),
    displaySmall = hubText(size = 35, lineHeight = 40, weight = FontWeight.SemiBold, tracking = -0.5f),
    headlineLarge = hubText(size = 32, lineHeight = 38, weight = FontWeight.SemiBold, tracking = -0.25f),
    headlineMedium = hubText(size = 28, lineHeight = 34, weight = FontWeight.SemiBold, tracking = -0.25f),
    headlineSmall = hubText(size = 24, lineHeight = 30, weight = FontWeight.SemiBold, tracking = -0.25f),
    titleLarge = hubText(size = 22, lineHeight = 29, weight = FontWeight.SemiBold, tracking = -0.25f),
    titleMedium = hubText(size = 18, lineHeight = 23, weight = FontWeight.SemiBold),
    titleSmall = hubText(size = 16, lineHeight = 21, weight = FontWeight.Medium),
    bodyLarge = hubText(size = 16, lineHeight = 26),
    bodyMedium = hubText(size = 14, lineHeight = 22),
    bodySmall = hubText(size = 12, lineHeight = 19),
    labelLarge = hubText(size = 15, lineHeight = 20, weight = FontWeight.SemiBold),
    labelMedium = hubText(size = 14, lineHeight = 20, weight = FontWeight.Medium),
    labelSmall = hubText(size = 12, lineHeight = 16, weight = FontWeight.Medium, tracking = 0.5f),
)

/**
 * TV: the same ladder at the web's own 10-foot root scale — 18.5 / 16 = 1.15625, rounded to whole sp, with a
 * 14sp floor so the quietest label still reads from three metres. That is why the scale is larger rather
 * than re-derived: the product already encodes "10-foot = a bigger root" and this is that multiplication.
 *
 * `androidx.tv.material3.Typography` cannot be reused for it. In tv-material 1.1.0 the default scale is the
 * standard M3 slab (`TypeScaleTokens`: display 57/45/36 … label 14/12/11sp) — phone sizes — so a TV screen
 * built on it would come out *smaller* than the incoming phone screen instead of larger.
 */
val HubTvTypography: Typography = Typography(
    displayLarge = hubText(size = 66, lineHeight = 76, weight = FontWeight.SemiBold, tracking = -0.5f),
    displayMedium = hubText(size = 52, lineHeight = 60, weight = FontWeight.SemiBold, tracking = -0.5f),
    displaySmall = hubText(size = 40, lineHeight = 46, weight = FontWeight.SemiBold, tracking = -0.5f),
    headlineLarge = hubText(size = 37, lineHeight = 44, weight = FontWeight.SemiBold, tracking = -0.25f),
    headlineMedium = hubText(size = 32, lineHeight = 39, weight = FontWeight.SemiBold, tracking = -0.25f),
    headlineSmall = hubText(size = 28, lineHeight = 34, weight = FontWeight.SemiBold, tracking = -0.25f),
    titleLarge = hubText(size = 25, lineHeight = 33, weight = FontWeight.SemiBold, tracking = -0.25f),
    titleMedium = hubText(size = 21, lineHeight = 28, weight = FontWeight.SemiBold),
    titleSmall = hubText(size = 18, lineHeight = 24, weight = FontWeight.Medium),
    bodyLarge = hubText(size = 18, lineHeight = 29),
    bodyMedium = hubText(size = 16, lineHeight = 26),
    bodySmall = hubText(size = 14, lineHeight = 22),
    labelLarge = hubText(size = 17, lineHeight = 24, weight = FontWeight.SemiBold),
    labelMedium = hubText(size = 16, lineHeight = 22, weight = FontWeight.Medium),
    labelSmall = hubText(size = 14, lineHeight = 20, weight = FontWeight.Medium, tracking = 0.5f),
)

/*
 * Weights and tracking stand in for the web's typography where Compose has no font file to load: the web's
 * `font-weight: 560` headings become SemiBold, its `550` chips become Medium, and the `-0.012em` tracking of
 * hub headings becomes -0.5sp on display and -0.25sp on headlines and titles. `android/app/src/main/res`
 * has no `font/` directory and the APK ships no Inter or Newsreader, so both ramps use the platform sans
 * (Roboto on device) rather than a family that would render as a fallback anyway.
 */
private fun hubText(
    size: Int,
    lineHeight: Int,
    weight: FontWeight = FontWeight.Normal,
    tracking: Float = 0f,
): TextStyle = TextStyle(
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    fontWeight = weight,
    letterSpacing = tracking.sp,
)
