package org.watchcraft.android.ui.video

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import org.watchcraft.android.model.Category
import org.watchcraft.android.model.Chapter
import org.watchcraft.android.model.VideoDetail
import org.watchcraft.android.model.VideoDislikes
import org.watchcraft.android.model.VideoChannel
import org.watchcraft.android.model.VideoCategory
import org.watchcraft.android.model.VideoHistory
import org.watchcraft.android.player.PlaybackSource
import org.watchcraft.android.ui.theme.HubDeviceClass
import org.watchcraft.android.ui.theme.HubTheme

/*
 * The overlay, the details and the end card without a player or a server, at the 10-foot sizes they are drawn
 * at. They are the reviewable half of N-16: what the screen looks like with the controls up cannot be checked
 * from a unit test, and a preview is what makes "readable at ten feet" reviewable without a television.
 */

@Preview(name = "Watch controls (TV)", widthDp = 960, heightDp = 540, device = "id:tv_1080p")
@Composable
private fun WatchControlsPreview() {
    HubTheme(deviceClass = HubDeviceClass.TV) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            WatchControls(
                ui = sampleUi(),
                chapter = null,
                categoryName = "🎬 Movies",
                ceiling = 1080,
                onTogglePlay = {},
                onSeekBy = {},
                onSeekTo = {},
                onNext = {},
                onOpenCaptions = {},
                onOpenQuality = {},
                onOpenInfo = {},
                onFeedback = { _, _ -> },
                playFocus = remember { FocusRequester() },
                scrubFocus = remember { FocusRequester() },
                infoFocus = remember { FocusRequester() },
                onScrubberFocus = {},
            )
        }
    }
}

@Preview(name = "Watch menu (TV)", widthDp = 960, heightDp = 540, device = "id:tv_1080p")
@Composable
private fun WatchMenuPreview() {
    HubTheme(deviceClass = HubDeviceClass.TV) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            WatchMenuPanel(
                title = "Quality",
                options = listOf(
                    WatchMenuOption("auto", "Auto (up to 1080p)", selected = true, onSelect = {}),
                    WatchMenuOption("1080", "1080p HD", selected = false, onSelect = {}),
                    WatchMenuOption("720", "720p HD", selected = false, onSelect = {}),
                ),
                note = null,
            )
        }
    }
}

@Preview(name = "Watch details (TV)", widthDp = 960, heightDp = 540, device = "id:tv_1080p")
@Composable
private fun WatchDetailPanelPreview() {
    HubTheme(deviceClass = HubDeviceClass.TV) {
        Box(modifier = Modifier.fillMaxSize()) {
            WatchDetailPanel(
                ui = sampleUi(),
                nowMillis = 0L,
                categoryName = "🎬 Movies",
                playlists = emptyList(),
                upNext = emptyList(),
                onClose = {},
                onFeedback = { _, _ -> },
                onPlay = {},
                onAddToPlaylist = null,
                closeFocus = remember { FocusRequester() },
            )
        }
    }
}

@Preview(name = "Watch end card (TV)", widthDp = 960, heightDp = 540, device = "id:tv_1080p")
@Composable
private fun WatchEndCardPreview() {
    HubTheme(deviceClass = HubDeviceClass.TV) {
        Box(modifier = Modifier.fillMaxSize()) {
            WatchEndCard(
                ui = sampleUi().copy(ended = true),
                upNext = emptyList(),
                autoplayIn = 7,
                categoryName = "🎬 Movies",
                onFeedback = { _, _ -> },
                onPlay = {},
                onCancelAutoplay = {},
                onReplay = {},
                onExit = {},
                firstFocus = remember { FocusRequester() },
            )
        }
    }
}

/** A watch screen mid-video, as the state looks once the payload and the tracks have arrived. */
private fun sampleUi(): WatchUi = WatchUi(
    videoId = "dQw4w9WgXcQ",
    detail = VideoDetail(
        id = "dQw4w9WgXcQ",
        title = "A Very Long Video Title That Still Fits Two Lines At Ten Feet",
        channel_id = "UC123",
        channel_name = "The Channel",
        duration_s = 1_104.0,
        published_at = "2026-11-01T10:00:00Z",
        view_count = 1_204_000,
        like_count = 18_400,
        thumbnail = "/api/thumb/dQw4w9WgXcQ?q=hq",
        is_short = false,
        is_live = false,
        description = "What this video is about, in enough words to fill a paragraph or two in the details " +
            "panel, because a description that wraps is what a detail panel is for.",
        channel = VideoChannel(id = "UC123", name = "The Channel", subscribed = true, blocked = false),
        dislikes = VideoDislikes(likes = 18_400, dislikes = 312),
        in_categories = listOf(
            VideoCategory(
                category_id = 7,
                candidate_id = 42,
                status = "accepted",
                score = 0.82,
                summary = "A good fit for the household's list.",
                reasons = listOf("Matches the brief", "Not seen yet"),
            )
        ),
        history = VideoHistory(position_s = 312.0, finished = false),
        chapters = listOf(Chapter(start_time = 0.0, title = "Intro"), Chapter(start_time = 120.0, title = "The good part")),
    ),
    categories = listOf(
        Category(
            kind = "playlist",
            id = 7,
            profile_id = 1,
            name = "Movies",
            emoji = "🎬",
            color = "#ffb547",
            brief = "",
            seed_queries = emptyList(),
            seed_channels = emptyList(),
            include_keywords = emptyList(),
            exclude_keywords = emptyList(),
            min_duration_s = 0,
            max_duration_s = 0,
            language = "en",
            max_age_days = 30,
            target_queue = 10,
            threshold = 50,
            priority = 1,
            kid_safe = false,
            enabled = true,
            position = 0,
        )
    ),
    rowCategoryId = 7,
    loading = false,
    source = PlaybackSource.Dash(
        videoId = "dQw4w9WgXcQ",
        url = okhttp3.HttpUrl.Builder().scheme("https").host("hub.example").addPathSegment("api").build(),
        maxHeight = 1080,
    ),
    playing = true,
    positionMs = 312_000,
    durationMs = 1_104_000,
    bufferedMs = 360_000,
    textOptions = TrackChoices.textOptions(listOf(TextOption("en", "English"))),
    captionId = "en",
    qualityOptions = TrackChoices.qualityOptions(listOf(1080, 720, 480)),
    quality = QualityOption(null),
)
