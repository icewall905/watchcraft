package org.watchcraft.android.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.watchcraft.android.ui.theme.HubDeviceClass
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme

/**
 * The specimen sheet for `ui/common`: every component in this package, on both device classes, with the states
 * a screen actually hits — a card with a watched bar and an offline badge, a live card, a focused-looking row,
 * the hero with and without a pick, the skeleton and both message states.
 *
 * These are the ticket's "previews" acceptance. They run without a server: the cards carry no thumbnail URL, so
 * Coil is never called and the gradient and ▶ placeholder stand in for the still — which is also what a viewer
 * sees while an image is still loading.
 *
 * Two things a preview cannot show, and which were therefore not claimed: **scroll performance** on a TV's GPU
 * (the ticket's "LazyRow of 50 cards with no dropped frames" needs the emulator's profile GPU bars, and there is
 * no device here — `ShelfRowTvPreview` proves the row composes and keys, not that it holds 60 fps), and the
 * coloured focus halo below API 28, which is drawn by the platform's shadow and not by any code in this package.
 */
@Preview(name = "Video card — TV", group = "Hub common", device = TV_SPEC)
@Composable
private fun VideoCardTvPreview() {
    HubTheme(HubDeviceClass.TV) {
        Row(
            modifier = Modifier
                .background(HubTheme.colors.background)
                .padding(HubMetrics.gutter(HubDeviceClass.TV)),
            horizontalArrangement = Arrangement.spacedBy(HubMetrics.gap(HubDeviceClass.TV)),
        ) {
            VideoCard(model = previewCard("a1", "How a telescope is ground"), onClick = {})
            VideoCard(
                model = previewCard("b2", "The last steam engine in the valley", progress = 0.42f)
                    .copy(offline = true, score = 0.86, meta = "1.5M views · 3 d ago"),
                onClick = {},
            )
            VideoCard(
                model = previewCard("c3", "Live from the harbour").copy(isLive = true, durationS = 0.0),
                onClick = {},
            )
        }
    }
}

@Preview(name = "Video card — phone", group = "Hub common", device = PHONE_SPEC)
@Composable
private fun VideoCardPhonePreview() {
    HubTheme(HubDeviceClass.PHONE) {
        Column(
            modifier = Modifier
                .background(HubTheme.colors.background)
                .padding(HubMetrics.gutter(HubDeviceClass.PHONE)),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            VideoCard(
                model = previewCard("p1", "A short walk through the rice terraces", progress = 0.08f)
                    .copy(meta = "820K views · 2 y ago"),
                onClick = {},
            )
            VideoCard(
                model = previewCard("p2", "Rebuilding a 1960s radio").copy(offline = true),
                onClick = {},
            )
        }
    }
}

@Preview(name = "Shelf row — TV", group = "Hub common", device = TV_SPEC)
@Composable
private fun ShelfRowTvPreview() {
    HubTheme(HubDeviceClass.TV) {
        Column(Modifier.fillMaxSize().background(HubTheme.colors.background)) {
            val items = remember { previewShelf() }
            val state = rememberLazyListState()
            ShelfRow(
                title = "Cosy",
                emoji = "🛋️",
                items = items,
                onItemClick = {},
                badge = "12 picks",
                state = state,
                accent = HubTheme.colors.accent,
            )
        }
    }
}

@Preview(name = "Shelf row — phone", group = "Hub common", device = PHONE_SPEC)
@Composable
private fun ShelfRowPhonePreview() {
    HubTheme(HubDeviceClass.PHONE) {
        Column(Modifier.fillMaxSize().background(HubTheme.colors.background)) {
            val items = remember { previewShelf() }
            ShelfRow(
                title = "Continue watching",
                items = items,
                onItemClick = {},
                accent = HubTheme.colors.ai,
            )
        }
    }
}

@Preview(name = "Hero banner — TV", group = "Hub common", device = TV_SPEC)
@Composable
private fun HeroBannerTvPreview() {
    HubTheme(HubDeviceClass.TV) {
        Box(Modifier.fillMaxSize().background(HubTheme.colors.background)) {
            HeroBanner(model = previewHero(), onPlay = {}, onOpenList = {})
        }
    }
}

@Preview(name = "Hero banner — loading", group = "Hub common", device = TV_SPEC)
@Composable
private fun HeroBannerLoadingTvPreview() {
    HubTheme(HubDeviceClass.TV) {
        Box(Modifier.fillMaxSize().background(HubTheme.colors.background)) {
            HeroBanner(model = null, onPlay = {})
        }
    }
}

