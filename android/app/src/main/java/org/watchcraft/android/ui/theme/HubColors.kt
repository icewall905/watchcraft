package org.watchcraft.android.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * The Hub palette — "projector lamp in a dark room" (`frontend/src/app.css` line 1): an ink-violet room,
 * glass panels, and one warm lamp-amber accent for focus and primary actions.
 *
 * Every value is copied from one of two files; none is invented:
 *
 * - `MainActivity.java:76` — the seven constants the WebView shell paints with (`BG`, `PANEL`, `TEXT`,
 *   `MUTED`, `AMBER`, `LINE`, `INK`). They win wherever they disagree with the web, because the shell is
 *   what the TV shows today and this theme replaces it in place (`INK` is `#211706` here, `--accent-ink`
 *   is `#1c1205` on the web).
 * - `frontend/src/app.css` `:root` — the tokens those constants were taken from, plus the surfaces, state
 *   colours and ambient washes the Java shell never needed. `frontend/src/lib/design/tokens.css` only
 *   adds aliases (`--bg` → `--bg-0`, `--border` → `--line`, `--success` → `--ok`) and type/space scales,
 *   so it contributes no colour this file lacks.
 *
 * Translucent tokens keep their alpha instead of being pre-composited onto the background: the web paints
 * `--surface` and `--line-strong` over whatever sits behind them, so Compose does the same.
 */
@Immutable
data class HubColors(
    /** `--bg-0`: the darkest room tone, behind the app bar and under dialogs. */
    val backgroundDeep: Color,
    /** `BG` / `--bg-1`: the window background. */
    val background: Color,
    /** `--bg-2`: a slightly lifted room tone for section blocks. */
    val backgroundRaised: Color,
    /** `PANEL` / `--surface-solid`: an opaque panel, the base for cards and sheets. */
    val panel: Color,
    /** `--surface`: the glass panel fill. Translucent, meant to sit on [background]. */
    val surface: Color,
    /** `--surface-2`: the second glass tone, the fill of `.btn` and chips. */
    val surfaceRaised: Color,
    /** `--surface-hi`: the hover/selected glass tone. */
    val surfaceHighlight: Color,
    /** `TEXT` / `--text`: primary text. */
    val text: Color,
    /** `MUTED` / `--muted`: secondary text, timestamps, durations. */
    val textMuted: Color,
    /** `--faint`: tertiary text, the quietest label that is still meant to be read. */
    val textFaint: Color,
    /** `LINE`: hairlines and dividers. */
    val line: Color,
    /** `--line-strong`: the border of an interactive element. Translucent. */
    val lineStrong: Color,
    /** `AMBER` / `--accent`: the lamp. Focus rings, primary actions, progress. */
    val accent: Color,
    /** `--accent-2`: the lighter amber of a hovered primary action. */
    val accentSoft: Color,
    /** `INK` / `--accent-ink`: text and icons drawn *on* [accent]. */
    val accentInk: Color,
    /** `--accent-glow`: the halo cast by the focus ring. Translucent. */
    val accentGlow: Color,
    /** `--ai`: the violet that marks machine-written copy, the secondary accent. */
    val ai: Color,
    /** `--ok`: success. */
    val ok: Color,
    /** `--warn`: warning. */
    val warn: Color,
    /** `--bad`: error and destructive actions. */
    val bad: Color,
    /** `.btn.danger` text: the readable tint of [bad] on a filled danger surface. */
    val badInk: Color,
    /** `.btn.danger` fill: [bad] at 12%, the destructive button surface. */
    val badSurface: Color,
    /** `--info`: informational. */
    val info: Color,
    /** `--ambient-1`: the violet wash behind a hero. Translucent. */
    val ambient1: Color,
    /** `--ambient-2`: the rose wash behind a hero. Translucent. */
    val ambient2: Color,
    /** `--ambient-3`: the indigo wash behind a hero. Translucent. */
    val ambient3: Color,
)

/**
 * The one palette. The app is dark only: no light scheme is designed, so none is offered — a half-known
 * light theme would be a palette invented on the spot.
 */
