package org.watchcraft.android.player

import org.watchcraft.android.app.DeviceClass

/**
 * One SponsorBlock action, spelled exactly as `SbAction` is in `frontend/src/lib/types.ts:368`.
 *
 * The wire values are the server's, so [of] can decode a settings payload without a mapping table:
 * `skip` cuts the segment, `ask` offers the cut to the viewer, `show` only marks it on the scrub bar,
 * `off` hides it.
 */
enum class SbAction(val wire: String) {
    Skip("skip"),
    Ask("ask"),
    Show("show"),
    Off("off"),
    ;

    companion object {
        /** [wire] as an action, [Show] for anything unknown — the same default `prepareSegments` uses. */
        fun of(wire: String?): SbAction = entries.firstOrNull { it.wire == wire } ?: Show
    }
}

/**
 * The household's SponsorBlock preferences (`Settings['sponsorblock']` in `types.ts:408`).
 *
 * [categories] is sparse on purpose: a category the user never set has no entry and falls back to
 * [SbAction.Show], which is what `sb.categories?.[r.category] ?? 'show'` does in the web player.
 */
data class SponsorBlockSettings(
    val enabled: Boolean = true,
    val categories: Map<String, SbAction> = emptyMap(),
    val minSegmentSeconds: Double = 0.0,
) {
    companion object {
        /** What the app assumes before the settings have arrived: on, and every category only marked. */
        val Default = SponsorBlockSettings()

        /** Nothing is fetched, nothing is skipped. */
        val Disabled = SponsorBlockSettings(enabled = false)
    }
}

/**
 * The player preferences this ticket's code reads, kept here rather than in `app/Settings.kt` because that
 * file belongs to N-06 and nothing there describes playback yet.
 *
 * Nothing in `player/` loads these itself: [PlayerController] asks the app for them through a provider, so
 * the ticket that wires the server's `/settings` payload (or DataStore keys) only has to hand over a lambda.
 * That keeps the whole player testable with plain values.
 *
 * @property maxHeight the DASH ceiling handed to `/manifest.mpd?max_height=`; `null` means "use this
 *   device's default", which is [defaultMaxHeight]. The server applies the same number to its own
 *   `prefs.get("max_height") or 1080` when the query parameter is absent, but sending it explicitly is what
 *   lets the phone pick a lighter ladder than the TV in the same household.
 * @property sponsorBlock the per-category actions the server already filtered the segments by.
 * @property captionsLanguage the BCP-47 prefix to auto-select a side-loaded track by, `null` for "off".
 */
data class PlayerSettings(
    val maxHeight: Int? = null,
    val sponsorBlock: SponsorBlockSettings = SponsorBlockSettings.Default,
    val captionsLanguage: String? = null,
) {
    /** The `max_height` this device plays with: the setting when one is stored, else the device default. */
    fun maxHeightFor(deviceClass: DeviceClass): Int = maxHeight ?: defaultMaxHeight(deviceClass)

    companion object {
        /**
         * The ceiling a device gets when no preference is stored.
         *
         * A television decodes 1080p in hardware and its panel is usually 4K: the 4K ladder is what made
         * the old WebView stutter on the Google TV's SoC, and the same 1080p limit is what the household
         * projector setting in `PlayerTab.svelte` is labelled for ("Best for the projector"). A phone is
         * smaller than its own stream, so it starts at 720p to save bandwidth and battery. Both are one
         * constant each to change, and the setting overrides them.
         */
        fun defaultMaxHeight(deviceClass: DeviceClass): Int = when (deviceClass) {
            DeviceClass.TV -> 1080
            DeviceClass.TABLET -> 1080
            DeviceClass.PHONE -> 720
        }
    }
}
