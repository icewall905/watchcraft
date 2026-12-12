package org.watchcraft.android.player

import org.watchcraft.android.model.SbSegment

/**
 * SponsorBlock skipping, as a decision instead of an action.
 *
 * [prepareSegments] is a transcription of `prepareSegments` in
 * `frontend/src/lib/player/sponsorblock.ts`, and [at] is the branch `checkSegments` takes in the web player,
 * including the two details that are easy to lose:
 * a `poi_highlight` segment is a marker on the scrub bar and is never skipped, and a segment is only
 * considered while the playhead is [END_GUARD_MS] short of its end, so seeking to the end of a segment
 * cannot immediately match it again and bounce the playhead back.
 *
 * Nothing here touches a `Player`: [PlayerController] asks [at] on its ticker and does the seek. That is
 * what makes every branch testable with segments and a number.
 */
class SponsorSkipper {
    /** One prepared segment: seconds turned into milliseconds, plus the action this household chose. */
    data class Segment(
        val startMs: Long,
        val endMs: Long,
        val category: String,
        val action: SbAction,
        val uuid: String,
        val poi: Boolean,
    ) {
        /** How long the segment lasts, for the "Skipped a paid promotion" toast and the scrub bar. */
        val durationMs: Long get() = endMs - startMs
    }

    /** What the player should do at the playhead right now. */
    sealed interface Action {
        /** Seek to [segment]'s end: the household asked for this category to be skipped. */
        data class Skip(val segment: Segment) : Action

        /** Offer the skip — `SbAction.Ask`. N-16 draws the prompt; nothing moves until it answers. */
        data class Ask(val segment: Segment) : Action
    }

    private var prepared: List<Segment> = emptyList()
    private val handled = mutableSetOf<String>()

    /** The prepared segments, sorted by start, with `off` and too-short ones already dropped. */
    fun segments(): List<Segment> = prepared

    /**
     * Replaces the segments for the video now playing.
     *
     * [raw] is what `GET /api/video/{id}/sponsorblock` returned — the server has already dropped the
     * categories this household turned off (`bt/api/video.py:248`), so this only has to apply the per
     * category action, the minimum length and the POI rule.
     */
    fun prepare(raw: List<SbSegment>, settings: SponsorBlockSettings) {
        prepared = prepareSegments(raw, settings)
        handled.clear()
    }

    /** Forgets the segments and what was already skipped: called when another video starts. */
    fun clear() {
        prepared = emptyList()
        handled.clear()
    }

    /**
     * The action due at [positionMs], or `null`.
     *
     * A returned action is remembered against its `UUID`, so the caller may seek (or wait for an answer)
     * and the same segment will not be offered twice — the web player's `handled` set.
     */
    fun at(positionMs: Long): Action? {
        if (prepared.isEmpty()) return null
        val segment = prepared.firstOrNull { candidate ->
            !candidate.poi &&
                candidate.uuid !in handled &&
                positionMs >= candidate.startMs &&
                positionMs < candidate.endMs - END_GUARD_MS
        } ?: return null
        return when (segment.action) {
            SbAction.Skip -> {
                handled += segment.uuid
                Action.Skip(segment)
            }
            SbAction.Ask -> {
                handled += segment.uuid
                Action.Ask(segment)
            }
            SbAction.Show, SbAction.Off -> null
        }
    }

    companion object {
        /**
         * How far from a segment's end the playhead stops matching it: 300 ms, the web player's `- 0.3`.
         *
         * Without it, seeking to `endMs` lands inside the segment for one frame and the skipper seeks
         * again, and again.
         */
        const val END_GUARD_MS = 300L

        /** The `[start, end]` pair the endpoint sends is in seconds; the player speaks milliseconds. */
        const val SECONDS_TO_MS = 1_000.0

        /**
         * `prepareSegments`: the household's actions applied to the server's segments.
         *
         * A category with no entry gets [SbAction.Show] — exactly `sb.categories?.[r.category] ?? 'show'`.
         * `off` segments are dropped, a POI survives the minimum-length filter (it marks a moment, not a
         * stretch), and the result is sorted so [at] can take the first match.
         */
        fun prepareSegments(raw: List<SbSegment>, settings: SponsorBlockSettings): List<Segment> {
            if (!settings.enabled) return emptyList()
            val minimum = settings.minSegmentSeconds
            return raw.mapNotNull { segment ->
                val bounds = segment.segment
                if (bounds.size < 2) return@mapNotNull null
                val startS = bounds[0]
                val endS = bounds[1]
                if (!startS.isFinite() || !endS.isFinite() || endS <= startS) return@mapNotNull null
                val poi = segment.actionType == POI || segment.category == POI_HIGHLIGHT
                Segment(
                    startMs = (startS * SECONDS_TO_MS).toLong(),
                    endMs = (endS * SECONDS_TO_MS).toLong(),
                    category = segment.category,
                    action = settings.categories[segment.category] ?: SbAction.Show,
                    uuid = segment.uuid,
                    poi = poi,
                )
            }
                .filter { segment -> segment.action != SbAction.Off }
                .filter { segment -> segment.poi || segment.durationMs >= minimum * SECONDS_TO_MS }
                .sortedBy { segment -> segment.startMs }
        }

        /** `actionType` for a point of interest; never skipped. */
        const val POI = "poi"

        /** The category whose members are POIs whatever `actionType` says. */
        const val POI_HIGHLIGHT = "poi_highlight"
    }
}