val HubDarkColors: HubColors = HubColors(
    // BG, PANEL, TEXT, MUTED, AMBER, LINE, INK from MainActivity.java:76.
    background = Color(0xFF110E26),
    panel = Color(0xFF1B1740),
    text = Color(0xFFF0EDFF),
    textMuted = Color(0xFFAAA4D2),
    accent = Color(0xFFFFB547),
    line = Color(0xFF383252),
    accentInk = Color(0xFF211706),
    // The rest of frontend/src/app.css :root.
    backgroundDeep = Color(0xFF0A0817), // --bg-0
    backgroundRaised = Color(0xFF1A1638), // --bg-2
    surface = Color(0x8C201B46), // --surface   rgba(32, 27, 70, .55)
    surfaceRaised = Color(0x8C342D69), // --surface-2 rgba(52, 45, 105, .55)
    surfaceHighlight = Color(0x73504696), // --surface-hi rgba(80, 70, 150, .45)
    textFaint = Color(0xFF716B9C), // --faint
    lineStrong = Color(0x47BEB2FF), // --line-strong rgba(190, 178, 255, .28)
    accentSoft = Color(0xFFFFD38A), // --accent-2
    accentGlow = Color(0x80FFB547), // --accent-glow rgba(255, 181, 71, .5)
    ai = Color(0xFF9D86FF), // --ai
    ok = Color(0xFF3DDC97), // --ok
    warn = Color(0xFFFFCF5C), // --warn
    bad = Color(0xFFFF5C7A), // --bad
    badInk = Color(0xFFFFD1D9), // .btn.danger color
    badSurface = Color(0x1FFF5C7A), // .btn.danger background rgba(255, 92, 122, .12)
    info = Color(0xFF6CC6FF), // --info
    ambient1 = Color(0x387C5CFF), // --ambient-1 rgba(124, 92, 255, .22)
    ambient2 = Color(0x14FF78B4), // --ambient-2 rgba(255, 120, 180, .08)
    ambient3 = Color(0x403C28A0), // --ambient-3 rgba(60, 40, 160, .25)
)

/**
 * Material3's slots filled from [HubDarkColors], so no component can fall back to the baseline
 * grey-violet tonal palette and no screen has to restate a colour.
 *
 * Slots the web has no token for borrow the nearest real surface rather than a new colour: secondary and
 * tertiary "containers" are the glass panel, and the error container is the `.btn.danger` fill. Amber is
 * *not* set as `surfaceTint` — on the web an elevated panel stays violet, so tinting it amber with
 * elevation would be a new look.
 */
val HubDarkColorScheme: ColorScheme = darkColorScheme(
    primary = HubDarkColors.accent,
    onPrimary = HubDarkColors.accentInk,
    primaryContainer = HubDarkColors.accentSoft,
    onPrimaryContainer = HubDarkColors.accentInk,
    inversePrimary = HubDarkColors.accentSoft,
    secondary = HubDarkColors.ai,
    onSecondary = HubDarkColors.backgroundDeep,
    secondaryContainer = HubDarkColors.surfaceRaised,
    onSecondaryContainer = HubDarkColors.text,
    tertiary = HubDarkColors.info,
    onTertiary = HubDarkColors.backgroundDeep,
    tertiaryContainer = HubDarkColors.surfaceRaised,
    onTertiaryContainer = HubDarkColors.text,
    background = HubDarkColors.background,
    onBackground = HubDarkColors.text,
    surface = HubDarkColors.panel,
    onSurface = HubDarkColors.text,
    surfaceVariant = HubDarkColors.surfaceRaised,
    onSurfaceVariant = HubDarkColors.textMuted,
    surfaceTint = HubDarkColors.panel,
    inverseSurface = HubDarkColors.text,
    inverseOnSurface = HubDarkColors.background,
    error = HubDarkColors.bad,
    onError = HubDarkColors.backgroundDeep,
    errorContainer = HubDarkColors.badSurface,
    onErrorContainer = HubDarkColors.badInk,
    outline = HubDarkColors.line,
    outlineVariant = HubDarkColors.lineStrong,
    scrim = HubDarkColors.backgroundDeep,
    surfaceBright = HubDarkColors.panel,
    surfaceDim = HubDarkColors.backgroundDeep,
    surfaceContainerLowest = HubDarkColors.backgroundDeep,
    surfaceContainerLow = HubDarkColors.background,
    surfaceContainer = HubDarkColors.backgroundRaised,
    surfaceContainerHigh = HubDarkColors.panel,
    surfaceContainerHighest = HubDarkColors.surfaceHighlight,
)
