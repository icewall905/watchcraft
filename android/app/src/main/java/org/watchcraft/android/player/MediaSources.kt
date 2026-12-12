package org.watchcraft.android.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import okhttp3.HttpUrl
import org.watchcraft.android.model.CaptionTrack
import androidx.media3.common.util.UnstableApi

/**
 * The one file in `player/` that builds Media3 objects: [PlaybackSource] in, [MediaItem] out.
 *
 * It is deliberately dumb. Which source to try, when to step down and where to resume from are decided by
 * [MediaSourceFactory] and [ResumePoint], both of which are unit-tested without a player; this class cannot
 * be, because a `MediaItem` and a `SubtitleConfiguration` are built on `android.net.Uri`, which is a stub in
 * a JVM test. Keeping the untestable part to a few builder calls is the point of the split.
 *
 * The source *type* is chosen here, explicitly, and not left to Media3's extension sniffing: a DASH source
 * is a `MediaItem` tagged [MimeTypes.APPLICATION_MPD], which is what makes
 * [DefaultMediaSourceFactory] build a `DashMediaSource` for it. The two progressive sources carry no MIME
 * hint on purpose — `/file` and `/fallback` are whatever container the server has, and the extractors sniff
 * it better than a guess would.
 *
 * @param settings read on every [of] call, so a caption language changed in Settings applies to the next
 *   video without rebuilding anything.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class MediaSources(
    private val baseUrl: HttpUrl,
    dataSourceFactory: DataSource.Factory,
    private val settings: () -> PlayerSettings = { PlayerSettings() },
) {
    /**
     * The factory the player is built with: `ExoPlayer.Builder(context).setMediaSourceFactory(factory)`.
     *
     * Handing the same factory to the player is what keeps every `setMediaItem` on the app's own
     * [DataSource], and therefore on the app's cookies.
     */
    val factory: MediaSource.Factory = DefaultMediaSourceFactory(dataSourceFactory)

    /**
     * [source] as something ExoPlayer can prepare, with [captions] side-loaded.
     *
     * The captions ride on the item, so a second load — the fallback, an autoplay target — keeps them
     * without the caller re-attaching anything. A track whose URL cannot be resolved is skipped rather than
     * failing the load: captions are never a reason not to watch.
     */
    fun of(source: PlaybackSource, captions: List<CaptionTrack> = emptyList()): MediaItem {
        val builder = MediaItem.Builder()
            .setUri(source.url.toString())
            .setMediaId(source.videoId)
            .setSubtitleConfigurations(subtitles(captions))
        if (source is PlaybackSource.Dash) builder.setMimeType(MimeTypes.APPLICATION_MPD)
        return builder.build()
    }

    /**
     * Side-loadable VTT tracks, with the household's preferred language pre-selected.
     *
     * `TEXT_VTT` is the side-load path Media3 has for `.vtt`; the endpoint serves `text/vtt; charset=utf-8`
     * (`caption_vtt` in `bt/api/video.py:236`), which the parser would sniff anyway, but declaring it skips
     * a probe.
     *
     * A [CaptionTrack]'s `key` is the track's stable id on the server (`en`, `en-auto`, …) and is set as the
     * `id`, so N-16's caption picker can match a chosen entry back to what `GET /captions` listed.
     */
    private fun subtitles(captions: List<CaptionTrack>): List<MediaItem.SubtitleConfiguration> {
        val preferred = Captions.preferred(captions, settings().captionsLanguage)?.key
        return Captions.playable(baseUrl, captions).map { (track, url) ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(url.toString()))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(track.lang)
                .setLabel(track.name.ifBlank { if (track.auto) "${track.lang} (auto)" else track.lang })
                .setId(track.key)
                .setRoleFlags(C.ROLE_FLAG_SUBTITLE)
                .setSelectionFlags(if (track.key == preferred) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
    }
}
