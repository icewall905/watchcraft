package org.watchcraft.android.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme

/**
 * A `.btn` from `frontend/src/app.css`: a pill, `--surface-2` with a `--line-strong` hairline, or `--accent`
 * with `--accent-ink` text for `.btn.primary`.
 *
 * Internal to `ui/common` on purpose. The hero's Play button and the error state's Retry button are the same
 * control, and both must light up like a card — but a screen that wants a button for its own purpose (the menu
 * in N-11, the watch screen in N-16) should design it against that screen's own reference rather than inherit
 * this one by accident. If a third component here needs it, it is already here.
 *
 * Focus is [FocusCard]'s: the same ring, the same 1.06 lift on TV, the same tokens. A button is not restyled.
 */
@Composable
internal fun HubButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
) {
    val colors = HubTheme.colors
    val focus = HubTheme.focus
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val visual = rememberFocusVisual(focused, focus)
    val minHeight = HubMetrics.buttonMinHeight(HubTheme.deviceClass)

    Box(
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .hubFocusVisual(visual, focus, HubShapes.pill)
            .background(if (primary) colors.accent else colors.surfaceRaised, HubShapes.pill)
            .border(1.dp, if (primary) Color.Transparent else colors.lineStrong, HubShapes.pill)
            .heightIn(min = minHeight)
            .semantics(mergeDescendants = true) {}
            .clickable(
                interactionSource = interactionSource,
                indication = if (HubTheme.isTelevision) null else ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 26.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = HubTheme.typography.labelLarge,
            color = if (primary) colors.accentInk else colors.text,
            maxLines = 1,
        )
    }
}
