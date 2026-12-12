package org.watchcraft.android.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme

/**
 * The error state every native screen shows instead of an empty page: what went wrong, said in one line, and
 * one focusable thing to do about it.
 *
 * The retry is a [HubButton], so on a TV it takes focus and lights up like every other control — an error page
 * whose only button cannot be found with a D-pad is a dead end, which is exactly what the Java shell's
 * `showError`-style text-only failures were.
 *
 * [onRetry] is nullable because not every failure is retryable: a 404 or a screen whose data was withdrawn has
 * nothing to try again, and it then draws the message alone rather than a button that cannot help.
 *
 * @param message the sentence a viewer reads. The screens pass their own words — this component does not
 *   invent copy for an unknown failure.
 * @param title the shorter line above it; the default is deliberately plain.
 * @param glyph the mark in the circle: [HubGlyph.REFRESH] for a failed load, [HubGlyph.SERVER] for a server
 *   that will not answer, [HubGlyph.SEARCH] for a search that found nothing.
 * @param retryFocusRequester the handle a screen uses to put initial focus on the retry, so a D-pad user does
 *   not have to hunt for the only control on the page.
 */
@Composable
fun ErrorState(
    message: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
    title: String = "Something went wrong",
    retryLabel: String = "Try again",
    glyph: HubGlyph = HubGlyph.REFRESH,
    retryFocusRequester: FocusRequester? = null,
) {
    val colors = HubTheme.colors
    val gutter = HubMetrics.gutter(HubTheme.deviceClass)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = gutter, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .background(colors.badSurface, HubShapes.pill)
                .border(1.dp, colors.bad.copy(alpha = 0.45f), HubShapes.pill),
            contentAlignment = Alignment.Center,
        ) {
            HubIcon(
                glyph = glyph,
                modifier = Modifier.size(26.dp),
                tint = colors.bad,
            )
        }
        Text(
            text = title,
            style = HubTheme.typography.titleMedium,
            color = colors.text,
            textAlign = TextAlign.Center,
        )
        Text(
            text = message,
            style = HubTheme.typography.bodyMedium,
            color = colors.textMuted,
            textAlign = TextAlign.Center,
            maxLines = 4,
        )
        if (onRetry != null) {
            Spacer(Modifier.height(2.dp))
            HubButton(
                label = retryLabel,
                onClick = onRetry,
                primary = true,
                focusRequester = retryFocusRequester,
            )
        }
    }
}

/**
 * The empty state's twin, for the screens that need one and for the same reason: a heading, a sentence and an
 * optional action, laid out like [ErrorState] without the red.
 *
 * It lives here rather than in a screen because "there is nothing in this list" has to look the same on all of
 * them, and because the plan's rule 4 asks every screen for one.
 */
@Composable
fun EmptyState(
    message: String,
    modifier: Modifier = Modifier,
    title: String = "Nothing here yet",
    glyph: HubGlyph = HubGlyph.SPARK,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = HubTheme.colors
    val gutter = HubMetrics.gutter(HubTheme.deviceClass)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = gutter, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .background(colors.surfaceRaised, HubShapes.pill)
                .border(1.dp, colors.lineStrong, HubShapes.pill),
            contentAlignment = Alignment.Center,
        ) {
            HubIcon(
                glyph = glyph,
                modifier = Modifier.size(26.dp),
                tint = colors.textMuted,
            )
        }
        Text(
            text = title,
            style = HubTheme.typography.titleMedium,
            color = colors.text,
            textAlign = TextAlign.Center,
        )
        Text(
            text = message,
            style = HubTheme.typography.bodyMedium,
            color = colors.textMuted,
            textAlign = TextAlign.Center,
            maxLines = 4,
        )
        if (action != null) {
            Spacer(Modifier.height(2.dp))
            action()
        }
    }
}
