package org.watchcraft.android.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The theme's own specimen sheet: one preview per device class, so a change to a colour, a step of the type
 * ramp, a radius or the focus ring is visible without an emulator.
 *
 * Phone is a 411 × 891 dp handset; TV is a 960 × 540 dp Android TV surface (a 1080p set at density 2, what
 * the `android-tv` emulator reports). Both draw the same sheet, which is the point: only the scale changes.
 */
@Preview(name = "Phone", group = "Hub theme", device = "spec:width=411dp,height=891dp,dpi=420")
@Composable
private fun HubThemePhonePreview() {
    HubThemeSpecimen(HubDeviceClass.PHONE)
}

@Preview(name = "TV 1080p", group = "Hub theme", device = "spec:width=960dp,height=540dp,dpi=320")
@Composable
private fun HubThemeTvPreview() {
    HubThemeSpecimen(HubDeviceClass.TV)
}

@Composable
private fun HubThemeSpecimen(deviceClass: HubDeviceClass) {
    HubTheme(deviceClass) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(HubTheme.colors.background)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "HubTheme · ${deviceClass.name}",
                style = HubTheme.typography.headlineSmall,
                color = HubTheme.colors.text,
            )
            PaletteStrip()
            Text(
                text = "bg · panel · surface-2 · line · accent · AI · ok · bad",
                style = HubTheme.typography.labelSmall,
                color = HubTheme.colors.textFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TypeRamp()
            ShapeLadder()
            FocusRingSample()
        }
    }
}

@Composable
private fun PaletteStrip() {
    val colors = HubTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            colors.background,
            colors.panel,
            colors.surfaceRaised,
            colors.line,
            colors.accent,
            colors.ai,
            colors.ok,
            colors.bad,
        ).forEach { color -> Swatch(color = color) }
    }
}

@Composable
private fun Swatch(color: Color) {
    Box(
        Modifier
            .size(width = 40.dp, height = 24.dp)
            .background(color, HubShapes.thumbnail),
    )
}

@Composable
private fun TypeRamp() {
    val typography = HubTheme.typography
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        RampLine("displaySmall", typography.displaySmall)
        RampLine("headlineMedium", typography.headlineMedium)
        RampLine("titleLarge", typography.titleLarge)
        RampLine("bodyLarge", typography.bodyLarge)
        RampLine("labelLarge", typography.labelLarge)
    }
}

@Composable
private fun RampLine(name: String, style: TextStyle) {
    Text(
        text = "$name · ${style.fontSize.value.toInt()}/${style.lineHeight.value.toInt()}",
        style = style,
        color = HubTheme.colors.text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ShapeLadder() {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ShapeStep(HubShapes.thumbnailRadius, HubShapes.thumbnail)
        ShapeStep(HubShapes.cardRadius, HubShapes.card)
        ShapeStep(HubShapes.panelRadius, HubShapes.panel)
        ShapeStep(HubShapes.heroRadius, HubShapes.hero)
    }
}

@Composable
private fun ShapeStep(radius: Dp, shape: RoundedCornerShape) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(
            Modifier
                .size(width = 34.dp, height = 26.dp)
                .background(HubTheme.colors.surfaceRaised, shape)
                .border(1.dp, HubTheme.colors.lineStrong, shape),
        )
        Text(
            text = radius.value.toInt().toString(),
            style = HubTheme.typography.labelSmall,
            color = HubTheme.colors.textMuted,
        )
    }
}

/**
 * What a focused card looks like: the amber ring of [HubFocus.BorderWidth] and the halo, at the scale the
 * current device class applies. N-12 draws this with `graphicsLayer`; the preview only proves the tokens
 * are all present and come from the palette.
 */
@Composable
private fun FocusRingSample() {
    val focus = HubTheme.focus
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(width = 96.dp, height = 44.dp)
                .background(HubTheme.colors.panel, HubShapes.card)
                .border(focus.borderWidth, focus.borderColor, HubShapes.card),
        )
        Text(
            text = "focus · scale ${focus.scale} · ring ${focus.borderWidth.value.toInt()}dp " +
                "· ${focus.scaleDurationMs}ms",
            style = HubTheme.typography.labelMedium,
            color = HubTheme.colors.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
