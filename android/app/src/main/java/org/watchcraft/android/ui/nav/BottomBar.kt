package org.watchcraft.android.ui.nav

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.watchcraft.android.ui.theme.HubTheme

/**
 * The phone and tablet navigation: the bottom bar of v0.1.29, in Compose.
 *
 * Same four slots as [HubNavRail] plus "More" last, honours whatever the user chose in "Customise the
 * bottom bar" (the paths live in settings, `Navigation.restore` decides which ones are legal), and lights
 * the slot the current page belongs to — including the old rule that every watch page counts as the Watch
 * slot (`selectedSlot`). Five narrow targets is what the shipped shell has always given a phone, and the
 * labels are the feature titles the settings screen already shows, so nothing here is a new idea a viewer
 * has to learn.
 *
 * One visible difference from the Java bar: a slot holding `/` is labelled with its feature title ("The Screen")
 * rather than "Watch ▴", and carries no chevron even though the tap now opens the Watch sheet again
 * (`HubShell.onOpenWatch`, the Java's `showTvMenu`). The label was left as it is on purpose: the sheet's first row
 * is The Screen, so the chevron is decoration, and renaming a tab a viewer already knows is a bigger change than
 * this pass makes.
 */
@Composable
fun HubBottomBar(
    destinations: List<HubDestination>,
    selected: Int,
    onSelect: (HubDestination) -> Unit,
    modifier: Modifier = Modifier,
    onOpenMenu: (() -> Unit)? = null,
) {
    val moreIndex = destinations.size
    NavigationBar(
        modifier = modifier.fillMaxWidth(),
        containerColor = HubTheme.colors.backgroundDeep,
        contentColor = HubTheme.colors.text,
    ) {
        destinations.forEachIndexed { index, destination ->
            Tab(
                label = destination.label,
                icon = destination.icon,
                selected = selected == index,
                onClick = { onSelect(destination) },
            )
        }
        if (onOpenMenu != null) {
            Tab(label = "More", icon = "more", selected = selected == moreIndex, onClick = onOpenMenu)
        }
    }
}

@Composable
private fun RowScope.Tab(
    label: String,
    icon: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = {
            LineGlyph(
                name = icon,
                tint = if (selected) HubTheme.colors.accent else HubTheme.colors.textMuted,
                size = 24.dp,
            )
        },
        // "The Front Page" on a 360 dp phone is one line and an ellipsis, exactly like the Java label.
        label = { Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = NavigationBarItemDefaults.colors(
            selectedIconColor = HubTheme.colors.accent,
            selectedTextColor = HubTheme.colors.accent,
            unselectedIconColor = HubTheme.colors.textMuted,
            unselectedTextColor = HubTheme.colors.textMuted,
            indicatorColor = HubTheme.colors.panel,
        ),
    )
}
