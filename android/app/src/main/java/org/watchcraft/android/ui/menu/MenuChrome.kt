package org.watchcraft.android.ui.menu

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import org.watchcraft.android.ServerAddress
import org.watchcraft.android.ui.common.HubGlyph
import org.watchcraft.android.ui.common.HubIcon
import org.watchcraft.android.ui.common.hubFocusVisual
import org.watchcraft.android.ui.common.rememberFocusVisual
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme

/**
 * The sheet's chrome: the dimmed screen, the panel, a row, a heading and a button — the Compose shape of
 * `openSheet`/`showSheet`/`sheetRow`/`action` (`MainActivity.java:348-380`).
 *
 * ### The look
 *
 * The Java drew a bottom-anchored `Dialog` with `setDimAmount(.55f)`, a `PANEL` panel at radius 28, 20/24 dp of
 * padding, a 24 sp bold title with a "Done"/"Back" button on the right, and rows that tinted amber
 * (`0x29ffb547`, 16 %) with an amber icon and a tick when they stood for the page you were on. All of that is
 * below, with the colours and radii coming from `HubTheme` instead of literals.
 *
 * ### D-pad first
 *
 * The panel lives in a real `Dialog`, so the navigation layer behind it cannot take focus, and Back arrives as
 * `onDismissRequest` — exactly what the Java's `goBack()` did with `menu.dismiss()`. Every row and button is
 * one clickable focus target, focused rows use `ui/common`'s focus indication (so a menu row and a card light
 * up identically: the 3 dp amber ring, plus the 1.06 lift on TV), and a focused row asks its scroll container
 * to bring it into view, which is what makes a 24-entry picker usable from a remote.
 *
 * ### Why the rows are inset from the panel's edge
 *
 * The ring is drawn *outside* the row and the row scales on TV, and a scroll container clips its bounds. The
 * room the scale needs is `0.03 × rowWidth` per side; with the panel's 20 dp padding and [SheetEdgeRoom] the
 * row is at most 560 − 2×20 − 2×16 = 488 dp wide, so 14.6 dp of growth fits inside 16 dp. Same reasoning as
 * `HubMetrics.focusRoom`, one size up because a sheet is wider than a card.
 */

/** `Math.min(widthPixels, dp(560))` (`showSheet`, `MainActivity.java:362`). */
private val MenuWidth = 560.dp

/** `heightPixels * .86` for a tall sheet. */
private const val TallFraction = 0.86f

/** `w.setDimAmount(.55f)`. */
private const val ScrimAlpha = 0.55f

/** `round(on ? 0x29ffb547 : PANEL, 12)`: the amber wash of a selected row is 16 % amber. */
private const val SelectedTint = 0.16f

/** Room for the ring and the TV lift, per side; see the file comment. */
private val SheetEdgeRoom = 16.dp

/** `setMinimumHeight(dp(52))` on a row; `setMinHeight(dp(48))` on the corner button. */
private val RowMinHeight = 52.dp

/** The dialog window: full width so the panel can sit at the bottom, no platform inset of its own. */
private val MenuDialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)

/** The modal chrome around [content]: scrim below, panel above, anchored to the bottom of the screen. */
@Composable
internal fun MenuSheet(
    title: String,
    cornerLabel: String,
    onCorner: () -> Unit,
    onDismiss: () -> Unit,
    tall: Boolean,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = MenuDialogProperties) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            // The scrim is a sibling, not a parent: tapping the panel must never dismiss the sheet by accident.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = ScrimAlpha))
                    .pointerInput(onDismiss) { detectTapGestures { onDismiss() } },
            )
            MenuPanel(
                title = title,
                subtitle = subtitle,
                cornerLabel = cornerLabel,
                onCorner = onCorner,
                tall = tall,
                content = content,
            )
        }
    }
}

/**
 * The panel itself, without the window — the same content a sheet shows, drawable in a preview.
 *
 * Split out for one reason beyond previews: a `Dialog` cannot be composed in a `@Preview` or a screenshot test,
 * so the part that has the look (`ui/theme` tokens, row layout, focus ring) is a plain composable.
 */
@Composable
internal fun MenuPanel(
    title: String,
    cornerLabel: String,
    onCorner: () -> Unit,
    tall: Boolean,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = HubTheme.colors
    Column(
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .widthIn(max = MenuWidth)
            .fillMaxWidth()
            .then(if (tall) Modifier.fillMaxHeight(TallFraction) else Modifier)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .background(colors.panel, HubShapes.hero)
            .padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = HubTheme.typography.headlineSmall,
                color = colors.text,
                maxLines = 2,
                modifier = Modifier.weight(1f),
            )
            MenuAction(label = cornerLabel, onClick = onCorner)
        }
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(text = subtitle, style = HubTheme.typography.bodyMedium, color = colors.textMuted)
        }
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(top = 8.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SheetEdgeRoom, vertical = 4.dp),
            content = content,
        )
    }
}

/** One scrollable list inside a panel, with the amber heading `featureRows` printed before each group. */
@Composable
internal fun MenuHeading(text: String) {
    Spacer(Modifier.height(20.dp))
    Text(
        text = text,
        style = HubTheme.typography.labelMedium,
        color = HubTheme.colors.accent,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(8.dp))
}

