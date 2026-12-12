package org.watchcraft.android.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme

/**
 * One shelf: a header and a [LazyRow] of [VideoCard]s — the native `Row.svelte` plus the `.scroller` inside it.
 *
 * ### Focus restoration, which is the whole point on a TV
 *
 * A D-pad user leaves this row to watch something and comes back; focus must land on the card they left, not
 * on the first card of the first row. Two parameters carry that:
 *
 * - [onItemFocused] reports the id of the card that took focus, so the screen can remember it —
 *   `rememberSaveable`, which survives the player being pushed and popped *and* process death.
 * - [restoreFocusTo] asks for focus to go back to a card. Pass the *same* id to every row on the screen: a row
 *   that does not hold that card ignores the request, and only the row that owns it scrolls it into view,
 *   requests focus and then calls [onRestoreHandled], so the screen clears the request and the row does not
 *   fight the user's next D-pad press.
 *
 * The screen is the one that knows whether it is coming back from the player, so it owns the state; this row
 * owns the mechanics:
 *
 * ```
 * var lastFocusedId by rememberSaveable { mutableStateOf<String?>(null) }   // written by onItemFocused
 * var restoreTo by rememberSaveable { mutableStateOf<String?>(null) }       // set to lastFocusedId on return
 * ShelfRow(
 *     title = row.title,
 *     items = cards,
 *     onItemClick = { open(it.id) },
 *     restoreFocusTo = restoreTo,
 *     onRestoreHandled = { restoreTo = null },
 *     onItemFocused = { lastFocusedId = it },
 * )
 * ```
 *
 * A row that is not composed (an off-screen shelf inside a `LazyColumn`) cannot restore anything — the home
 * screen restores its own vertical position first, which is what composes this row again.
 *
 * ### Keys and cost
 *
 * Items are keyed by `VideoCardModel.id` — the video id — which is what lets Compose reuse a card's node and
 * focus state across the list's recompositions instead of rebuilding a row of cards on every focus move.
 * Ids must therefore be unique within a row; the Hub never repeats a video inside one.
 *
 * The row is a plain `LazyRow`: no `animateItem`, no per-frame state read at this level. Each card's focus
 * animation stays inside that card's draw phase (see [FocusCard]), so a D-pad move along fifty cards composes
 * nothing and draws two cards.
 *
 * @param onItemLongClick the card menu on a touch screen — a press held on a card. `null` (the default) keeps every
 *   card a single click target, so a row without a menu is untouched. On a television the same menu comes from the
 *   screen's key handler (a held D-pad centre is not a long click).
 * @param accent the row's colour (`--cat` in `Row.svelte`): the bar before the title and the badge's tint.
 *   `HomeRow.color` is a CSS hex string; the screen maps it, this takes the resolved colour.
 * @param state hoisted so a screen can keep several rows' scroll positions, and so restoring one row does not
 *   need a new state object.
 * @param cardWidth [HubMetrics.cardWidth] for the device class; a shorts rail or a dense grid passes its own.
 * @param headerAction trailing slot for a "See all" link (the web's `aside`); `null` draws nothing.
 */
