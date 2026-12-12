package org.watchcraft.android.ui.nav

import android.content.Context
import android.view.View
import android.widget.ImageView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import org.watchcraft.android.LineIcon
import org.watchcraft.android.ui.theme.HubTheme

/**
 * One icon of the shared line set, in Compose.
 *
 * `LineIcon` (`LineIcon.java`) is the app's only icon set — the web shell draws its whole interface with
 * it, and `Feature.icon` names these glyphs. It is an Android `Drawable`, so for now it is hosted in an
 * `ImageView` without focus or accessibility of its own: the row or button around it carries both.
 *
 * N-12's `ui/common` ports the same paths to a Compose painter; when it lands this file is deleted and the
 * two call sites ([HubNavRail], [HubBottomBar]) take that painter instead. Keeping it here rather than
 * depending on a file another ticket is writing is deliberate — the shell must build on its own.
 */
@Composable
internal fun LineGlyph(name: String, tint: Color, size: Dp, modifier: Modifier = Modifier) {
    val argb = tint.toArgb()
    AndroidView(
        modifier = modifier.size(size),
        factory = { context -> lineGlyphView(context, name, argb) },
        update = { view ->
            // Rebuilding a Drawable every recomposition would be waste; the glyph only changes with the tint.
            val key = name to argb
            if (view.tag != key) {
                view.tag = key
                view.setImageDrawable(LineIcon(name, argb))
            }
        },
    )
}

private fun lineGlyphView(context: Context, name: String, color: Int): ImageView =
    ImageView(context).apply {
        setImageDrawable(LineIcon(name, color))
        scaleType = ImageView.ScaleType.FIT_CENTER
        isFocusable = false
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        tag = name to color
    }

/**
 * The focus ring of the theme (`HubFocus`: 3 dp of amber), drawn while [focused].
 *
 * Material's indication is a ripple and never outlines the focused element, so every D-pad-reachable
 * piece of navigation draws this itself. The caller reports [focused] from `onFocusChanged`, which must
 * sit above the focusable node in the modifier chain.
 */
@Composable
internal fun Modifier.hubFocusRing(focused: Boolean, shape: Shape): Modifier =
    if (!focused) this else border(HubTheme.focus.borderWidth, HubTheme.focus.borderColor, shape)