/**
 * `sheetRow` (`MainActivity.java:366`): an icon, a title, an optional detail line, and a tick or a chevron.
 *
 * [selected] is the amber state — the row for the page you are on in "Your Hub", the current button in the
 * bottom-bar sheet, the switch that is on. It also drives the row's accessibility description, which the Java
 * wrote as `title + ", selected"`.
 */
@Composable
internal fun MenuRowView(
    row: MenuRow,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    val colors = HubTheme.colors
    val focus = HubTheme.focus
    val shape = HubShapes.thumbnail
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val visual = rememberFocusVisual(focused, focus)
    val bringIntoView = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val tint = if (row.selected) colors.accent else colors.textMuted
    val description = if (row.selected) "${row.title}, selected" else row.title

    Row(
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .hubFocusVisual(visual, focus, shape)
            .bringIntoViewRequester(bringIntoView)
            .onFocusChanged { state ->
                if (state.isFocused) scope.launch { bringIntoView.bringIntoView() }
            }
            .background(if (row.selected) colors.accent.copy(alpha = SelectedTint) else colors.panel, shape)
            .heightIn(min = RowMinHeight)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .clickable(
                interactionSource = interactionSource,
                indication = if (HubTheme.isTelevision) null else ripple(),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HubIcon(glyph = HubGlyph.byName(row.icon), tint = tint, modifier = Modifier.size(24.dp))
        Column(modifier = Modifier.weight(1f).padding(start = 16.dp)) {
            Text(
                text = row.title,
                style = HubTheme.typography.titleSmall,
                color = if (row.selected) colors.accent else colors.text,
                fontWeight = if (row.selected) FontWeight.SemiBold else FontWeight.Medium,
            )
            if (row.detail != null) {
                Text(
                    text = row.detail,
                    style = HubTheme.typography.bodyMedium,
                    color = colors.textMuted,
                )
            }
        }
        HubIcon(
            glyph = if (row.selected) HubGlyph.CHECK else HubGlyph.ARROW,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** A 2 dp breath between rows: the Java's rows touched, which leaves a focus ring nowhere to go. */
@Composable
internal fun MenuRowGap() {
    Spacer(Modifier.height(2.dp))
}

/**
 * `action(title, primary)` (`MainActivity.java:968`): the pill button the Java used for "Done"/"Back", the two
 * buttons under "Your Hub", "Reset defaults" and the search dialog.
 *
 * Secondary is transparent with amber text; primary fills with amber and uses the ink colour, which is what the
 * setup screen's "Connect to The Hub" does. Focus is the same indication as a row (`ui/common`'s), so a sheet
 * has one focus style and not two.
 */
@Composable
internal fun MenuAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    focusRequester: FocusRequester? = null,
) {
    val colors = HubTheme.colors
    val focus = HubTheme.focus
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val visual = rememberFocusVisual(focused, focus)

    Box(
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .hubFocusVisual(visual, focus, HubShapes.pill)
            .background(if (primary) colors.accent else Color.Transparent, HubShapes.pill)
            .heightIn(min = 48.dp)
            .clip(HubShapes.pill)
            .semantics(mergeDescendants = true) {}
            .clickable(
                interactionSource = interactionSource,
                indication = if (HubTheme.isTelevision) null else ripple(),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = HubTheme.typography.labelLarge,
            color = if (primary) colors.accentInk else colors.accent,
            maxLines = 1,
        )
    }
}

/**
 * `Share this page` (`pageOptions`, `MainActivity.java:761`): a plain-text share of the page's own address.
 *
 * Copied unchanged, chooser title included, because the receiving apps show that title.
 */
internal fun sharePage(context: Context, url: String) {
    val share = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
    }
    context.startActivity(Intent.createChooser(share, MenuText.SHARE_CHOOSER))
}

/**
 * `openExternal` (`MainActivity.java:811`): only a real web link, `mailto:` or `tel:` leaves the app, and the
 * two failure messages are the Java's.
 *
 * The prefix check is `ServerAddress.isWebLink`, the app's single URL rule, so a `javascript:` or `intent:`
 * address in a page cannot be handed to another app from the menu.
 */
internal fun openInBrowser(context: Context, url: String, toast: (String) -> Unit) {
    val uri = android.net.Uri.parse(url)
    val scheme = uri.scheme
    if (!(ServerAddress.isWebLink(url) || scheme == "mailto" || scheme == "tel")) {
        toast(MenuText.LINK_NOT_SUPPORTED)
        return
    }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (notFound: ActivityNotFoundException) {
        toast(MenuText.NO_APP_FOR_LINK)
    }
}

/**
 * `Android settings` (`connectionOptions`, `MainActivity.java:790`): when The Hub is the television's home
 * screen the system's own app row is gone, so this is the only way into Wi-Fi and Developer options.
 */
internal fun openAndroidSettings(context: Context, toast: (String) -> Unit) {
    try {
        context.startActivity(Intent(Settings.ACTION_SETTINGS))
    } catch (notFound: ActivityNotFoundException) {
        toast(MenuText.NO_SETTINGS_APP)
    }
}