@Preview(name = "Loading shimmer — phone", group = "Hub common", device = PHONE_SPEC)
@Composable
private fun LoadingShimmerPhonePreview() {
    HubTheme(HubDeviceClass.PHONE) {
        val width = HubMetrics.cardWidth(HubDeviceClass.PHONE)
        Column(
            modifier = Modifier
                .background(HubTheme.colors.background)
                .padding(HubMetrics.gutter(HubDeviceClass.PHONE)),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LoadingShimmer(Modifier.width(width).height(HubMetrics.thumbHeight(width)), HubShapes.thumbnail)
            LoadingShimmer(Modifier.width(width * 0.9f).height(16.dp), HubShapes.thumbnail)
            LoadingShimmer(Modifier.width(width * 0.6f).height(12.dp), HubShapes.thumbnail)
        }
    }
}

@Preview(name = "Error state — TV", group = "Hub common", device = TV_SPEC)
@Composable
private fun ErrorStateTvPreview() {
    HubTheme(HubDeviceClass.TV) {
        Box(Modifier.fillMaxSize().background(HubTheme.colors.background)) {
            ErrorState(
                message = "The Hub did not answer. Check that the server is running, then try again.",
                onRetry = {},
            )
        }
    }
}

@Preview(name = "Error and empty states — phone", group = "Hub common", device = PHONE_SPEC)
@Composable
private fun MessageStatesPhonePreview() {
    HubTheme(HubDeviceClass.PHONE) {
        Column(
            modifier = Modifier.fillMaxSize().background(HubTheme.colors.background),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ErrorState(
                message = "Could not load this week's picks.",
                onRetry = {},
                glyph = HubGlyph.SERVER,
            )
            EmptyState(
                message = "Create a playlist like \"Science for kids\" and the curator will fill it.",
                glyph = HubGlyph.SPARK,
            )
        }
    }
}

@Preview(name = "Icons — TV", group = "Hub common", device = TV_SPEC)
@Composable
private fun IconsTvPreview() {
    HubTheme(HubDeviceClass.TV) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(HubTheme.colors.background)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HubGlyph.entries.chunked(8).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    row.forEach { glyph ->
                        Column(
                            modifier = Modifier.width(72.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            HubIcon(
                                glyph = glyph,
                                modifier = Modifier.size(24.dp),
                                tint = HubTheme.colors.text,
                            )
                            Text(
                                text = glyph.id,
                                style = HubTheme.typography.labelSmall,
                                color = HubTheme.colors.textMuted,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 960 × 540 dp: a 1080p set at density 2, the surface the `android-tv` emulator reports. */
private const val TV_SPEC = "spec:width=960dp,height=540dp,dpi=320"

/** 411 × 891 dp: a Pixel-class handset. */
private const val PHONE_SPEC = "spec:width=411dp,height=891dp,dpi=420"

private fun previewCard(id: String, title: String, progress: Float = 0f): VideoCardModel = VideoCardModel(
    id = id,
    title = title,
    channelName = "The Slow Channel",
    durationS = 734.0,
    progress = progress,
    meta = "24K views · 5 d ago",
)

/** Six cards, enough to show the row scrolls and that the gap carries the focus ring. */
private fun previewShelf(): List<VideoCardModel> = List(6) { index ->
    previewCard(
        id = "shelf-$index",
        title = listOf(
            "Grinding a telescope mirror by hand",
            "The last steam engine in the valley",
            "A quiet hour in the workshop",
            "Why bread rises at altitude",
            "Building a lamp from a coffee tin",
            "The ferry timetable nobody reads",
        )[index],
        progress = if (index == 1) 0.42f else 0f,
    ).copy(
        offline = index == 2,
        score = if (index == 0) 0.93 else null,
        meta = "1.5M views · ${index + 1} d ago",
    )
}

private fun previewHero(): HeroBannerModel = HeroBannerModel(
    title = "Grinding a telescope mirror by hand",
    eyebrow = "🛋️ Cosy: top pick",
    channelName = "The Slow Channel",
    durationS = 1284.0,
    score = 0.93,
    summary = "A patient, wordless build that matches the brief: long takes, no music, and a maker who " +
        "explains every measurement before he takes it.",
    listLabel = "All of Cosy",
)
