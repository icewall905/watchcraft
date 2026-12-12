package org.watchcraft.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The two shapes a Hub screen is drawn in.
 *
 * This is the theme's own copy of the app-level `DeviceClass` (N-06, `app/DeviceClass.kt`), which is
 * detected once from `UiModeManager` and the window size and maps onto this 1:1. The theme keeps its own
 * so that `ui/theme` and `ui/common` — and every `@Preview` in them — never depend on the Application
 * container or on an Activity just to draw a card.
 *
 * `TABLET` uses the phone scale: the web's root size only grows for the 10-foot view, and a tablet held at
 * arm's length reads at the phone ramp.
 */
enum class HubDeviceClass {
    /** 10-foot: side navigation, D-pad focus, [HubTvTypography]. */
    TV,

    /** Touch: bottom bar, [HubPhoneTypography]. */
    PHONE,

    /** Touch, larger: [HubPhoneTypography]. */
    TABLET,
}

private val LocalHubColors = staticCompositionLocalOf<HubColors> {
    error("HubColors not provided: wrap the screen in HubTheme(deviceClass) { … }.")
}
private val LocalHubTypography = staticCompositionLocalOf<Typography> {
    error("HubTypography not provided: wrap the screen in HubTheme(deviceClass) { … }.")
}
private val LocalHubFocus = staticCompositionLocalOf<HubFocusIndication> {
    error("HubFocusIndication not provided: wrap the screen in HubTheme(deviceClass) { … }.")
}
private val LocalHubDeviceClass = staticCompositionLocalOf<HubDeviceClass> {
    error("HubDeviceClass not provided: wrap the screen in HubTheme(deviceClass) { … }.")
}

/**
 * The Hub theme: dark only, with the palette of `MainActivity.java:76`, a type scale chosen for the device
 * class, the Hub corner radii and the amber focus tokens.
 *
 * ```
 * HubTheme(deviceClass = deviceClass) {   // once, in the activity (N-07)
 *     HubNavHost()
 * }
 * ```
 *
 * Everything a screen paints comes from [HubTheme]: `HubTheme.colors.background`, never
 * `Color(0xFF110E26)`. Reading a token outside the theme throws rather than silently painting a default,
 * which is what keeps the "no hardcoded colours" rule enforceable.
 */
@Composable
fun HubTheme(
    deviceClass: HubDeviceClass,
    content: @Composable () -> Unit,
) {
    val typography = if (deviceClass == HubDeviceClass.TV) HubTvTypography else HubPhoneTypography
    val focus = remember(deviceClass) { hubFocusIndication(deviceClass, HubDarkColors) }
    CompositionLocalProvider(
        LocalHubColors provides HubDarkColors,
        LocalHubTypography provides typography,
        LocalHubFocus provides focus,
        LocalHubDeviceClass provides deviceClass,
    ) {
        MaterialTheme(
            colorScheme = HubDarkColorScheme,
            typography = typography,
            shapes = HubShapes.material,
            content = content,
        )
    }
}

/**
 * Read side of [HubTheme]. A `MaterialTheme`-style accessor set, so a screen names the token it wants
 * (`HubTheme.colors.accent`) instead of passing colours down through parameters.
 */
object HubTheme {

    /** The full Hub palette. Also on `MaterialTheme.colorScheme` for Material components. */
    val colors: HubColors
        @Composable
        @ReadOnlyComposable
        get() = LocalHubColors.current

    /** The scale for the current device class. Also on `MaterialTheme.typography`. */
    val typography: Typography
        @Composable
        @ReadOnlyComposable
        get() = LocalHubTypography.current

    /** Corner radii: [HubShapes.card], [HubShapes.panel], [HubShapes.hero], [HubShapes.pill]. */
    val shapes: HubShapes
        @Composable
        @ReadOnlyComposable
        get() = HubShapes

    /** Focus indication tokens: scale 1.06 and a 3 dp amber ring on TV, the ring alone on touch. */
    val focus: HubFocusIndication
        @Composable
        @ReadOnlyComposable
        get() = LocalHubFocus.current

    /** Which surface is being drawn for. */
    val deviceClass: HubDeviceClass
        @Composable
        @ReadOnlyComposable
        get() = LocalHubDeviceClass.current

    /** `deviceClass == TV`. The 10-foot checks (focus scale, nav rail) all come down to this. */
    val isTelevision: Boolean
        @Composable
        @ReadOnlyComposable
        get() = deviceClass == HubDeviceClass.TV
}
