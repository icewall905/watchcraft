package org.watchcraft.android.ui.video

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.watchcraft.android.model.Category
import org.watchcraft.android.ui.common.HubFormat
import org.watchcraft.android.ui.common.HubMetrics
import org.watchcraft.android.ui.common.VideoCard
import org.watchcraft.android.ui.common.VideoCardModel
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme

/**
 * The detail panel: the web's `info` overlay, which is what the overlay's Info button opens and what Back
 * closes before it touches the controls.
 *
 * It carries exactly what the ticket lists — title, channel, description, the feedback chips that post to
 * `/api/feedback`, add-to-playlist when the app can write one, and the next-up row — plus the two things the
 * web panel also shows and a TV viewer needs to decide whether to keep watching: the video's numbers
 * (`VideoDetail.dislikes`, `like_count`, `published_at`) and the lists it sits in (`in_categories`, with the
 * curator's score).
 *
 * A phone gets the panel full width; a television gets it at [PANEL_WIDTH] on the trailing edge, so the video
 * stays visible next to it while the viewer reads.
 *
 * @param playlists the household's lists, offered by "Save to playlist" only when [onAddToPlaylist] is not
 *   `null` — see `WatchDeps.addToPlaylist` for why it usually is.
 * @param closeFocus the first focus stop: closing is what a viewer who opened this by accident wants, and it is
 *   where Back leaves them if the panel is dismissed.
 */