@Composable
fun ShelfRow(
    title: String,
    items: List<VideoCardModel>,
    onItemClick: (VideoCardModel) -> Unit,
    modifier: Modifier = Modifier,
    onItemLongClick: ((VideoCardModel) -> Unit)? = null,
    emoji: String? = null,
    accent: Color = HubTheme.colors.ai,
    badge: String? = null,
    state: LazyListState = rememberLazyListState(),
    restoreFocusTo: String? = null,
    onRestoreHandled: () -> Unit = {},
    onItemFocused: (String) -> Unit = {},
    imageLoader: ImageLoader? = null,
    cardWidth: Dp = HubMetrics.cardWidth(HubTheme.deviceClass),
    headerAction: (@Composable () -> Unit)? = null,
) {
    val deviceClass = HubTheme.deviceClass
    val gutter = HubMetrics.gutter(deviceClass)
    val requesters = remember { HashMap<String, FocusRequester>() }
    val focusMemory = remember { FocusMemory() }

    Column(modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = gutter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // `h2::before`: a stub of the row colour, .3rem wide and 1.1em tall, with the same glow.
            Box(
                Modifier
                    .width(6.dp)
                    .height(22.dp)
                    .background(accent, RoundedCornerShape(3.dp)),
            )
            ShelfTitle(title = title, emoji = emoji)
            if (badge != null) {
                Box(
                    modifier = Modifier
                        .background(accent.copy(alpha = 0.16f), HubShapes.pill)
                        .border(1.dp, accent.copy(alpha = 0.4f), HubShapes.pill)
                        .padding(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = badge,
                        style = HubTheme.typography.labelSmall,
                        color = accent,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (headerAction != null) headerAction()
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            state = state,
            // The vertical room is the focus ring's: the row clips its children, so a ring drawn outside a
            // card would be cut off without it.
            contentPadding = PaddingValues(horizontal = gutter, vertical = HubMetrics.focusRoom),
            horizontalArrangement = Arrangement.spacedBy(HubMetrics.gap(deviceClass)),
        ) {
            items(items = items, key = { it.id }, contentType = { VIDEO_CARD_TYPE }) { model ->
                val requester = remember(model.id) { FocusRequester() }
                DisposableEffect(model.id) {
                    requesters[model.id] = requester
                    onDispose {
                        // Only drop our own entry: a recycled id re-registers before this runs.
                        if (requesters[model.id] === requester) requesters.remove(model.id)
                    }
                }
                VideoCard(
                    model = model,
                    onClick = { onItemClick(model) },
                    width = cardWidth,
                    imageLoader = imageLoader,
                    onLongClick = onItemLongClick?.let { longClick -> { longClick(model) } },
                    focusRequester = requester,
                    onFocusChanged = { focused ->
                        if (focused) {
                            focusMemory.id = model.id
                            onItemFocused(model.id)
                        } else if (focusMemory.id == model.id) {
                            focusMemory.id = null
                        }
                    },
                )
            }
        }
    }

    // One shot: the request comes from the screen when it returns from the player. `items` is a key so a row
    // that finished loading while the request waits still gets its card focused.
    LaunchedEffect(restoreFocusTo, items) {
        val target = restoreFocusTo ?: return@LaunchedEffect
        // Already on it: nothing to restore, and nothing to consume — the screen keeps its own bookkeeping.
        if (focusMemory.id == target) return@LaunchedEffect
        val index = items.indexOfFirst { it.id == target }
        // Not this row's card: leave the request alone for the shelf that owns it.
        if (index < 0) return@LaunchedEffect
        val visible = state.layoutInfo.visibleItemsInfo.any { it.index == index }
        if (!visible) {
            // One card of context to the left, like a browser's scroll-into-view with padding.
            state.scrollToItem(index = maxOf(0, index - 1), scrollOffset = 0)
        }
        var requester = requesters[target]
        if (requester == null) {
            // The item was composed by the scroll that just finished; its registration effect runs in that
            // same frame.
            withFrameNanos { }
            requester = requesters[target]
        }
        if (requester != null) {
            try {
                requester.requestFocus()
            } catch (_: IllegalStateException) {
                // The card left composition again between the scroll and the request (the user scrolled, or
                // the row scrolled away). Nothing to restore; the next D-pad press picks up from wherever
                // focus is.
            }
        }
        onRestoreHandled()
    }
}

@Composable
private fun ShelfTitle(title: String, emoji: String?) {
    val text = if (emoji.isNullOrEmpty()) title else "$emoji  $title"
    Text(
        text = text,
        style = HubTheme.typography.titleMedium,
        color = HubTheme.colors.text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** One content type for every item: a LazyRow with a single kind of card composes them all the same way. */
private const val VIDEO_CARD_TYPE = "video-card"

/**
 * Which card in this row holds focus.
 *
 * A plain field rather than snapshot state on purpose: nothing draws it, and making it observable would
 * recompose the whole row — header and list — on every D-pad move, which is exactly what this row is built not
 * to do.
 */
private class FocusMemory {
    var id: String? = null
}
