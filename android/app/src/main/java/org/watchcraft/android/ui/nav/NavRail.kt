package org.watchcraft.android.ui.nav

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.watchcraft.android.ui.theme.HubTheme

/**
 * The television's navigation: a rail down the left edge, driven by a D-pad.
 *
 * It is the bottom bar of the old shell stood on its side — the same four customisable slots in the same
 * order, with "More" last — because that is what a viewer already knows, and because the slots are a device
 * setting (`navigation_slot_*`) that has to keep working (`Navigation.restore`). A phone gets
 * [HubBottomBar] built from the same [HubDestination] list, so the two layouts cannot disagree about what a
 * slot is.
 *
 * Focus, which is the point on a TV:
 *
 * - The rail takes focus on the current page's item when the shell first appears, so a remote never starts
 *   on nothing. It composes before the screen inside the `NavHost`, so a screen that sets its own initial
 *   focus still wins — the later request is the one the focus system honours.
 * - The item the remote is on is kept in `rememberSaveable`, so a rotation or a process death puts it back
 *   where it was (rule 4 of the plan: "initial focus set").
 * - "System" is the last item, always present when the shell passes [onOpenSystem]: the remote-only way into
 *   Android's settings (`ui/menu`'s System sheet).
 * - Focus that has moved into the page is never pulled back here. Restoring focus *inside* a screen is that
 *   screen's job (`focusRestorer`, N-12/N-13); the rail only owns its own column.
 */
@Composable
fun HubNavRail(
    destinations: List<HubDestination>,
    selected: Int,
    onSelect: (HubDestination) -> Unit,
    modifier: Modifier = Modifier,
    onOpenMenu: (() -> Unit)? = null,
    onOpenSystem: (() -> Unit)? = null,
) {
    val moreIndex = destinations.size
    val hasMore = onOpenMenu != null
    val systemIndex = moreIndex + if (hasMore) 1 else 0
    val itemCount = systemIndex + if (onOpenSystem != null) 1 else 0
    val requesters = remember(itemCount) { List(itemCount) { FocusRequester() } }
    // The item the remote should start on: the current page's, or "More" when the page has no slot of its
    // own. Never an index without an item composed — a `FocusRequester` with no node attached throws.
    val initialFocus = when {
        selected in destinations.indices -> selected
        hasMore -> moreIndex
        else -> 0
    }
    var lastFocused by rememberSaveable { mutableIntStateOf(initialFocus) }

    LaunchedEffect(itemCount) {
        if (itemCount > 0) requesters[lastFocused.coerceIn(0, itemCount - 1)].requestFocus()
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(RailWidth)
            .background(HubTheme.colors.backgroundDeep)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        destinations.forEachIndexed { index, destination ->
            RailItem(
                label = destination.label,
                icon = destination.icon,
                selected = selected == index,
                onClick = { onSelect(destination) },
                focusRequester = requesters[index],
                onFocused = { lastFocused = index },
            )
        }
        if (onOpenMenu != null) {
            RailItem(
                label = "More",
                icon = "more",
                selected = selected == moreIndex,
                onClick = onOpenMenu,
                focusRequester = requesters[moreIndex],
                onFocused = { lastFocused = moreIndex },
            )
        }
        if (onOpenSystem != null) {
            // Pinned to the bottom edge: a remote reaches it with a few Downs from anywhere in the rail, and it is
            // never one of the four customisable slots, so no setting can remove the way out.
            Spacer(Modifier.weight(1f))
            RailItem(
                label = "System",
                icon = "settings",
                selected = false,
                onClick = onOpenSystem,
                focusRequester = requesters[systemIndex],
                onFocused = { lastFocused = systemIndex },
            )
        }
    }
}

@Composable
private fun RailItem(
    label: String,
    icon: String,
    selected: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
) {
    val focus = HubTheme.focus
    val shape = HubTheme.shapes.panel
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) focus.scale else 1f,
        animationSpec = tween(focus.scaleDurationMs),
        label = "railItemScale",
    )
    val color = if (selected || focused) HubTheme.colors.accent else HubTheme.colors.textMuted
    Column(
        modifier = Modifier
            .width(RailItemWidth)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .focusRequester(focusRequester)
            .clip(shape)
            .background(if (selected) HubTheme.colors.panel else Color.Transparent, shape)
            .hubFocusRing(focused, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LineGlyph(name = icon, tint = color, size = 24.dp)
        Text(
            text = label,
            style = HubTheme.typography.labelSmall,
            color = color,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** Wide enough for a two-line label at 10-foot type, narrow enough to leave the page the screen. */
private val RailWidth = 104.dp
private val RailItemWidth = 92.dp