@Composable
internal fun WatchDetailPanel(
    ui: WatchUi,
    nowMillis: Long,
    categoryName: String?,
    playlists: List<Category>,
    upNext: List<VideoCardModel>,
    onClose: () -> Unit,
    onFeedback: (Int, String) -> Unit,
    onPlay: (String) -> Unit,
    onAddToPlaylist: ((Category) -> Unit)?,
    closeFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val colors = HubTheme.colors
    val detail = ui.detail
    BoxWithConstraints(modifier = modifier.fillMaxSize().background(ScrimHeavy)) {
        val panelWidth: Dp = if (maxWidth > 900.dp) PANEL_WIDTH else maxWidth
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(width = panelWidth, height = maxHeight)
                .background(colors.panel)
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = detail?.dearrow?.title?.takeIf { it.isNotBlank() } ?: detail?.title.orEmpty(),
                    style = HubTheme.typography.headlineSmall,
                    color = colors.text,
                    modifier = Modifier.weight(1f),
                )
                WatchControl(label = "Close details", onClick = onClose, focusRequester = closeFocus) {
                    ControlText("Close")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = detail?.channel_name.orEmpty(),
                    style = HubTheme.typography.titleMedium,
                    color = colors.text,
                )
                if (detail?.channel?.blocked == true) {
                    Text(text = "Blocked", style = HubTheme.typography.bodySmall, color = colors.bad)
                }
                if (categoryName != null) {
                    Text(text = categoryName, style = HubTheme.typography.bodySmall, color = colors.accent)
                }
            }

            if (detail != null) {
                Text(
                    text = statsLine(ui, detail.view_count, detail.like_count, detail.dislikes?.dislikes, nowMillis),
                    style = HubTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WatchControl(label = "Like", onClick = { onFeedback(1, Liked) }) {
                    ControlText("Like", emoji = "👍")
                }
                WatchControl(label = "Love", onClick = { onFeedback(2, Loved) }) {
                    ControlText("Love", emoji = "❤️")
                }
                WatchControl(label = "Not for us", onClick = { onFeedback(-1, NotForUs) }) {
                    ControlText("Not for us", emoji = "👎")
                }
            }

            if (onAddToPlaylist != null && playlists.isNotEmpty()) {
                Text(text = "Save to playlist", style = HubTheme.typography.titleSmall, color = colors.textMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (playlist in playlists.take(PLAYLISTS_OFFERED)) {
                        WatchControl(label = "Save to ${playlist.name}", onClick = { onAddToPlaylist(playlist) }) {
                            ControlText("${playlist.emoji} ${playlist.name}")
                        }
                    }
                }
            }

            if (ui.notice != null) {
                Text(text = ui.notice, style = HubTheme.typography.bodySmall, color = colors.ok)
            }

            val description = detail?.description?.trim().orEmpty()
            if (description.isNotEmpty()) {
                Text(
                    text = description,
                    style = HubTheme.typography.bodyMedium,
                    color = colors.textMuted,
                )
            }

            val lists = detail?.in_categories.orEmpty()
            if (lists.isNotEmpty()) {
                Text(text = "In these lists", style = HubTheme.typography.titleSmall, color = colors.textMuted)
                for (entry in lists) {
                    val category = ui.categories.firstOrNull { it.id == entry.category_id }
                    val name = category?.let { "${it.emoji} ${it.name}" } ?: "Playlist"
                    val score = entry.score?.let { " · ✦ $it" }.orEmpty()
                    Text(
                        text = "$name$score",
                        style = HubTheme.typography.bodySmall,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (upNext.isNotEmpty()) {
                Text(
                    text = "Up next",
                    style = HubTheme.typography.titleMedium,
                    color = colors.text,
                )
                NextUpRow(
                    items = upNext.take(NextUp.SHOWN),
                    onPlay = onPlay,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * The end card: what the web's `.endscreen` shows when the video finishes — the three-question feedback, the
 * up-next row (with the autoplay countdown on the first card), cancel, watch again, back.
 *
 * [autoplayIn] is the seconds left before the screen plays the first card by itself, or `null` while nothing is
 * counting down; the screen owns the timer, this composable only draws it and offers to stop it.
 */
@Composable
internal fun WatchEndCard(
    ui: WatchUi,
    upNext: List<VideoCardModel>,
    autoplayIn: Int?,
    categoryName: String?,
    onFeedback: (Int, String) -> Unit,
    onPlay: (String) -> Unit,
    onCancelAutoplay: () -> Unit,
    onReplay: () -> Unit,
    onExit: () -> Unit,
    firstFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val colors = HubTheme.colors
    val title = ui.detail?.dearrow?.title?.takeIf { it.isNotBlank() } ?: ui.detail?.title.orEmpty()
    Box(modifier = modifier.fillMaxSize().background(EndScrim), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .verticalScroll(rememberScrollState())
                .padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = if (title.isEmpty()) "Finished" else "How was \"$title\"?",
                style = HubTheme.typography.headlineSmall,
                color = colors.text,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WatchControl(label = "Loved it", onClick = { onFeedback(2, Loved) }, focusRequester = firstFocus) {
                    ControlText("Loved it", emoji = "❤️")
                }
                WatchControl(label = "Good", onClick = { onFeedback(1, Liked) }) {
                    ControlText("Good", emoji = "👍")
                }
                WatchControl(label = "Not for us", onClick = { onFeedback(-1, NotForUs) }) {
                    ControlText("Not for us", emoji = "👎")
                }
            }
            if (upNext.isNotEmpty()) {
                Text(
                    text = if (categoryName != null) "Up next in $categoryName" else "Up next",
                    style = HubTheme.typography.titleMedium,
                    color = colors.textMuted,
                )
                NextUpRow(
                    items = upNext.take(NextUp.SHOWN),
                    onPlay = onPlay,
                    countdown = autoplayIn,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (autoplayIn != null) {
                    WatchControl(label = "Cancel autoplay", onClick = onCancelAutoplay) {
                        ControlText("Cancel autoplay")
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WatchControl(label = "Watch again", onClick = onReplay) { ControlText("↺ Watch again") }
                WatchControl(label = "Back", onClick = onExit) { ControlText("Back") }
            }
        }
    }
}

/**
 * The up-next cards: [VideoCard]s in a [LazyRow], the first one optionally wearing the autoplay countdown.
 *
 * The card is `ui/common`'s, not a second one: a next-up card has to look exactly like a card in a home row,
 * and it is the same tap target. Only the countdown is drawn here, because a countdown is the player's and not
 * a card's.
 */
@Composable
internal fun NextUpRow(
    items: List<VideoCardModel>,
    onPlay: (String) -> Unit,
    modifier: Modifier = Modifier,
    countdown: Int? = null,
    cardWidth: Dp = HubMetrics.cardWidth(HubTheme.deviceClass),
) {
    val gap = HubMetrics.gap(HubTheme.deviceClass)
    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(gap),
        contentPadding = PaddingValues(vertical = HubMetrics.focusRoom),
    ) {
        itemsIndexed(items = items, key = { _, item -> item.id }) { index, item ->
            Box {
                VideoCard(
                    model = item,
                    onClick = { onPlay(item.id) },
                    width = cardWidth,
                )
                if (index == 0 && countdown != null) {
                    CountdownBadge(seconds = countdown, modifier = Modifier.align(Alignment.Center))
                }
            }
        }
    }
}

/** "Plays in 7": the countdown over the first up-next card, on the amber accent so it reads at ten feet. */
@Composable
private fun CountdownBadge(seconds: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(64.dp)
            .background(HubTheme.colors.accent, HubShapes.pill)
            .border(2.dp, HubTheme.colors.accentInk, HubShapes.pill),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = seconds.toString(),
            style = HubTheme.typography.headlineSmall,
            color = HubTheme.colors.accentInk,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** `👍 1.2k · 👎 34 · 12k views · 3 d ago · 18:04`, the numbers the web panel shows under the title. */
private fun statsLine(
    ui: WatchUi,
    views: Long,
    likes: Long,
    dislikes: Long?,
    nowMillis: Long,
): String {
    val parts = ArrayList<String>(5)
    parts += "👍 " + HubFormat.count(likes)
    if (dislikes != null) parts += "👎 " + HubFormat.count(dislikes)
    parts += HubFormat.count(views) + " views"
    HubFormat.timeAgo(ui.detail?.published_at, nowMillis).takeIf { it.isNotEmpty() }?.let { parts += it }
    HubFormat.duration(ui.detail?.duration_s).takeIf { it.isNotEmpty() }?.let { parts += it }
    return parts.joinToString(" · ")
}

/** How wide the panel is on a television: wide enough for a description, narrow enough to keep the video. */
private val PANEL_WIDTH: Dp = 560.dp

/** How many playlists the save row offers; more than four is a menu, and that is not this ticket. */
private const val PLAYLISTS_OFFERED = 4

/** The end card all but hides the video: it is about the next one. */
private val EndScrim: Color = Color.Black.copy(alpha = 0.9f)
