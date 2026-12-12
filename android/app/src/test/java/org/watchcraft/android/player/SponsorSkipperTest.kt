package org.watchcraft.android.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.watchcraft.android.model.SbSegment

/**
 * The SponsorBlock decisions: which segments survive the household's settings, and what happens at each
 * one as the playhead reaches it.
 *
 * Transcribed from `prepareSegments` and `checkSegments` in the web player, so the assertions name the
 * behaviour those two have.
 */
class SponsorSkipperTest {
    private val allSkipped = SponsorBlockSettings(
        enabled = true,
        categories = mapOf(
            "sponsor" to SbAction.Skip,
            "intro" to SbAction.Skip,
            "selfpromo" to SbAction.Ask,
        ),
    )

    private fun segment(
        start: Double,
        end: Double,
        category: String = "sponsor",
        actionType: String = "skip",
        uuid: String = "$start-$end",
    ) = SbSegment(segment = listOf(start, end), category = category, actionType = actionType, uuid = uuid)

    @Test
    fun aSkippedSegmentBecomesMillisecondsAndTheChosenAction() {
        val prepared = SponsorSkipper.prepareSegments(
            listOf(segment(10.5, 25.0)),
            allSkipped,
        )

        assertEquals(1, prepared.size)
        assertEquals(10_500L, prepared[0].startMs)
        assertEquals(25_000L, prepared[0].endMs)
        assertEquals(SbAction.Skip, prepared[0].action)
        assertEquals("sponsor", prepared[0].category)
    }

    @Test
    fun aCategoryTheHouseholdNeverSetIsOnlyMarked() {
        // `sb.categories?.[r.category] ?? 'show'`.
        val prepared = SponsorSkipper.prepareSegments(listOf(segment(1.0, 9.0, category = "outro")), allSkipped)

        assertEquals(SbAction.Show, prepared.single().action)
    }

    @Test
    fun offCategoriesAreDropped() {
        val settings = SponsorBlockSettings(categories = mapOf("sponsor" to SbAction.Off))

        assertTrue(SponsorSkipper.prepareSegments(listOf(segment(1.0, 9.0)), settings).isEmpty())
    }

    @Test
    fun disabledSponsorBlockDropsEverything() {
        val settings = SponsorBlockSettings(enabled = false, categories = mapOf("sponsor" to SbAction.Skip))

        assertTrue(SponsorSkipper.prepareSegments(listOf(segment(1.0, 9.0)), settings).isEmpty())
    }

    @Test
    fun segmentsShorterThanTheMinimumAreDropped() {
        val settings = allSkipped.copy(minSegmentSeconds = 5.0)

        val prepared = SponsorSkipper.prepareSegments(
            listOf(segment(1.0, 3.0, uuid = "short"), segment(10.0, 20.0, uuid = "long")),
            settings,
        )

        assertEquals(listOf("long"), prepared.map { it.uuid })
    }

    @Test
    fun aPointOfInterestSurvivesTheMinimumAndIsNeverSkipped() {
        val settings = allSkipped.copy(minSegmentSeconds = 30.0)
        val poi = segment(5.0, 6.0, category = "poi_highlight", actionType = "poi", uuid = "poi")

        val prepared = SponsorSkipper.prepareSegments(listOf(poi), settings)
        assertEquals("a POI is a marker, not a stretch", 1, prepared.size)

        val skipper = SponsorSkipper()
        skipper.prepare(listOf(poi), settings)
        // Even with the playhead inside it: the segment is on the scrub bar, the video does not move.
        assertNull(skipper.at(5_500))
    }

    @Test
    fun segmentsComeBackSortedByStart() {
        val prepared = SponsorSkipper.prepareSegments(
            listOf(segment(30.0, 40.0, uuid = "third"), segment(1.0, 5.0, uuid = "first"), segment(10.0, 12.0, uuid = "second")),
            allSkipped,
        )

        assertEquals(listOf("first", "second", "third"), prepared.map { it.uuid })
    }

    @Test
    fun aSkipFiresOnceAndNotAgainNearTheEnd() {
        val skipper = SponsorSkipper()
        skipper.prepare(listOf(segment(10.0, 20.0, uuid = "ad")), allSkipped)

        assertNull("before the segment", skipper.at(9_999))
        val action = skipper.at(10_000)
        assertTrue(action is SponsorSkipper.Action.Skip)
        assertEquals(20_000L, (action as SponsorSkipper.Action.Skip).segment.endMs)

        // The seek lands on the boundary: the 300 ms guard is what stops it matching the same segment again.
        assertNull("after the seek", skipper.at(20_000))
        assertNull("still inside the guard", skipper.at(19_800))
    }

    @Test
    fun theguardAlsoStopsASecondFireFromAMidSegmentPlayhead() {
        val skipper = SponsorSkipper()
        skipper.prepare(listOf(segment(10.0, 20.0, uuid = "ad")), allSkipped)

        assertTrue(skipper.at(12_000) is SponsorSkipper.Action.Skip)
        // Handled by uuid, so even a playhead that could match again does not.
        assertNull(skipper.at(12_000))
    }

    @Test
    fun askIsOfferedOnceAndDoesNotMoveThePlayhead() {
        val skipper = SponsorSkipper()
        skipper.prepare(listOf(segment(10.0, 20.0, category = "selfpromo", uuid = "merch")), allSkipped)

        val action = skipper.at(10_000)
        assertTrue(action is SponsorSkipper.Action.Ask)
        assertEquals("merch", (action as SponsorSkipper.Action.Ask).segment.uuid)
        assertNull(skipper.at(11_000))
    }

    @Test
    fun showAndOffProduceNothingAtPlaybackTime() {
        val skipper = SponsorSkipper()
        skipper.prepare(
            listOf(
                segment(1.0, 5.0, category = "outro", uuid = "shown"),
                segment(10.0, 20.0, category = "preview", uuid = "off"),
            ),
            SponsorBlockSettings(categories = mapOf("preview" to SbAction.Off)),
        )

        assertNull(skipper.at(2_000))
        assertNull(skipper.at(12_000))
        assertEquals("the off one never even became a segment", 1, skipper.segments().size)
    }

    @Test
    fun clearForgetsTheVideoAndWhatWasSkipped() {
        val skipper = SponsorSkipper()
        skipper.prepare(listOf(segment(1.0, 5.0, uuid = "ad")), allSkipped)
        assertTrue(skipper.at(2_000) is SponsorSkipper.Action.Skip)

        skipper.clear()

        assertTrue(skipper.segments().isEmpty())
        assertNull(skipper.at(2_000))
    }

    @Test
    fun malformedSegmentsAreIgnoredRatherThanThrown() {
        // A half-filled or reversed row from a cache: dropped, not a crash on the TV.
        val broken = listOf(
            SbSegment(segment = listOf(4.0), category = "sponsor", actionType = "skip", uuid = "one-bound"),
            SbSegment(segment = listOf(9.0, 3.0), category = "sponsor", actionType = "skip", uuid = "reversed"),
        )

        assertTrue(SponsorSkipper.prepareSegments(broken, allSkipped).isEmpty())
    }
}
