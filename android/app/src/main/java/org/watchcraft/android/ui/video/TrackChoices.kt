package org.watchcraft.android.ui.video

/**
 * One entry of the caption menu.
 *
 * [id] is the track's id on the server (`en`, `en-auto`, …): [org.watchcraft.android.player.MediaSources]
 * sets it as the `MediaItem.SubtitleConfiguration`'s id, and Media3 carries it back as the selected
 * `Format.id`, which is what makes a picked entry match the track that is playing.
 */
data class TextOption(
    val id: String,
    val label: String,
)

/** One entry of the quality menu; [height] is `null` for "Auto". */
data class QualityOption(
    /** The maximum video height to accept in pixels, or `null` to accept whatever the source offers. */
    val height: Int?,
) {
    /** Whether this is the "Auto" entry. */
    val isAuto: Boolean get() = height == null
}

/**
 * The two menus the overlay opens, as lists of options — pure, so the ordering rules are testable without a
 * player.
 *
 * Both menus are built from what the player already knows: the caption tracks are the ones
 * [org.watchcraft.android.player.MediaSources] side-loaded from `GET /api/video/{id}/captions`, and the
 * quality ladder is the heights the manifest delivered, which the server has already capped at
 * `max_height` (`PlayerSettings.maxHeightFor`). Nothing here asks the network for anything, and nothing here
 * invents a format the source cannot play.
 */
object TrackChoices {

    /** The "captions off" entry: the web menu's `Off` row, and always the first one. */
    val Off: TextOption = TextOption(id = "", label = "Off")

    /**
     * The caption menu: [Off] first, then [tracks] in the order the server listed them.
     *
     * A track with a blank id is dropped — there would be no way to select it back — and a repeated id is
     * kept once, because two entries that select the same track would look like the menu ignoring a press.
     * A blank label falls back to the id, which is at least what the server called the track.
     */
    fun textOptions(tracks: List<TextOption>): List<TextOption> {
        val seen = HashSet<String>()
        val options = ArrayList<TextOption>(tracks.size + 1)
        options += Off
        for (track in tracks) {
            val id = track.id.trim()
            if (id.isEmpty() || !seen.add(id)) continue
            options += TextOption(id = id, label = track.label.ifBlank { id })
        }
        return options
    }

    /**
     * The quality menu: "Auto" first, then every height the source offers, tallest first.
     *
     * Non-positive heights are dropped (a Media3 `Format.height` is 0 or -1 when the manifest does not say),
     * and duplicates collapse: a DASH ladder usually carries several variants at the same height, and the menu
     * offers the height, not the variant.
     */
    fun qualityOptions(heights: List<Int>): List<QualityOption> =
        listOf(QualityOption(null)) + heights.filter { it > 0 }.distinct().sortedDescending().map(::QualityOption)

    /**
     * What a quality entry says on the button: `Auto (up to 1080p)`, `1080p HD`, `480p`.
     *
     * [ceiling] is the device's own limit ([org.watchcraft.android.player.PlayerSettings.maxHeightFor]) and is
     * only mentioned on "Auto": naming it there is what tells a viewer why the 4K row is missing from a
     * television that is playing 1080p on purpose.
     */
    fun qualityLabel(option: QualityOption, ceiling: Int? = null): String {
        val height = option.height
        if (height == null) return if (ceiling != null && ceiling > 0) "Auto (up to ${ceiling}p)" else "Auto"
        return if (height >= HD_HEIGHT) "${height}p HD" else "${height}p"
    }

    /**
     * The entry a track-selection height corresponds to: [QualityOption] with `null` for "unconstrained".
     *
     * Media3 paints "no ceiling" as `Int.MAX_VALUE` in `TrackSelectionParameters.maxVideoHeight`, so the two
     * spellings of Auto — the menu's `null` and the player's maximum — meet here rather than in a comparison at
     * every call site.
     */
    fun selectedQuality(maxVideoHeight: Int): QualityOption =
        if (maxVideoHeight <= 0 || maxVideoHeight == Int.MAX_VALUE) QualityOption(null) else QualityOption(maxVideoHeight)

    /** The height from which a stream is called HD in the quality button (`q >= 720 ? ' HD' : ''`). */
    const val HD_HEIGHT: Int = 720
}
